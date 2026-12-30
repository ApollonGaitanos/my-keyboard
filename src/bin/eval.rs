//! Προσομοιώνει βιαστική πληκτρολόγηση και μετρά πόσες λέξεις βγαίνουν σωστές.
//! Χρήση: eval <μοντέλο> <dev|test> <φάκελος δεδομένων> [όνομα=τιμή ...]

use kbengine::{decoder::*, layout::*, model::Model};

struct Rng(u64);
impl Rng {
    fn u(&mut self) -> f32 {
        self.0 = self.0.wrapping_add(0x9e3779b97f4a7c15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xbf58476d1ce4e5b9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94d049bb133111eb);
        ((z ^ (z >> 31)) >> 40) as f32 / (1u64 << 24) as f32
    }
    fn n(&mut self) -> f32 {
        (-2.0 * (1.0 - self.u()).ln()).sqrt() * (std::f32::consts::TAU * self.u()).cos()
    }
}

#[derive(Clone, Copy, PartialEq)]
enum Special {
    None,
    /// Ένα space πατιέται πάνω στο β.
    Beta,
    /// Ένα space δεν πατιέται καθόλου.
    Glued,
}

#[derive(Clone, Copy)]
struct Noise {
    name: &'static str,
    sx: f32,
    sy: f32,
    slip: f32,
    special: Special,
}

const NOISE: [Noise; 6] = [
    Noise { name: "τέλεια αγγίγματα", sx: 0.0, sy: 0.0, slip: 0.0, special: Special::None },
    Noise { name: "προσεκτικά", sx: 0.22, sy: 0.28, slip: 0.002, special: Special::None },
    Noise { name: "γρήγορα", sx: 0.30, sy: 0.40, slip: 0.005, special: Special::None },
    Noise { name: "πολύ βιαστικά", sx: 0.38, sy: 0.50, slip: 0.010, special: Special::None },
    Noise { name: "γρήγορα + ένα β αντί space", sx: 0.30, sy: 0.40, slip: 0.005, special: Special::Beta },
    Noise { name: "γρήγορα + ένα space λείπει", sx: 0.30, sy: 0.40, slip: 0.005, special: Special::Glued },
];

/// Επιστρέφει τα αγγίγματα και ποιο κενό (μετά τη λέξη i) χάλασε.
fn simulate(words: &[&str], n: &Noise, r: &mut Rng) -> (Vec<(f32, f32)>, usize) {
    let mut out: Vec<(f32, f32)> = vec![];
    let bad = (r.u() * (words.len() - 1).max(1) as f32) as usize;
    let sigma_key = r.u() < 0.5;
    for (i, w) in words.iter().enumerate() {
        let mut ks = word_keys(w);
        if w.ends_with('ς') && !sigma_key {
            *ks.last_mut().unwrap() = b's' - b'a';
        }
        if i > 0 {
            match n.special {
                Special::Beta if i - 1 == bad => out.push((5.5 + r.u(), (2.0 + r.u()) * ROW_H)),
                Special::Glued if i - 1 == bad => {}
                _ => ks.insert(0, SPACE),
            }
        }
        for (j, k) in ks.iter().enumerate() {
            let (cx, cy) = if *k == SPACE { (4.0 + 2.0 * r.u(), 3.5 * ROW_H) } else { CENTERS[*k as usize] };
            let p = (cx + n.sx * r.n(), cy + n.sy * r.n());
            let u = r.u();
            if u < n.slip && j > 0 {
                continue; // γράμμα που δεν πατήθηκε
            }
            out.push(p);
            if u > 1.0 - n.slip {
                out.push((p.0 + 0.1 * r.n(), p.1 + 0.1 * r.n())); // διπλό πάτημα
            }
            let l = out.len();
            if j > 1 && l > 1 && r.u() < n.slip {
                out.swap(l - 1, l - 2);
            }
        }
    }
    (out, bad)
}

fn plain(w: &str) -> Vec<u8> {
    word_keys(&w.replace('ς', "σ"))
}

fn errors<T: PartialEq>(a: &[T], b: &[T]) -> usize {
    let mut d: Vec<usize> = (0..=b.len()).collect();
    for i in 1..=a.len() {
        let mut p = d[0];
        d[0] = i;
        for j in 1..=b.len() {
            let c = (p + (a[i - 1] != b[j - 1]) as usize).min(d[j] + 1).min(d[j - 1] + 1);
            p = d[j];
            d[j] = c;
        }
    }
    d[b.len()]
}

