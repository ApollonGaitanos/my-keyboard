//! Φτιάχνει το model/kb.bin από υποτίτλους (συνομιλίες) και κείμενα του web.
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

/// Τα γράμματα όπως τα γράφει το πληκτρολόγιο: οι υπότιτλοι έχουν συχνά λατινικά «Ο» και «Α» μέσα σε ελληνικές λέξεις, και παλιές οξείες.
fn norm(t: &str) -> String {
    let w = t.to_lowercase().replace('’', "'");
    if t.is_ascii() || !w.chars().any(|c| c.is_ascii_alphabetic() || ('\u{1f00}'..'\u{2000}').contains(&c)) {
        return w;
    }
    const PAIRS: [(char, char); 24] = [
        ('a', 'α'), ('b', 'β'), ('e', 'ε'), ('h', 'η'), ('i', 'ι'), ('k', 'κ'), ('m', 'μ'), ('n', 'ν'), ('o', 'ο'), ('p', 'ρ'), ('t', 'τ'),
        ('u', 'υ'), ('v', 'ν'), ('x', 'χ'), ('y', 'υ'), ('z', 'ζ'), ('w', 'ω'),
        ('\u{1f71}', 'ά'), ('\u{1f73}', 'έ'), ('\u{1f75}', 'ή'), ('\u{1f77}', 'ί'), ('\u{1f79}', 'ό'), ('\u{1f7b}', 'ύ'), ('\u{1f7d}', 'ώ'),
    ];
    w.chars().map(|c| PAIRS.iter().find(|p| p.0 == c).map_or(c, |p| p.1)).collect()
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
    /// Όλη με κεφαλαία, μέσα σε κανονική πρόταση: ΦΠΑ, USA.
    upper: u32,
}

impl Count {
    fn add(&mut self, o: &Count) {
        self.n += o.n;
        self.lower += o.lower;
        self.cap += o.cap;
        self.upper += o.upper;
    }
}

/// Μετρά τις λέξεις μιας πρότασης, και πώς γράφονται όταν δεν αρχίζουν πρόταση.
fn tally(m: &mut Map<String, Count>, text: &str) {
    let mut toks: Vec<&str> = vec![];
    tokens(text, |t| toks.push(t));
    let big = |t: &str| t.chars().next().is_some_and(char::is_uppercase);
    let titled = toks.iter().filter(|t| big(t)).count() * 5 > toks.len() * 2;
    let mut start = true;
    for t in toks {
        if t.is_empty() || t == "#" {
            start = t.is_empty();
            continue;
        }
        let w = norm(t);
        if w.len() < 40 {
            let e = m.entry(w).or_default();
            e.n += 1;
            if !start && !titled {
                if t.chars().nth(1).is_some() && t.chars().all(char::is_uppercase) { e.upper += 1 } else if big(t) { e.cap += 1 } else { e.lower += 1 }
            }
        }
        start = false;
    }
}

/// Οι γραμμές που πέφτουν στο μερίδιο `i`, χωρίς τις επαναλήψεις. Οι σύντομες φράσεις («ναι», «τι κάνεις;») μετρούν κάθε φορά που λέγονται,
/// ως ένα όριο· οι μεγάλες μία, γιατί η ίδια ταινία έχει συχνά πολλούς υποτίτλους.
fn share(d: &str, i: usize, n: usize, mut f: impl FnMut(&str)) {
    let mut seen: Map<u64, u8> = Map::default();
    for l in d.split('\n') {
        let mut h = Fx::default();
        h.write(l.as_bytes());
        let h = h.finish();
        if (h >> 7) as usize % n != i || l.is_empty() {
            continue;
        }
        let k = seen.entry(h).or_default();
        if *k < if l.len() < 48 { 40 } else { 1 } {
            *k += 1;
            f(l);
        }
    }
}

