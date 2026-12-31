//! Ό,τι μαθαίνει το πληκτρολόγιο από τον χρήστη: νέες λέξεις και ποια λέξη ακολουθεί ποια.
//! Μένει σε ένα απλό αρχείο κειμένου στη συσκευή.

use crate::layout::word_keys;
use crate::model::*;
use std::collections::{HashMap, HashSet};

/// Μια άγνωστη λέξη μπαίνει στο λεξικό αφού μαζέψει τόσους βαθμούς.
const LEARN_AFTER: f32 = 3.0;
/// Απλώς γράφτηκε / τη διάλεξε από την μπάρα / την κράτησε πατημένη για προσθήκη.
pub const TYPED: f32 = 1.0;
pub const PICKED: f32 = 1.5;
pub const ADDED: f32 = 6.0;

/// Όρια σε όσα κρατά το αρχείο: ζευγάρια λέξεων, και άγνωστες λέξεις που δεν μπήκαν ακόμα στο λεξικό.
/// Όσες μπήκαν στο λεξικό δεν σβήνονται ποτέ μόνες τους.
pub const MAX_PAIRS: usize = 60_000;
pub const MAX_UNKNOWN: usize = 3_000;
/// Το ρολόι μετρά γραμμένες λέξεις, όχι μέρες: ένα χτύπημα ανά τόσες.
const TICK: u32 = 1000;
/// Μετά από τόσα χτυπήματα χωρίς να ξαναγραφτεί, κάτι μετρά για μισό όταν πρέπει να διαλέξουμε τι θα ξεχαστεί.
const HALF_LIFE: f32 = 100.0;

/// Πόσες φορές γράφτηκε κάτι και πότε την τελευταία.
#[derive(Clone, Copy, Default)]
struct Habit {
    n: f32,
    at: u32,
}

impl Habit {
    fn worth(self, now: u32) -> f32 {
        self.n * 0.5f32.powf(now.saturating_sub(self.at) as f32 / HALF_LIFE)
    }
}

/// Κρατά τα `max` πιο χρήσιμα. Ο πρώτος αριθμός είναι η αξία.
fn best<T>(v: &mut Vec<(f32, T)>, max: usize) {
    if v.len() > max {
        v.select_nth_unstable_by(max, |a, b| b.0.total_cmp(&a.0));
        v.truncate(max);
    }
}

#[derive(Clone, Default)]
pub struct User {
    pub words: Vec<String>,
    count: Vec<Habit>,
    /// Λέξη με πεζά → θέση στο `words`.
    index: HashMap<String, u32>,
    /// Λέξεις του γενικού λεξικού που ο χρήστης διάλεξε να γράφονται με άλλα κεφαλαία («apple», «Κόκκινος»), με τους βαθμούς τους.
    forms: HashMap<u32, (String, f32)>,
    /// Πόσες λέξεις έχουν γραφτεί συνολικά.
    typed: u32,
    pub nodes: Vec<Node>,
    pub node_words: Vec<u32>,
    uni: HashMap<u32, f32>,
    total: f32,
    next: HashMap<u32, (f32, HashMap<u32, Habit>)>,
}

pub fn is_latin(w: &str) -> bool {
    w.bytes().next().is_some_and(|b| b.is_ascii())
}

impl User {
    pub fn uni_lp(&self, i: usize) -> f32 {
        (self.count[i].n * 2e-5).ln().min(-5.0)
    }

    /// Ανακατεύει τις συνήθειες του χρήστη με το γενικό μοντέλο.
    pub fn mix(&self, lp: f32, c1: u32, w: u32) -> f32 {
        if self.total == 0.0 {
            return lp;
        }
        let l1 = 0.12 * self.total / (self.total + 100.0);
        let mut p = (1.0 - l1) * lp.exp() + l1 * self.uni.get(&w).map_or(0.0, |c| c / self.total);
        if let Some((t, m)) = self.next.get(&c1) {
            let l2 = 0.35 * t / (t + 3.0);
            p = (1.0 - l2) * p + l2 * m.get(&w).map_or(0.0, |c| c.n / t);
        }
        p.ln()
    }

    fn rebuild(&mut self, m: &Model) {
        let n = m.words.len() as u32;
        let ids: Vec<u32> = (0..self.words.len() as u32).filter(|&i| self.count[i as usize].n >= LEARN_AFTER).collect();
        let list: Vec<(String, u32, bool, f32)> =
            ids.iter().map(|&i| (self.words[i as usize].to_lowercase(), n + i, is_latin(&self.words[i as usize]), self.uni_lp(i as usize))).collect();
        (self.nodes, self.node_words) = build_trie(&list, m.nodes.len() as u32, m.node_words.len() as u32);
    }