fn clean(l: &str) -> Option<String> {
    let w: Vec<String> = l
        .split_whitespace()
        .map(|w| w.trim_matches(|c: char| !c.is_alphabetic()).to_lowercase())
        .filter(|w| !w.is_empty())
        .collect();
    let ok = w.iter().all(|w| w.chars().all(|c| char_key(c).is_some() || c == '\''));
    (ok && !mixed(&w.join(" ")) && (2..=25).contains(&w.len())).then(|| w.join(" "))
}

/// Προτάσεις με δύο αλφάβητα θέλουν αλλαγή διάταξης στη μέση, που δεν την προσομοιώνουμε.
fn mixed(l: &str) -> bool {
    let latin = |c: char| c.is_ascii_alphabetic();
    l.chars().any(latin) && l.chars().any(|c| c.is_alphabetic() && !latin(c))
}

fn load(split: &str, dir: &str) -> Vec<(&'static str, Vec<String>)> {
    let gud = |f: &str| -> Vec<String> {
        let s = std::fs::read_to_string(format!("{dir}/{f}")).unwrap();
        s.lines().filter_map(|l| l.strip_prefix("# text = ")).filter_map(clean).collect()
    };
    let xnli = |col: usize, m: usize| -> Vec<String> {
        let s = std::fs::read_to_string(format!("{dir}/xnli.tsv")).unwrap();
        s.lines().enumerate().filter(|(i, _)| i % 50 == 0 && i / 50 % 2 == m).step_by(8)
            .filter_map(|(_, l)| clean(&l.split('\t').nth(col)?.replace(" '", "'"))).take(400).collect()
    };
    if split == "dev" {
        vec![("λογοτεχνία ελ", gud("gud-train.conllu").into_iter().step_by(2).collect()), ("xnli ελ", xnli(3, 0)), ("xnli en", xnli(1, 0))]
    } else {
        let chat = std::fs::read_to_string("data/test_chat.txt").unwrap();
        vec![
            ("συνομιλίες", chat.lines().map(str::to_lowercase).filter(|l| !mixed(l)).collect()),
            ("λογοτεχνία ελ", gud("gud-test.conllu")),
            ("xnli ελ", xnli(3, 1)),
            ("xnli en", xnli(1, 1)),
        ]
    }
}

#[derive(Default, Clone, Debug)]
struct Stat {
    words: usize,
    exact: usize,
    letters: usize,
    sents: usize,
    /// Το χαλασμένο κενό βρέθηκε και οι δύο γειτονικές λέξεις είναι σωστές.
    gap: usize,
    us: Vec<u32>,
}

