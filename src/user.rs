//! Ό,τι μαθαίνει το πληκτρολόγιο από τον χρήστη: νέες λέξεις και ποια λέξη ακολουθεί ποια.
//! Μένει σε ένα απλό αρχείο κειμένου στη συσκευή.

use crate::layout::word_keys;
use crate::model::*;
use std::collections::HashMap;

/// Μια άγνωστη λέξη μπαίνει στο λεξικό αφού μαζέψει τόσους βαθμούς.
const LEARN_AFTER: f32 = 3.0;
/// Απλώς γράφτηκε / τη διάλεξε από την μπάρα / την κράτησε πατημένη για προσθήκη.
pub const TYPED: f32 = 1.0;
pub const PICKED: f32 = 1.5;
pub const ADDED: f32 = 6.0;

#[derive(Clone, Default)]
pub struct User {
    pub words: Vec<String>,
    count: Vec<f32>,
    pub nodes: Vec<Node>,
    pub node_words: Vec<u32>,
    uni: HashMap<u32, f32>,
    total: f32,
    next: HashMap<u32, (f32, HashMap<u32, f32>)>,
}

pub fn is_latin(w: &str) -> bool {
    w.bytes().next().is_some_and(|b| b.is_ascii())
}

impl User {
    pub fn uni_lp(&self, i: usize) -> f32 {
        (self.count[i] * 2e-5).ln().min(-5.0)
    }

    /// Ανακατεύει τις συνήθειες του χρήστη με το γενικό μοντέλο.
    pub fn mix(&self, lp: f32, c1: u32, w: u32) -> f32 {
        if self.total == 0.0 {
            return lp;
        }
        let get = |m: &HashMap<u32, f32>, t: f32| m.get(&w).map_or(0.0, |c| c / t);
        let l1 = 0.12 * self.total / (self.total + 100.0);
        let mut p = (1.0 - l1) * lp.exp() + l1 * get(&self.uni, self.total);
        if let Some((t, m)) = self.next.get(&c1) {
            let l2 = 0.35 * t / (t + 3.0);
            p = (1.0 - l2) * p + l2 * get(m, *t);
        }
        p.ln()
    }

    fn rebuild(&mut self, m: &Model) {
        let n = m.words.len() as u32;
        let ids: Vec<u32> = (0..self.words.len() as u32).filter(|&i| self.count[i as usize] >= LEARN_AFTER).collect();
        let list: Vec<(String, u32, bool, f32)> =
            ids.iter().map(|&i| (self.words[i as usize].to_lowercase(), n + i, is_latin(&self.words[i as usize]), self.uni_lp(i as usize))).collect();
        (self.nodes, self.node_words) = build_trie(&list, m.nodes.len() as u32, m.node_words.len() as u32);
    }

    pub fn find(&self, m: &Model, w: &str) -> Option<u32> {
        let w = w.to_lowercase();
        m.find(&w).or_else(|| self.words.iter().position(|x| x.to_lowercase() == w).map(|i| (m.words.len() + i) as u32))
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
                None if w.chars().count() < 2 => {
                    prev = BOS;
                    continue;
                }
                None => {
                    self.words.push(w.to_string());
                    self.count.push(0.0);
                    (m.words.len() + self.words.len() - 1) as u32
                }
            };
            if id as usize >= m.words.len() {
                self.count[id as usize - m.words.len()] += weight;
                changed = true;
            }
            self.add(prev, id, weight.min(2.0));
            prev = if raw.ends_with(['.', '!', '?', ';', '\n']) { BOS } else { id };
        }
        if changed {
            self.rebuild(m);
        }
        changed
    }

    fn add(&mut self, prev: u32, id: u32, n: f32) {
        *self.uni.entry(id).or_default() += n;
        self.total += n;
        let e = self.next.entry(prev).or_default();
        e.0 += n;
        *e.1.entry(id).or_default() += n;
    }

    pub fn followers(&self, c1: u32) -> impl Iterator<Item = u32> + '_ {
        self.next.get(&c1).into_iter().flat_map(|x| x.1.keys().copied())
    }

    /// Σβήνει μια λέξη που έμαθε. Οι λέξεις του γενικού λεξικού δεν αλλάζουν.
    pub fn forget(&mut self, m: &Model, w: &str) {
        if let Some(i) = self.words.iter().position(|x| x.to_lowercase() == w.to_lowercase()) {
            self.count[i] = 0.0;
            self.rebuild(m);
        }
    }

    pub fn save(&self, m: &Model) -> String {
        let name = |i: u32| match i {
            BOS => "<s>",
            i if (i as usize) < m.words.len() => &m.words[i as usize],
            i => &self.words[i as usize - m.words.len()],
        };
        let mut s = String::new();
        for (w, c) in self.words.iter().zip(&self.count).filter(|x| *x.1 > 0.0) {
            s += &format!("w {w} {c}\n");
        }
        for (a, (_, m2)) in &self.next {
            for (b, c) in m2 {
                s += &format!("n {} {} {c}\n", name(*a), name(*b));
            }
        }
        s
    }

    pub fn load(m: &Model, s: &str) -> User {
        let mut u = User::default();
        for l in s.lines() {
            let f: Vec<&str> = l.split(' ').collect();
            match f[..] {
                ["w", w, c] => {
                    u.words.push(w.into());
                    u.count.push(c.parse().unwrap_or(0.0));
                }
                ["n", a, b, c] => {
                    let a = if a == "<s>" { Some(BOS) } else { u.find(m, a) };
                    if let (Some(a), Some(b), Ok(c)) = (a, u.find(m, b), c.parse()) {
                        u.add(a, b, c);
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