/// Όσες από τις λέξεις δεν ξέρει κανένα από τα ορθογραφικά λεξικά του φακέλου.
fn misspelled(dir: &str, dics: &[&str], words: &[String]) -> Set<String> {
    let mut left: Set<String> = words.iter().cloned().collect();
    for d in dics {
        let f = std::env::temp_dir().join(format!("kb-words-{d}"));
        let list: Vec<&str> = left.iter().map(|s| s.as_str()).collect();
        let parts = par(8, |i| {
            let f = f.with_extension(i.to_string());
            std::fs::write(&f, list.iter().skip(i).step_by(8).copied().collect::<Vec<_>>().join("\n")).unwrap();
            let o = std::process::Command::new("hunspell").args(["-i", "utf-8", "-d", &format!("{dir}/{d}"), "-l"]).arg(&f).output().expect("λείπει το hunspell");
            let _ = std::fs::remove_file(&f);
            String::from_utf8_lossy(&o.stdout).into_owned()
        });
        left = parts.iter().flat_map(|p| p.lines()).map(String::from).collect();
    }
    left
}

/// Ρύθμιση που δοκιμάζεται από έξω, χωρίς να ξαναχτιστεί.
fn knob(k: &str, d: f64) -> f64 {
    std::env::var(k).ok().and_then(|x| x.parse().ok()).unwrap_or(d)
}

fn title(w: &str) -> String {
    let mut c = w.chars();
    c.next().map_or(String::new(), |f| f.to_uppercase().collect::<String>() + c.as_str())
}

fn plain(w: &str) -> String {
    w.chars().map(|c| match c { 'ΐ' => 'ι', 'ΰ' => 'υ', c => bare(c) }).collect()
}

/// Πώς ακούγεται: «φαίνετε» και «φαίνεται», «τρέλλα» και «τρέλα».
fn sound(w: &str) -> String {
    let mut s = plain(w);
    for (a, b) in [("αι", "ε"), ("ει", "ι"), ("οι", "ι"), ("υι", "ι"), ("η", "ι"), ("υ", "ι"), ("ω", "ο")] {
        s = s.replace(a, b);
    }
    let mut c: Vec<char> = s.chars().collect();
    c.dedup();
    c.into_iter().collect()
}