    /// Πώς γράφεται μια λέξη.
    pub fn name<'a>(&'a self, m: &'a Model, w: u32) -> &'a str {
        match (w as usize).checked_sub(m.words.len()) {
            Some(i) => &self.words[i],
            None => self.forms.get(&w).filter(|f| f.1 >= LEARN_AFTER).map_or(&m.words[w as usize], |f| &f.0),
        }
    }

    /// Κρατά τα κεφαλαία μιας λέξης όπως τα θέλει ο χρήστης.
    fn spell(&mut self, m: &Model, id: u32, w: &str, weight: f32) {
        match (id as usize).checked_sub(m.words.len()) {
            // Δική του λέξη: κεφαλαίο που έβαλε μένει, και φεύγει μόνο αν διαλέξει ο ίδιος τη μορφή με τα μικρά.
            Some(i) => {
                if weight > TYPED || w.contains(char::is_uppercase) {
                    self.words[i] = w.into();
                }
            }
            None if weight > TYPED && w == m.words[id as usize] => {
                self.forms.remove(&id);
            }
            // Λέξη του λεξικού: με μικρά αρκεί να τη διαλέξει από την μπάρα, με κεφαλαίο πρέπει να την προσθέσει ο ίδιος,
            // γιατί το «Κόκκινος» μπορεί να είναι όνομα μόνο αυτή τη φορά.
            None if weight >= ADDED || weight > TYPED && !w.contains(char::is_uppercase) => {
                let f = self.forms.entry(id).or_default();
                *f = (w.into(), if f.0 == w { f.1 + weight } else { weight });
            }
            None => {}
        }
    }

    pub fn find(&self, m: &Model, w: &str) -> Option<u32> {
        let w = w.to_lowercase();
        m.find(&w).or_else(|| self.index.get(&w).map(|i| m.words.len() as u32 + i))
    }

    fn push(&mut self, w: &str, c: Habit) {
        self.index.entry(w.to_lowercase()).or_insert(self.words.len() as u32);
        self.words.push(w.into());
        self.count.push(c);
    }

    fn now(&self) -> u32 {
        self.typed / TICK
    }

    /// Μαθαίνει από έτοιμο κείμενο. Επιστρέφει true αν άλλαξε το λεξικό.
    pub fn learn(&mut self, m: &Model, before: u32, text: &str, weight: f32) -> bool {
        let mut prev = before;
        let mut changed = false;
        for raw in text.split_whitespace() {
            let w = raw.trim_matches(|c: char| !c.is_alphabetic());
            let plain = w.chars().all(|c| c == '\'' || crate::layout::char_key(c.to_lowercase().next().unwrap_or(c)).is_some());
            if w.is_empty() || !plain {
                prev = BOS;
                continue;
            }
            let id = match self.find(m, w) {
                Some(id) => id,
                // Οι τραβηγμένες λέξεις μένουν έτσι κι αλλιώς όπως γράφτηκαν: δεν γεμίζουν το λεξικό, εκτός αν προστεθούν ρητά.
                None if w.chars().count() < 2 || weight < ADDED && crate::layout::stretched(&word_keys(&w.to_lowercase())) => {
                    prev = BOS;
                    continue;
                }
                None => {
                    self.push(w, Habit::default());
                    (m.words.len() + self.words.len() - 1) as u32
                }
            };
            self.spell(m, id, w, weight);
            self.typed = self.typed.saturating_add(1);
            let at = self.now();
            if id as usize >= m.words.len() {
                let c = &mut self.count[id as usize - m.words.len()];
                *c = Habit { n: c.n + weight, at };
                changed |= c.n >= LEARN_AFTER;
            }
            self.add(prev, id, Habit { n: weight.min(2.0), at });
            prev = if raw.ends_with(['.', '!', '?', ';', '\n']) { BOS } else { id };
        }
        if changed {
            self.rebuild(m);
        }
        changed
    }

    fn add(&mut self, prev: u32, id: u32, h: Habit) {
        *self.uni.entry(id).or_default() += h.n;
        self.total += h.n;
        let e = self.next.entry(prev).or_default();
        e.0 += h.n;
        let c = e.1.entry(id).or_default();
        *c = Habit { n: c.n + h.n, at: c.at.max(h.at) };
    }

