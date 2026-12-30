//! Φτιάχνει το model/kb.bin από συχνότητες υποτίτλων + παράλληλα κείμενα.
//! Χρήση: train <φάκελος δεδομένων> <έξοδος>

use kbengine::layout::word_keys;
use kbengine::model::*;
use std::collections::{HashMap, HashSet};
use std::hash::{BuildHasherDefault, Hasher};

#[derive(Default)]
struct Fx(u64);
impl Hasher for Fx {
    fn finish(&self) -> u64 {
        self.0 ^ (self.0 >> 29)
    }
    fn write(&mut self, b: &[u8]) {
        for c in b.chunks(8) {
            let mut a = [0; 8];
            a[..c.len()].copy_from_slice(c);
            self.write_u64(u64::from_le_bytes(a));
        }
    }
    fn write_u8(&mut self, x: u8) {
        self.write_u64(x as u64)
    }
    fn write_u64(&mut self, x: u64) {
        self.0 = (self.0.rotate_left(5) ^ x).wrapping_mul(0x517cc1b727220a95);
    }
}
type Map<K, V> = HashMap<K, V, BuildHasherDefault<Fx>>;
type Set<K> = HashSet<K, BuildHasherDefault<Fx>>;

const ELISIONS: [&str; 12] = ["σ'", "γι'", "απ'", "μ'", "τ'", "θ'", "κι'", "ν'", "παρ'", "αλλ'", "σ’", "απ’"];

fn greek(c: char) -> bool {
    ('Ά'..='ώ').contains(&c)
}

/// Λέξεις μιας γραμμής· "" = όριο πρότασης, "#" = κάτι που δεν είναι λέξη.
fn tokens<'a>(line: &'a str, mut f: impl FnMut(&'a str)) {
    let mut it = line.char_indices().peekable();
    while let Some((s, c)) = it.next() {
        if c.is_alphabetic() {
            let mut e = s + c.len_utf8();
            while let Some(&(i, c)) = it.peek() {
                if c.is_alphabetic() {
                    e = i + c.len_utf8();
                    it.next();
                } else if c == '\'' || c == '’' {
                    let next = line[i + c.len_utf8()..].chars().next();
                    if next.is_some_and(|n| n.is_ascii_alphabetic()) && line[s..e].is_ascii() {
                        it.next();
                    } else {
                        let t = &line[s..i + c.len_utf8()];
                        if ELISIONS.contains(&t) {
                            e = i + c.len_utf8();
                            it.next();
                        }
                        break;
                    }
                } else {
                    break;
                }
            }
            f(&line[s..e]);
        } else if c.is_ascii_digit() {
            f("#");
        } else if matches!(c, '.' | '!' | '?' | ';' | ':' | '·') {
            f("");
        }
    }
}

fn norm(t: &str) -> String {
    t.to_lowercase().replace('’', "'")
}

fn valid(w: &str) -> Option<bool> {
    let mut c = w.chars().filter(|&c| c != '\'');
    if w.chars().all(|c| c == '\'' || greek(c)) {
        Some(false)
    } else if c.all(|c| c.is_ascii_lowercase()) {
        Some(true)
    } else {
        None
    }
}

#[derive(Default, Clone)]
struct Count {
    n: u32,
    lower: u32,
    cap: u32,
}

fn par<T: Send>(n: usize, f: impl Fn(usize) -> T + Sync) -> Vec<T> {
    std::thread::scope(|s| {
        let h: Vec<_> = (0..n).map(|i| { let f = &f; s.spawn(move || f(i)) }).collect();
        h.into_iter().map(|h| h.join().unwrap()).collect()
    })
}

fn chunks(d: &str, n: usize) -> Vec<&str> {
    let mut v = vec![];
    let mut s = 0;
    for i in 1..=n {
        let mut e = if i == n { d.len() } else { (d.len() / n * i).max(s) };
        while e < d.len() && d.as_bytes()[e] != b'\n' {
            e += 1;
        }
        v.push(&d[s..e]);
        s = (e + 1).min(d.len());
    }
    v
}

fn freq(path: String) -> Map<String, f64> {
    let s = std::fs::read_to_string(path).unwrap();
    let mut m = Map::default();
    for l in s.lines() {
        if let Some((w, n)) = l.rsplit_once(' ') {
            *m.entry(w.to_string()).or_insert(0.0) += n.parse::<f64>().unwrap_or(0.0);
        }
    }
    m
}