/// Κάθε λέξη που απέχει ένα λάθος: γράμμα που λείπει, περισσεύει, άλλαξε ή αντιμετατέθηκε.
fn near(w: &str, abc: &str) -> Vec<String> {
    let c: Vec<char> = w.chars().collect();
    let mut out = vec![];
    for i in 0..=c.len() {
        let (a, b): (String, &[char]) = (c[..i].iter().collect(), &c[i..]);
        let rest = |k: usize| b[k..].iter().collect::<String>();
        for x in abc.chars() {
            out.push(format!("{a}{x}{}", rest(0)));
            if !b.is_empty() { out.push(format!("{a}{x}{}", rest(1))) }
        }
        if !b.is_empty() { out.push(format!("{a}{}", rest(1))) }
        if b.len() > 1 { out.push(format!("{a}{}{}{}", b[1], b[0], rest(2))) }
    }
    out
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
    let talk = par(2, |i| String::from_utf8_lossy(&std::fs::read(format!("{dir}/sub_{}.txt", ["el", "en"][i])).unwrap()).into_owned());
    log("διαβάστηκαν τα δεδομένα".into());

    // 1. Μέτρημα λέξεων, [ελληνικά, αγγλικά], στο web και στις συνομιλίες.
    let pcs = chunks(&pc, nt);
    let xns = chunks(&xn, nt);
    let parts = par(nt, |i| {
        let mut m: [Map<String, Count>; 4] = Default::default();
        for l in pcs[i].lines().chain(xns[i].lines()) {
            let Some((en, el)) = l.split_once('\t') else { continue };
            tally(&mut m[EL], el);
            tally(&mut m[EN], en);
        }
        for lang in [EL, EN] { share(&talk[lang], i, nt, |l| tally(&mut m[2 + lang], l)) }
        m
    });
    let sum = |s: usize| {
        let mut t: Map<String, Count> = Map::default();
        for p in &parts { for (w, c) in &p[s] { t.entry(w.clone()).or_default().add(c) } }
        t
    };
    let mut all = par(4, sum).into_iter();
    let mut web: [Map<String, Count>; 2] = [all.next().unwrap(), all.next().unwrap()];
    let said: [Map<String, Count>; 2] = [all.next().unwrap(), all.next().unwrap()];
    drop(parts);
    log(format!("λέξεις: web {} / {}, συνομιλίες {} / {}", web[0].len(), web[1].len(), said[0].len(), said[1].len()));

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
    // Καθημερινές λέξεις που τα ορθογραφικά λεξικά δεν ξέρουν. Όσες έχουν «+» λέγονται πιο σπάνια.
    let slang: Vec<String> = include_str!("../../data/extra.txt").split_whitespace().map(|w| w.trim_start_matches('+').to_lowercase()).collect();
    let written: Map<String, &str> = include_str!("../../data/extra.txt").split_whitespace().map(|w| w.trim_start_matches('+')).map(|w| (w.to_lowercase(), w)).collect();
    let rarer: Set<String> = include_str!("../../data/extra.txt").split_whitespace().filter_map(|w| w.strip_prefix('+')).map(str::to_lowercase).collect();
    // Ονόματα που λείπουν από ταινίες και ιστοσελίδες, αλλά όχι από μηνύματα: «Έφη», «Άκη». Όποιο είναι και κοινή λέξη («ζωή») μένει ως έχει.
    let given: Map<String, String> = include_str!("../../data/names.txt").split_whitespace().flat_map(|w| {
        let form = |cut: &str, ends: &[&str]| w.strip_suffix(cut).map(|k| ends.iter().map(|e| format!("{k}{e}")).collect::<Vec<_>>());
        let more = form("ος", &["ου", "ο", "ε"]).or_else(|| form("ης", &["η"])).or_else(|| form("ής", &["ή"])).or_else(|| form("ας", &["α"])).or_else(|| form("άς", &["ά"]))
            .or_else(|| form("", &["ς"]).filter(|_| w.ends_with(['α', 'η', 'ω', 'ά', 'ή', 'ώ', 'υ']))).unwrap_or_default();
        more.into_iter().chain([w.to_string()])
    }).map(|w| (w.to_lowercase(), w)).collect();
    let extra: Set<&str> = slang.iter().map(|s| s.as_str()).collect();
    let subs = [&sub_el, &sub_en];
    let mut words: Vec<String> = vec!["<s>".into(), "<α>".into(), "<a>".into()];
    let mut en = vec![false, false, true];
    let mut uni = vec![-99.0f32; 3];
    let mut id: Map<String, u32> = Map::default();
    for lang in [EL, EN] {
        let abc = ["αβγδεζηθικλμνξοπρστυφχψως", "abcdefghijklmnopqrstuvwxyz"][lang];
        let good = |w: &str| valid(w) == Some(lang == EN);
        let ts: f64 = subs[lang].iter().filter(|(w, _)| good(w)).map(|x| x.1).sum();
        let tw: f64 = web[lang].iter().filter(|(w, _)| good(w)).map(|x| x.1.n as f64).sum();
        let all: Set<&String> = subs[lang].keys().chain(web[lang].keys()).chain(said[lang].keys()).chain(&slang).chain(given.keys()).collect();
        let mut v: Vec<(&String, f64, f64, f64)> = vec![];
        for w in all {
            if !good(w) || w.starts_with('\'') { continue }
            let s = subs[lang].get(w).copied().unwrap_or(0.0) + said[lang].get(w).map_or(0.0, |c| c.n as f64);
            let b = web[lang].get(w).map_or(0.0, |c| c.n as f64);
            if s + b < 4.0 && !extra.contains(w.as_str()) && !given.contains_key(w) { continue }
            if w.chars().count() == 1 && !["i", "a", "η", "ή", "ο", "ω", "α", "ε"].contains(&w.as_str()) { continue }
            v.push((w, 0.65 * s / (2.0 * ts) + 0.35 * b / tw, s, b));
        }
        // Τι είναι πραγματική λέξη: ό,τι ξέρουν τα ορθογραφικά λεξικά ή το Βικιλεξικό, με μικρά ή σαν όνομα.
        let dics: &[&str] = [&["el_GR"][..], &["en_US", "en_GB"]][lang];
        let wikt: Set<String> = std::fs::read_to_string(format!("{dir}/wikt_{}.txt", ["el", "en"][lang])).unwrap().lines().map(String::from).collect();
        let wikt_any: Set<String> = wikt.iter().map(|w| w.to_lowercase()).collect();
        // Το αγγλικό Βικιλεξικό έχει και ξένες λέξεις: εκεί μετρά μόνο μαζί με συχνότητα.
        let list: Vec<String> = v.iter().map(|x| x.0.clone()).collect();
        let bad = misspelled(dir, dics, &list);
        let rest: Vec<String> = bad.iter().map(|w| title(w)).collect();
        let names_bad = misspelled(dir, dics, &rest);
        let asked: Set<&str> = list.iter().map(|w| w.as_str()).collect();
        let lower_ok = |w: &str| asked.contains(w) && !bad.contains(w) || lang == EL && wikt.contains(w);
        let name_ok = |w: &str| { let t = title(w); !names_bad.contains(&t) && bad.contains(w) || wikt.contains(&t) && lang == EL };
        // «βοήθησέ με»: ο δεύτερος τόνος είναι σωστός.
        let double = |w: &str| {
            let at: Vec<usize> = w.char_indices().filter(|x| "άέήίόύώΐΰ".contains(x.1)).map(|x| x.0).collect();
            at.len() == 2 && lang == EL && syllables(&w[at[0]..]) == 3 && syllables(&w[at[1]..]) == 1 && lower_ok(&(w[..at[1]].to_string() + &plain(&w[at[1]..])))
        };
        let how = |w: &str| { let mut c = said[lang].get(w).cloned().unwrap_or_default(); c.add(&web[lang].get(w).cloned().unwrap_or_default()); c };
        // Όνομα που δεν ξέρει κανείς, αλλά γράφεται πάντα με κεφαλαίο και μέσα στην πρόταση.
        // Στα αγγλικά μετρούν μόνο οι συνομιλίες: το web έχει παντού ελληνικά τοπωνύμια με λατινικά.
        let named = |w: &str| { let c = if lang == EL { how(w) } else { said[lang].get(w).cloned().unwrap_or_default() }; c.cap >= 100 && c.cap as f32 > 9.0 * c.lower as f32 || c.upper >= 50 && c.upper > 9 * (c.lower + c.cap) };
        let mut by_plain: Map<String, f64> = Map::default();
        let mut by_sound: Map<String, f64> = Map::default();
        for (w, p, ..) in v.iter().filter(|x| lower_ok(x.0) || name_ok(x.0)) {
            for (m, k) in [(&mut by_plain, plain(w)), (&mut by_sound, sound(w))] {
                let e = m.entry(k).or_default();
                *e = e.max(*p);
            }
        }
        let count: Map<&str, f64> = v.iter().map(|x| (x.0.as_str(), x.1)).collect();
        let more = |m: &Map<String, f64>, k: &str, p: f64| m.get(k).is_some_and(|&q| q > p);
        let mut starts: Vec<(&str, f64)> = by_plain.iter().map(|(k, &p)| (k.as_str(), p)).collect();
        starts.sort_by(|a, b| a.0.cmp(b.0));
        let rare = knob("KB_RARE", 8.0);
        let keep = par(nt, |i| v.iter().skip(i).step_by(nt).map(|&(w, p, s, b)| {
            if extra.contains(w.as_str()) { return true }
            let size = w.chars().count();
            if w.contains('\'') {
                // Συντομεύσεις και κτητικά: ό,τι ξέρει το Βικιλεξικό, ή γνωστή λέξη με κανονική κατάληξη. Όχι «did'nt».
                let base = ["n't", "'s", "'ll", "'re", "'ve", "'d", "'m"].iter().find_map(|e| w.strip_suffix(e));
                let fine = base.is_some_and(|k| !k.ends_with('s') && !k.contains('\'') && (lower_ok(k) || name_ok(k)));
                return ELISIONS.contains(&w.as_str()) || s + b >= 60.0 && !w.ends_with("'nt") && (lang == EN && wikt_any.contains(w.as_str()) || fine);
            }
            // Στις πολύ κοντές «λέξεις» τα σκουπίδια είναι περισσότερα από τις λέξεις.
            if given.contains_key(w) { return true }
            let floor = match size { 2 => 1.2e-5, 3 => 1e-6, _ => 0.0 };
            if p < floor { return false }
            // Το «σ» στο τέλος, και το αρχικό κεφαλαίο με τόνο που χάθηκε στους υποτίτλους («λλωστε»).
            if lang == EL && w.ends_with('σ') || ["ά", "έ", "ή", "ί", "ό", "ύ", "ώ"].iter().any(|a| !accented(w) && !lower_ok(w) && count.get(format!("{a}{w}").as_str()).is_some_and(|&q| q > p * 0.5)) { return false }
            // Οι μονοσύλλαβες δεν παίρνουν τόνο: οι υπότιτλοι είναι γεμάτοι «τί» και «μού».
            if lang == EL && accented(w) && syllables(w) == 1 && !["ή", "πού", "πώς"].contains(&w.as_str()) && lower_ok(&plain(w)) { return false }
            // Το ίδιο και «γιά», «ποιός», «δυό». Τα «μία» και «δύο» τονίζονται στο πρώτο φωνήεν και είναι σωστά.
            if lang == EL && accented(w) && SYNIZESIS.contains(&plain(w).as_str()) && !w.chars().find(|c| "αεηιουωάέήίόύώ".contains(*c)).is_some_and(|c| bare(c) != c) { return false }
            if lower_ok(w) || double(w) { return if lang == EL { s + b >= rare } else { s + b >= 40.0 } }
            // Τα σύντομα ξένα ονόματα («Ποτ», «Λεξ») πέφτουν πάνω σε μισές λέξεις: μένουν όσα λέγονται συχνά.
            if name_ok(w) { let c = how(w); return c.cap + c.upper >= c.lower && s + b >= if lang == EL { 8.0 } else { 60.0 } && p >= match size { 3 => 1e-5, 4 => 1.5e-6, _ => 0.0 } }
            let bare = plain(w);
            // Ίδια γράμματα ή ίδιος ήχος με κανονική λέξη: λάθος στον τόνο ή στην ορθογραφία.
            if more(&by_plain, &bare, p * 0.3) || lang == EL && more(&by_sound, &sound(w), p) { return false }
            if lang == EL && !accented(w) && syllables(w) > 1 { return false }
            let name = named(w);
            if !name {
                if s + b < if lang == EL { 80.0 } else { 2000.0 } { return false }
                if lang == EN && !wikt_any.contains(w.as_str()) { return false }
                // Δύο λέξεις κολλημένες.
                let c: Vec<char> = bare.chars().collect();
                if (2..size.saturating_sub(2)).any(|k| [&c[..k], &c[k..]].iter().all(|x| more(&by_plain, &x.iter().collect::<String>(), if x.len() == 2 { 1e-3 } else { 3e-6 }))) { return false }
                // Η αρχή μιας λέξης που κόπηκε στην αλλαγή γραμμής: «ανάπτυ».
                let from = starts.partition_point(|x| x.0 < bare.as_str());
                if size > 4 && starts[from..].iter().take_while(|x| x.0.starts_with(&bare)).any(|x| x.1 > p * 8.0 && x.0.chars().count() > size + 1) { return false }
            }
            !near(&bare, abc).iter().any(|k| more(&by_plain, k, p * if name { 60.0 } else { 8.0 }))
        }).collect::<Vec<_>>());
        let why = std::env::var("KB_WORDS").ok();
        let mut log_out = String::new();
        let mut v: Vec<(&String, f64)> = v.iter().enumerate().filter_map(|(i, &(w, p, s, b))| {
            let ok = keep[i % nt][i / nt];
            if why.is_some() {
                let kind = if lower_ok(w) { "λέξη" } else if name_ok(w) { "όνομα" } else if double(w) { "δύο-τόνοι" } else { "άγνωστη" };
                log_out += &format!("{}\t{kind}\t{w}\t{s}\t{b}\n", if ok { '+' } else { '-' });
            }
            ok.then(|| (w, if extra.contains(w.as_str()) { p.max(if rarer.contains(w) { 2e-6 } else { 1e-5 }) } else if given.contains_key(w) { p.max(2e-6) } else { p }))
        }).collect();
        if let Some(d) = &why { std::fs::write(format!("{d}/words_{}.tsv", ["el", "en"][lang]), log_out).unwrap() }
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
                if bare { r > 0.999 && *p > 2e-6 } else { r > if extra { 0.05 } else if lower_ok(w) { 0.0002 } else { 0.001 } }
            });
        }
        v.sort_by(|a, b| b.1.total_cmp(&a.1).then(a.0.cmp(b.0)));
        v.truncate(if lang == EL { 250_000 } else { 80_000 });
        let tot: f64 = v.iter().map(|x| x.1).sum();
        for (w, p) in &v {
            id.insert(w.to_string(), words.len() as u32);
            let c = how(w);
            let fixed = extra.contains(w.as_str());
            let cap = !fixed && (*w == "i" || w.starts_with("i'") || name_ok(w) && !lower_ok(w) || (c.cap >= 4 && c.cap > c.lower * 3));
            let all = !fixed && c.upper >= 8 && c.upper > 3 * (c.lower + c.cap) && !w.contains('\'');
            words.push(if let Some(w) = written.get(w.as_str()) { w.to_string() } else if let Some(n) = given.get(*w).filter(|_| !lower_ok(w) || c.cap > c.lower) { n.clone() } else if all { w.chars().flat_map(|c| bare(c).to_uppercase()).collect() } else if cap { title(w) } else { w.to_string() });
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
    // Κάθε λέξη με τις δύο προηγούμενες, μοιρασμένες ανάλογα με τη μεσαία: έτσι κάθε μερίδιο μετριέται χωριστά.
    let push = |out: &mut Vec<Vec<u64>>, ids: &[u32], times: usize| {
        for w in ids.windows(3).filter(|w| w[2] >= FIRST_WORD) {
            let k = (w[0] as u64) << 40 | (w[1] as u64) << 20 | w[2] as u64;
            (0..times).for_each(|_| out[w[1] as usize % nt].push(k));
        }
    };
    // Οι συνομιλίες είναι πολύ περισσότερες· τα γραπτά κείμενα μετρούν λίγο παραπάνω, για να μη χάνεται ο γραπτός λόγος.
    let (web_times, xnli_times) = (knob("KB_WEB", 2.0) as usize, knob("KB_XNLI", 4.0) as usize);
    let grams = par(nt, |i| {
        let mut out: Vec<Vec<u64>> = vec![vec![]; nt];
        let mut seen: Set<u64> = Set::default();
        let mut kept = [0usize; 2];
        let mut ids: Vec<u32> = vec![];
        // Επιστρέφει πόσες λέξεις έχει, πόσες είναι άγνωστες, και πόσο μοιάζει με κουβέντα.
        let read = |ids: &mut Vec<u32>, text: &str, side: usize| {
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
            (n, unk, sum)
        };
        for (l, xnli) in pcs[i].lines().map(|l| (l, false)).chain(xns[i].lines().map(|l| (l, true))) {
            let Some((e, g)) = l.split_once('\t') else { continue };
            for (side, text) in [g, e].into_iter().enumerate() {
                let mut h = Fx::default();
                h.write(text.as_bytes());
                if !seen.insert(h.finish()) { continue }
                let (n, unk, sum) = read(&mut ids, text, side);
                if n < 3 || unk * 4 > n { continue }
                if !xnli && sum / (n as f32) < if side == EL { -0.55 } else { -0.45 } { continue }
                kept[0] += 1;
                push(&mut out, &ids, if xnli { xnli_times } else { web_times });
            }
        }
        for side in [EL, EN] {
            share(&talk[side], i, nt, |l| {
                let (n, unk, _) = read(&mut ids, l, side);
                if n == 0 || unk * 3 > n { return }
                kept[1] += 1;
                push(&mut out, &ids, 1);
            });
        }
        (out, kept)
    });
    log(format!("προτάσεις: web {}, συνομιλίες {}", grams.iter().map(|g| g.1[0]).sum::<usize>(), grams.iter().map(|g| g.1[1]).sum::<usize>()));
    drop(pc);
    drop(talk);
    type Table = (Vec<(u64, u32)>, Map<u64, u32>);
    let counted: Vec<(Table, Table)> = par(nt, |i| {
        let mut v: Vec<u64> = Vec::with_capacity(grams.iter().map(|g| g.0[i].len()).sum());
        grams.iter().for_each(|g| v.extend(&g.0[i]));
        v.sort_unstable();
        let (mut tri, mut tt): Table = Default::default();
        for c in v.chunk_by(|a, b| a == b) {
            *tt.entry(c[0] >> 20).or_default() += c.len() as u32;
            tri.push((c[0], c.len() as u32));
        }
        let mut two: Vec<(u64, u32)> = tri.iter().map(|x| (x.0 & 0xff_ffff_ffff, x.1)).collect();
        two.sort_unstable();
        let (mut bi, mut bt): Table = Default::default();
        for c in two.chunk_by(|a, b| a.0 == b.0) {
            let n = c.iter().map(|x| x.1).sum();
            *bt.entry(c[0].0 >> 20).or_default() += n;
            if n >= 3 { bi.push((c[0].0, n)) }
        }
        tri.retain(|x| x.1 >= 4);
        ((bi, bt), (tri, tt))
    });
    drop(grams);
    let join = |part: fn(&(Table, Table)) -> &Table| -> Table {
        let mut o: Vec<(u64, u32)> = counted.iter().flat_map(|c| part(c).0.iter().copied()).collect();
        o.sort_unstable();
        (o, counted.iter().flat_map(|c| part(c).1.iter().map(|(&k, &n)| (k, n))).collect())
    };
    let (mut bi, bt) = join(|c| &c.0);
    let (mut tri, tt) = join(|c| &c.1);
    drop(counted);
    log(format!("bigrams {} trigrams {}", bi.len(), tri.len()));

    // 4. Absolute discounting με παρεμβολή.
    const D: f64 = 0.75;
    let lang_mix = |c1: u32| if en[c1 as usize] { [0.03f64, 0.97] } else { [0.97, 0.03] };
    let kept = |v: &Vec<(u64, u32)>| {
        let mut k: Map<u64, f64> = Map::default();
        for (g, c) in v { *k.entry(g >> 20).or_default() += *c as f64 - D }
        k
    };
    // Λίγη επιπλέον μάζα στα unigram: το corpus δεν είναι συνομιλίες.
    let lam = |k: Option<&f64>, t: Option<&u32>, s: f64| match (k, t) {
        (Some(k), Some(&t)) => 1.0 - k / (t as f64 + s),
        _ => 1.0,
    };
    // Φεύγει ό,τι δεν προσφέρει: ζεύγη και τριάδες που το απλούστερο μοντέλο μαντεύει σχεδόν το ίδιο καλά. Έτσι χωρά πολύ περισσότερο κείμενο στα ίδια MB.
    let (cut2, cut3) = (knob("KB_CUT2", 40.0), knob("KB_CUT3", 80.0));
    {
        let (kb, kt) = (kept(&bi), kept(&tri));
        let lb = |c: u64| lam(kb.get(&c), bt.get(&c), 8.0);
        let lt = |c: u64| lam(kt.get(&c), tt.get(&c), 3.0);
        let base = |c1: u64, w: u64| lb(c1) * lang_mix(c1 as u32)[en[w as usize] as usize] * (uni[w as usize] as f64).exp();
        let p2: Vec<f64> = bi.iter().map(|&(g, c)| (c as f64 - D) / (bt[&(g >> 20)] as f64 + 8.0) + base(g >> 20, g & 0xfffff)).collect();
        let at = |g: u64| bi.binary_search_by_key(&g, |x| x.0).ok();
        let worth: Vec<bool> = par(nt, |i| tri.iter().skip(i).step_by(nt).map(|&(g, c)| {
            let Some(_) = at(g >> 20) else { return false };
            let (cx, two) = (g >> 20, g & 0xff_ffff_ffff);
            let low = at(two).map_or_else(|| base(two >> 20, two & 0xfffff), |i| p2[i]);
            let p = (c as f64 - D) / (tt[&cx] as f64 + 3.0) + lt(cx) * low;
            (c as f64 - D) * (p / (lt(cx) * low)).ln() > cut3
        }).collect::<Vec<_>>()).into_iter().enumerate().fold(vec![false; tri.len()], |mut o, (i, p)| {
            p.into_iter().enumerate().for_each(|(k, x)| o[i + k * nt] = x);
            o
        });
        let mut it = worth.iter();
        tri.retain(|_| *it.next().unwrap());
        // Ένα ζεύγος μένει και όταν το χρειάζεται τριάδα που αρχίζει από αυτό.
        let used: Set<u64> = tri.iter().map(|x| x.0 >> 20).collect();
        let mut it = p2.iter();
        bi.retain(|&(g, c)| {
            let (p, b) = (it.next().unwrap(), base(g >> 20, g & 0xfffff));
            used.contains(&g) || (c as f64 - D) * (p / b).ln() > cut2
        });
        log(format!("μετά το κλάδεμα: bigrams {} trigrams {}", bi.len(), tri.len()));
    }
    let kb = kept(&bi);
    let kt = kept(&tri);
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