fn run(m: &Model, p: Option<&Params>, set: &[String], n: &Noise, reps: usize, timing: bool) -> Stat {
    let mut s = Stat::default();
    for (i, l) in set.iter().enumerate() {
        let greek = l.chars().filter(|c| !c.is_ascii()).count() * 2 > l.chars().count();
        let refs: Vec<&str> = l.split(' ').collect();
        for rep in 0..reps {
            let mut r = Rng((i * 1000 + rep) as u64 * 7919 + 13);
            let (ts, bad) = simulate(&refs, n, &mut r);
            let lower: String;
            let raw = p.is_none();
            let mut done = String::new();
            let keep = p.map_or(0, |p| p.keep);
            let mut d = Decoder::new(m, p.cloned().unwrap_or_default(), greek);
            if raw {
                lower = ts.iter().map(|t| key_char(nearest(t.0, t.1), greek)).collect();
            } else {
                for t in &ts {
                    // Κλείδωμα παλιών λέξεων, όπως στην εφαρμογή.
                    if keep > 0 && nearest(t.0, t.1) == SPACE {
                        let ws = d.best(1).remove(0);
                        if ws.len() > keep {
                            let n = ws.len() - keep;
                            ws[..n].iter().for_each(|w| done += &(w.text.clone() + " "));
                            d.freeze(n);
                        }
                    }
                    let t0 = std::time::Instant::now();
                    d.touch(t.0, t.1);
                    if timing {
                        s.us.push(t0.elapsed().as_micros() as u32);
                    }
                }
                lower = (done.clone() + &d.text()).to_lowercase();
            }
            let hyp: Vec<&str> = lower.split_whitespace().collect();
            let (a, b): (Vec<_>, Vec<_>) = (refs.iter().map(|w| plain(w)).collect(), hyp.iter().map(|w| plain(w)).collect());
            s.words += refs.len();
            s.exact += refs.len().saturating_sub(errors(&refs, &hyp));
            let ok = refs.len().saturating_sub(errors(&a, &b));
            s.letters += ok;
            s.sents += 1;
            if refs.len() > 1 && b.windows(2).any(|w| w == &a[bad..bad + 2]) {
                s.gap += 1;
            }
        }
    }
    s
}

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let m = Model::load(&std::fs::read(&a[1]).unwrap()).expect("άκυρο μοντέλο");
    let sets = load(&a[2], &a[3]);
    let mut p = Params::default();
    let mut quick = false;
    for kv in &a[4..] {
        let (k, v) = kv.split_once('=').unwrap();
        let v: f32 = v.parse().unwrap();
        match k {
            "sx" => p.sx = v,
            "sy" => p.sy = v,
            "tail" => p.tail = v,
            "alpha" => p.alpha = v,
            "word" => p.word = v,
            "omit" => p.omit = v,
            "insert" => p.insert = v,
            "swap" => p.swap = v,
            "miss_space" => p.miss_space = v,
            "ortho" => p.ortho = v,
            "oov" => p.oov = v,
            "literal" => p.literal = v,
            "beam" => p.beam = v as usize,
            "width" => p.width = v,
            "keep" => p.keep = v as usize,
            "quick" => quick = v > 0.0,
            _ => panic!("άγνωστη παράμετρος {k}"),
        }
    }
    let split = Params { joint: false, ..p.clone() };
    let systems: Vec<Option<&Params>> = if quick { vec![Some(&p)] } else { vec![None, Some(&split), Some(&p)] };
    let jobs: Vec<(usize, usize, usize)> = (0..sets.len())
        .flat_map(|s| (0..NOISE.len()).flat_map(move |n| (0..3).map(move |y| (s, n, y))))
        .filter(|j| j.2 < systems.len())
        .collect();
    let next = std::sync::atomic::AtomicUsize::new(0);
    let res = std::sync::Mutex::new(vec![Stat::default(); jobs.len()]);
    let threads = if quick { 1 } else { std::thread::available_parallelism().map_or(4, |n| n.get()) };
    std::thread::scope(|sc| {
        for _ in 0..threads {
            sc.spawn(|| loop {
                let i = next.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                let Some(&(s, n, y)) = jobs.get(i) else { break };
                let reps = if sets[s].1.len() < 150 && NOISE[n].sx > 0.0 { 5 } else { 1 };
                let r = run(&m, systems[y], &sets[s].1, &NOISE[n], reps, false);
                res.lock().unwrap()[i] = r;
            });
        }
    });
    let res = res.into_inner().unwrap();
    let pc = |a: usize, b: usize| 100.0 * a as f32 / b.max(1) as f32;
    if quick {
        // Μία γραμμή για ρύθμιση παραμέτρων.
        let mut t = String::new();
        for (n, no) in NOISE.iter().enumerate() {
            let (mut e, mut l, mut w, mut g, mut ss) = (0, 0, 0, 0, 0);
            for (i, j) in jobs.iter().enumerate().filter(|(_, j)| j.1 == n) {
                let _ = j;
                e += res[i].exact; l += res[i].letters; w += res[i].words; g += res[i].gap; ss += res[i].sents;
            }
            t += &if no.special == Special::None { format!(" {:.2}/{:.2}", pc(e, w), pc(l, w)) } else { format!(" gap {:.1}", pc(g, ss)) };
        }
        println!("{:<34}{t}", a[4..].join(" "));
        return;
    }
    println!("% σωστές λέξεις με τόνους (σε παρένθεση: μόνο γράμματα)");
    for (s, (name, set)) in sets.iter().enumerate() {
        println!("\n## {name} ({} προτάσεις)\n| πληκτρολόγηση | χωρίς διόρθωση | λέξη-λέξη | όλη η φράση |\n|---|---|---|---|", set.len());
        for (n, no) in NOISE.iter().enumerate() {
            let c: Vec<String> = (0..3).map(|y| {
                let r = &res[jobs.iter().position(|j| *j == (s, n, y)).unwrap()];
                if no.special == Special::None {
                    format!("{:.1} ({:.1})", pc(r.exact, r.words), pc(r.letters, r.words))
                } else {
                    format!("κενό σωστό {:.1}", pc(r.gap, r.sents))
                }
            }).collect();
            println!("| {} | {} |", no.name, c.join(" | "));
        }
    }
    let mut us = run(&m, Some(&p), &sets[0].1, &NOISE[2], 1, true).us;
    us.sort();
    println!("\nχρόνος ανά άγγιγμα: διάμεσος {} μs, p99 {} μs, μέγιστο {} μs", us[us.len() / 2], us[us.len() * 99 / 100], us[us.len() - 1]);
}