    pub fn followers(&self, c1: u32) -> impl Iterator<Item = u32> + '_ {
        self.next.get(&c1).into_iter().flat_map(|x| x.1.keys().copied())
    }

    /// Σβήνει μια λέξη που έμαθε. Οι λέξεις του γενικού λεξικού ξαναγράφονται όπως ήταν.
    pub fn forget(&mut self, m: &Model, w: &str) {
        if let Some(id) = m.find(&w.to_lowercase()) {
            self.forms.remove(&id);
        }
        if let Some(&i) = self.index.get(&w.to_lowercase()) {
            self.count[i as usize].n = 0.0;
            self.rebuild(m);
        }
    }

    /// Γράφει ό,τι έμαθε, ως τα όρια: όταν δεν χωρούν όλα, μένουν έξω όσα γράφτηκαν λίγες φορές και παλιά.
    pub fn save(&self, m: &Model) -> String {
        let (n, now) = (m.words.len(), self.now());
        let mut unknown: Vec<(f32, usize)> =
            (0..self.words.len()).filter(|&i| self.count[i].n > 0.0 && self.count[i].n < LEARN_AFTER).map(|i| (self.count[i].worth(now), i)).collect();
        best(&mut unknown, MAX_UNKNOWN);
        let few: HashSet<usize> = unknown.into_iter().map(|x| x.1).collect();
        let kept = |i: usize| self.count[i].n >= LEARN_AFTER || few.contains(&i);
        let known = |id: u32| id == BOS || (id as usize) < n || kept(id as usize - n);
        let mut pairs: Vec<(f32, (u32, u32, Habit))> = vec![];
        for (&a, (_, to)) in self.next.iter().filter(|x| known(*x.0)) {
            pairs.extend(to.iter().filter(|x| known(*x.0)).map(|(&b, &h)| (h.worth(now), (a, b, h))));
        }
        best(&mut pairs, MAX_PAIRS);

        let name = |i: u32| match i {
            BOS => "<s>",
            i if (i as usize) < n => &m.words[i as usize],
            i => &self.words[i as usize - n],
        };
        let mut s = format!("t {}\n", self.typed);
        for i in (0..self.words.len()).filter(|&i| kept(i)) {
            s += &format!("w {} {} {}\n", self.words[i], self.count[i].n, self.count[i].at);
        }
        let mut forms: Vec<&(String, f32)> = self.forms.values().collect();
        forms.sort_by(|a, b| a.0.cmp(&b.0));
        for (w, n) in forms {
            s += &format!("f {w} {n}\n");
        }
        for (_, (a, b, h)) in pairs {
            s += &format!("n {} {} {} {}\n", name(a), name(b), h.n, h.at);
        }
        s
    }

    /// Διαβάζει και τα αρχεία πριν την 0.10, που δεν έγραφαν πότε.
    pub fn load(m: &Model, s: &str) -> User {
        let mut u = User::default();
        for l in s.lines() {
            let f: Vec<&str> = l.split(' ').collect();
            let at = |i: usize| f.get(i).and_then(|x| x.parse().ok()).unwrap_or(0);
            match f[..] {
                ["t", _] => u.typed = at(1),
                ["w", w, c] | ["w", w, c, _] => u.push(w, Habit { n: c.parse().unwrap_or(0.0), at: at(3) }),
                ["f", w, c] => {
                    if let Some(id) = m.find(&w.to_lowercase()) {
                        u.forms.insert(id, (w.into(), c.parse().unwrap_or(0.0)));
                    }
                }
                ["n", a, b, c] | ["n", a, b, c, _] => {
                    let a = if a == "<s>" { Some(BOS) } else { u.find(m, a) };
                    if let (Some(a), Some(b), Ok(n)) = (a, u.find(m, b), c.parse()) {
                        u.add(a, b, Habit { n, at: at(4) });
                    }
                }
                _ => {}
            }
        }
        u.rebuild(m);
        u
    }
}

impl Model {
    /// Αναζήτηση λέξης (με πεζά) μέσα από το trie.
    pub fn find(&self, w: &str) -> Option<u32> {
        let mut n = 0u32;
        for k in word_keys(w) {
            let nd = &self.nodes[n as usize];
            n = (nd.first..nd.first + nd.n as u32).find(|&c| self.nodes[c as usize].key == k)?;
        }
        let nd = &self.nodes[n as usize];
        self.node_words[nd.words as usize..nd.words as usize + nd.nwords as usize].iter().copied().find(|&i| self.words[i as usize].to_lowercase() == w)
    }
}