fn accented(w: &str) -> bool {
    w.chars().any(|c| "άέήίόύώΐΰ".contains(c))
}

fn syllables(w: &str) -> usize {
    let k: Vec<char> = w.chars().collect();
    let v = |c: char| "αεηιουωάέήίόύώϊϋΐΰ".contains(c);
    let (mut n, mut i) = (0, 0);
    while i < k.len() {
        if v(k[i]) {
            n += 1;
            if i + 1 < k.len() && matches!((k[i], k[i + 1]), ('α' | 'ε' | 'ο' | 'υ', 'ι') | ('α' | 'ε' | 'ο' | 'η', 'υ')) {
                i += 1;
            }
        }
        i += 1;
    }
    n
}

const SYNIZESIS: [&str; 18] = [
    "μια", "δυο", "ποια", "ποιοι", "πια", "για", "γεια", "πιο", "ποιον", "ποιος", "ποιες", "ποιο", "ποιους",
    "ποιων", "ποιου", "ποιας", "δια", "γιοι",
];

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let dir = &a[1];
    let t0 = std::time::Instant::now();
    let log = |s: String| eprintln!("[{:5.1}s] {s}", t0.elapsed().as_secs_f32());
    let nt = std::thread::available_parallelism().map_or(4, |n| n.get());

    let sub_el = freq(format!("{dir}/el_full.txt"));
    let sub_en_raw = freq(format!("{dir}/en_full.txt"));
    let pc = std::fs::read(format!("{dir}/pc.tsv")).unwrap();
    let pc = String::from_utf8_lossy(&pc).into_owned();
    // Κάθε 50ή γραμμή του XNLI μένει έξω από την εκπαίδευση.
    let xn: String = std::fs::read_to_string(format!("{dir}/xnli.tsv")).unwrap().lines().enumerate()
        .filter(|(i, _)| i % 50 != 0)
        .flat_map(|(_, l)| {
            let f: Vec<&str> = l.split('\t').collect();
            if f.len() < 4 { return vec![] }
            vec![format!("{}\t{}\n", f[0].replace(" '", "'"), f[2]), format!("{}\t{}\n", f[1].replace(" '", "'"), f[3])]
        }).collect();
    log("διαβάστηκαν τα δεδομένα".into());

    // 1. Μέτρημα λέξεων, [ελληνική πλευρά, αγγλική πλευρά].
    let pcs = chunks(&pc, nt);
    let xns = chunks(&xn, nt);
    let parts = par(nt, |i| {
        let mut m: [Map<String, Count>; 2] = Default::default();
        for l in pcs[i].lines().chain(xns[i].lines()) {
            let Some((en, el)) = l.split_once('\t') else { continue };
            for (side, text) in [el, en].into_iter().enumerate() {
                let mut toks: Vec<&str> = vec![];
                tokens(text, |t| toks.push(t));
                let caps = toks.iter().filter(|t| t.chars().next().is_some_and(char::is_uppercase)).count();
                let titled = caps * 5 > toks.len() * 2;
                let mut start = true;
                for t in toks {
                    if t.is_empty() { start = true; continue }
                    if t == "#" { start = false; continue }
                    let w = norm(t);
                    if w.len() < 40 {
                        let e = m[side].entry(w).or_default();
                        e.n += 1;
                        if !start && !titled {
                            if t.chars().next().unwrap().is_uppercase() { e.cap += 1 } else { e.lower += 1 }
                        }
                    }
                    start = false;
                }
            }
        }
        m
    });
    let mut web: [Map<String, Count>; 2] = Default::default();
    for p in parts {
        for (s, m) in p.into_iter().enumerate() {
            for (w, c) in m {
                let e = web[s].entry(w).or_default();
                e.n += c.n;
                e.lower += c.lower;
                e.cap += c.cap;
            }
        }
    }
    log(format!("λέξεις στο corpus: {} / {}", web[0].len(), web[1].len()));

    // Οι υπότιτλοι γράφουν "don 't"· μοιράζουμε τις συχνότητες στις σύντομες μορφές.
    let mut sub_en = sub_en_raw.clone();
    let mut suffix: Map<&str, f64> = Map::default();
    for (w, c) in &web[1] {
        if let Some(i) = w.find('\'') { *suffix.entry(&w[i..]).or_default() += c.n as f64 }
    }
    for (w, c) in &web[1] {
        let Some(i) = w.find('\'') else { continue };
        if let Some(n) = sub_en_raw.get(&w[i..]) {
            sub_en.insert(w.clone(), n * c.n as f64 / suffix[&w[i..]]);
        }
    }
    for w in ["don", "didn", "doesn", "isn", "wasn", "couldn", "wouldn", "shouldn", "haven", "hasn", "aren", "weren", "ain", "hadn", "ll", "ve", "re"] {
        sub_en.remove(w);
        web[1].remove(w);
    }

    // 2. Λεξιλόγιο.
    let slang: Vec<String> = include_str!("../../data/extra.txt").split_whitespace().map(String::from).collect();
    let extra: Set<&str> = slang.iter().map(|s| s.as_str()).collect();
    let subs = [&sub_el, &sub_en];
    let mut words: Vec<String> = vec!["<s>".into(), "<α>".into(), "<a>".into()];
    let mut en = vec![false, false, true];
    let mut uni = vec![-99.0f32; 3];
    let mut id: Map<String, u32> = Map::default();
    for lang in [EL, EN] {
        let ts: f64 = subs[lang].iter().filter(|(w, _)| valid(w) == Some(lang == EN)).map(|x| x.1).sum();
        let tw: f64 = web[lang].iter().filter(|(w, _)| valid(w) == Some(lang == EN)).map(|x| x.1.n as f64).sum();
        let all: Set<&String> = subs[lang].keys().chain(web[lang].keys()).chain(&slang).collect();
        let mut v: Vec<(&String, f64)> = vec![];
        for w in all {
            if valid(w) != Some(lang == EN) || w.starts_with('\'') { continue }
            let s = subs[lang].get(w).copied().unwrap_or(0.0);
            let b = web[lang].get(w).map_or(0.0, |c| c.n as f64);
            let ok = if lang == EL {
                (s >= 7.0 && b >= 2.0) || s >= 50.0 || (b >= 12.0 && s >= 2.0) || b >= 80.0
            } else {
                (s >= 150.0 && b >= 8.0) || (b >= 80.0 && s >= 15.0) || b >= 500.0
            };
            let one = w.chars().count() == 1;
            let ok = ok && (!one || ["i", "a", "η", "ή", "ο", "ω"].contains(&w.as_str()));
            let mut p = 0.65 * s / ts + 0.35 * b / tw;
            // Στις πολύ κοντές «λέξεις» τα σκουπίδια είναι περισσότερα από τις λέξεις.
            let floor = match w.chars().count() { 2 => 1.2e-5, 3 => 1e-6, _ => 0.0 };
            let known = extra.contains(w.as_str());
            if known { p = p.max(1e-5) }
            if known || (ok && p >= floor) { v.push((w, p)) }
        }
        if lang == EL {
            // Ανορθόγραφες άτονες ή παλιές μορφές, όταν υπάρχει η σωστή.
            let mut top: Map<Vec<u8>, f64> = Map::default();
            for (w, p) in &v {
                let e = top.entry(word_keys(w)).or_default();
                *e = e.max(*p);
            }
            v.retain(|(w, p)| {
                let r = p / top[&word_keys(w)];
                let bare = !accented(w) && syllables(w) >= 2 && !SYNIZESIS.contains(&w.as_str());
                let extra = accented(w) && syllables(w) == 1 && !["ή", "πού", "πώς"].contains(&w.as_str());
                if bare { r > 0.999 && *p > 2e-6 } else { r > if extra { 0.05 } else { 0.001 } }
            });
        }
        v.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(b.0)));
        v.truncate(if lang == EL { 200_000 } else { 80_000 });
        let tot: f64 = v.iter().map(|x| x.1).sum();
        for (w, p) in &v {
            id.insert(w.to_string(), words.len() as u32);
            let c = web[lang].get(*w).cloned().unwrap_or_default();
            let cap = !extra.contains(w.as_str()) && (*w == "i" || w.starts_with("i'") || (c.cap >= 4 && c.cap > c.lower * 3));
            let mut ch = w.chars();
            let f = ch.next().unwrap();
            words.push(if cap { f.to_uppercase().collect::<String>() + ch.as_str() } else { w.to_string() });
            en.push(lang == EN);
            uni.push((p / tot).ln() as f32);
        }
        log(format!("λεξιλόγιο {}: {}", ["ελ", "en"][lang], v.len()));
    }
    let nw = words.len();

    // 3. Κρατάμε τις προτάσεις του web που μοιάζουν περισσότερο με καθημερινό λόγο (Moore-Lewis).
    let mut ratio = vec![0f32; nw];
    for lang in [EL, EN] {
        let ts: f64 = subs[lang].values().sum();
        let tw: f64 = web[lang].values().map(|c| c.n as f64).sum();
        for (w, &i) in &id {
            if en[i as usize] == (lang == EN) {
                let s = subs[lang].get(w).copied().unwrap_or(0.0) + 1.0;
                let b = web[lang].get(w).map_or(0.0, |c| c.n as f64) + 1.0;
                ratio[i as usize] = ((s / ts) / (b / tw)).ln().clamp(-6.0, 6.0) as f32;
            }
        }
    }
    let grams = par(nt, |i| {
        let mut bi: Vec<u64> = vec![];
        let mut tri: Vec<u64> = vec![];
        let mut seen: Set<u64> = Set::default();
        let mut kept = 0usize;
        let mut ids: Vec<u32> = vec![];
        for (l, xnli) in pcs[i].lines().map(|l| (l, false)).chain(xns[i].lines().map(|l| (l, true))) {
            let Some((e, g)) = l.split_once('\t') else { continue };
            for (side, text) in [g, e].into_iter().enumerate() {
                let mut h = Fx::default();
                h.write(text.as_bytes());
                if !seen.insert(h.finish()) { continue }
                ids.clear();
                ids.extend([BOS, BOS]);
                let (mut sum, mut n, mut unk) = (0f32, 0, 0);
                tokens(text, |t| {
                    if t.is_empty() {
                        if *ids.last().unwrap() != BOS { ids.extend([BOS, BOS]) }
                        return;
                    }
                    n += 1;
                    match if t == "#" { None } else { id.get(&norm(t)) } {
                        Some(&w) => { sum += ratio[w as usize]; ids.push(w) }
                        None => { sum -= 4.0; unk += 1; ids.push(if side == EL { UNK_EL } else { UNK_EN }) }
                    }
                });
                if n < 3 || unk * 4 > n { continue }
                if !xnli && sum / (n as f32) < if side == EL { -0.55 } else { -0.45 } { continue }
                kept += 1;
                for w in ids.windows(3) {
                    if w[2] < FIRST_WORD { continue }
                    let k = (w[1] as u64) << 20 | w[2] as u64;
                    for _ in 0..if xnli { 2 } else { 1 } {
                        bi.push(k);
                        tri.push((w[0] as u64) << 40 | k);
                    }
                }
            }
        }
        (bi, tri, kept)
    });
    log(format!("προτάσεις: {}", grams.iter().map(|g| g.2).sum::<usize>()));
    let (mut bis, mut tris) = (vec![], vec![]);
    for g in grams { bis.push(g.0); tris.push(g.1) }
    // Ταξινόμηση ανά τμήμα της πρώτης λέξης, παράλληλα.
    let count = |src: &Vec<Vec<u64>>, sh: u32, min: u32| -> (Vec<(u64, u32)>, Map<u64, u32>) {
        let r = par(nt, |i| {
            let mut v: Vec<u64> = src.iter().flatten().copied().filter(|k| (k >> sh) as usize % nt == i).collect();
            v.sort_unstable();
            let mut out = vec![];
            let mut tot: Map<u64, u32> = Map::default();
            for c in v.chunk_by(|a, b| a == b) {
                *tot.entry(c[0] >> 20).or_default() += c.len() as u32;
                if c.len() as u32 >= min { out.push((c[0], c.len() as u32)) }
            }
            (out, tot)
        });
        let mut o = vec![];
        let mut t: Map<u64, u32> = Map::default();
        for (a, b) in r { o.extend(a); t.extend(b) }
        o.sort_unstable();
        (o, t)
    };
    let (bi, bt) = count(&bis, 20, 3);
    drop(bis);
    let (tri, tt) = count(&tris, 40, 4);
    drop(tris);
    log(format!("bigrams {} trigrams {}", bi.len(), tri.len()));

    // 4. Absolute discounting με παρεμβολή.
    const D: f64 = 0.75;
    let lang_mix = |c1: u32| if en[c1 as usize] { [0.03f64, 0.97] } else { [0.97, 0.03] };
    let kept = |v: &Vec<(u64, u32)>| {
        let mut k: Map<u64, f64> = Map::default();
        for (g, c) in v { *k.entry(g >> 20).or_default() += *c as f64 - D }
        k
    };
    let kb = kept(&bi);
    let kt = kept(&tri);
    // Λίγη επιπλέον μάζα στα unigram: το corpus δεν είναι συνομιλίες.
    let lam = |k: Option<&f64>, t: Option<&u32>, s: f64| match (k, t) {
        (Some(k), Some(&t)) => 1.0 - k / (t as f64 + s),
        _ => 1.0,
    };
    let lb = |c: u64| lam(kb.get(&c), bt.get(&c), 8.0);
    let lt = |c: u64| lam(kt.get(&c), tt.get(&c), 3.0);
    let bip: Vec<f64> = bi.iter().map(|&(g, c)| {
        let (c1, w) = (g >> 20, (g & 0xfffff) as usize);
        (c as f64 - D) / (bt[&c1] as f64 + 8.0) + lb(c1) * lang_mix(c1 as u32)[en[w] as usize] * (uni[w] as f64).exp()
    }).collect();
    let low = |c1: u64, w: u64| -> f64 {
        match bi.binary_search_by_key(&(c1 << 20 | w), |x| x.0) {
            Ok(i) => bip[i],
            _ => lb(c1) * lang_mix(c1 as u32)[en[w as usize] as usize] * (uni[w as usize] as f64).exp(),
        }
    };
    let mut m = Model { bo1: (0..nw as u64).map(|c| lb(c).ln() as f32).collect(), ..Default::default() };
    let mut off = vec![0u32; nw + 1];
    for (&(g, _), p) in bi.iter().zip(&bip) {
        off[(g >> 20) as usize + 1] += 1;
        m.bi.push(pack((g & 0xfffff) as u32, p.ln() as f32));
        m.bo2.push(quant_bo(lt(g).ln() as f32));
    }
    for i in 0..nw { off[i + 1] += off[i] }
    m.bi_off = off;
    let mut toff = vec![0u32; bi.len() + 1];
    for &(g, c) in &tri {
        let (cx, w) = (g >> 20, g & 0xfffff);
        // Το (w1,w2) λείπει μόνο αν το w2 είναι όριο ή άγνωστη λέξη.
        let Ok(i) = bi.binary_search_by_key(&cx, |x| x.0) else { continue };
        let p = (c as f64 - D) / (tt[&cx] as f64 + 3.0) + lt(cx) * low(cx & 0xfffff, w);
        toff[i + 1] += 1;
        m.tri.push(pack(w as u32, p.ln() as f32));
    }
    for i in 0..bi.len() { toff[i + 1] += toff[i] }
    m.tri_off = toff;

    // 5. Μοντέλο χαρακτήρων για άγνωστες λέξεις.
    for lang in [EL, EN] {
        let mut c = vec![0.02f64; 27 * 27 * 27];
        for i in FIRST_WORD as usize..nw {
            if en[i] != (lang == EN) { continue }
            let mut k = vec![26u8, 26];
            k.extend(word_keys(&words[i].to_lowercase()));
            k.push(26);
            for w in k.windows(3) { c[(w[0] as usize * 27 + w[1] as usize) * 27 + w[2] as usize] += 1.0 }
        }
        m.chars[lang] = c.chunks(27).flat_map(|r| {
            let s: f64 = r.iter().sum();
            r.iter().map(move |x| (x / s).ln() as f32).collect::<Vec<_>>()
        }).collect();
    }
    m.words = words;
    m.en = en;
    m.uni = uni;
    m.build_trie();
    let out = m.save();
    std::fs::write(&a[2], &out).unwrap();
    log(format!("{} MB, κόμβοι trie {}", out.len() / 1_000_000, m.nodes.len()));
}
