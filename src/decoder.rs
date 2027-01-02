//! Beam search πάνω σε όλη τη φράση. Το space είναι ένα πλήκτρο σαν τα άλλα:
//! κανένα άγγιγμα δεν «κλειδώνει» πριν φανεί τι ακολουθεί.

use crate::layout::*;
use crate::model::*;
use crate::user::*;
use std::collections::HashMap;
use std::rc::Rc;

mod swipe;
pub use swipe::{Slide, Spot};

#[derive(Clone, Debug)]
pub struct Params {
    /// Απλωμα των αγγιγμάτων γύρω από το κέντρο του πλήκτρου.
    pub sx: f32,
    pub sy: f32,
    /// Πόσο συχνά ένα άγγιγμα πέφτει πολύ μακριά από τον στόχο.
    pub tail: f32,
    /// Βάρος γλωσσικού μοντέλου και σταθερά ανά λέξη.
    pub alpha: f32,
    pub word: f32,
    pub omit: f32,
    pub insert: f32,
    pub swap: f32,
    pub miss_space: f32,
    /// Ορθογραφική σύγχυση ι/η/υ, ο/ω.
    pub ortho: f32,
    pub oov: f32,
    /// Πόσο σπάνια τραβά κάποιος ένα γράμμα επίτηδες («ναιιι»).
    pub stretch: f32,
    /// Μετά το ⌫: πόσο πιο πιθανή πρέπει να είναι η λέξη από τα πλήκτρα, για να κερδίσει εκείνη που φαίνεται.
    pub unseen: f32,
    /// Λέξη που ο χρήστης άρχισε επίτηδες με κεφαλαίο: πόσο πιο πιθανό είναι ένα όνομα του λεξικού, και ένα που δεν ξέρουμε.
    pub cap_name: f32,
    pub cap_new: f32,
    /// Ως ποιο ύψος μέσα στο space, σε σειρές πλήκτρων, ένα άγγιγμα μπορεί να ήταν για το γράμμα από πάνω.
    pub edge: f32,
    /// Προτίμηση σε αυτό που πράγματι πατήθηκε.
    pub literal: f32,
    /// Πόσες λέξεις μπορούν να αλλάξουν, μαζί με αυτήν που γράφεται (0 = όλες). Το εφαρμόζει όποιος καλεί τη μηχανή.
    pub keep: usize,
    pub beam: usize,
    pub width: f32,
    /// false = κλασικό πληκτρολόγιο: κόβει στο space και διορθώνει κάθε λέξη χωριστά.
    pub joint: bool,
    /// Γράψιμο με σύρσιμο.
    pub slide: Slide,
}

impl Default for Params {
    fn default() -> Self {
        Params {
            sx: 0.32,
            sy: 0.42,
            tail: 0.05,
            alpha: 0.75,
            word: 0.0,
            omit: -5.0,
            insert: -5.0,
            swap: -5.0,
            miss_space: -5.0,
            ortho: -4.5,
            oov: -5.0,
            stretch: -5.0,
            unseen: 3.0,
            cap_name: 1.5,
            cap_new: 3.5,
            edge: 0.2,
            literal: 1.5,
            keep: 0,
            beam: 250,
            width: 13.0,
            joint: true,
            slide: Slide::default(),
        }
    }
}

const NONE: u8 = 255;
const OTHER: f32 = -1e6;
const OOV: u32 = u32::MAX;
/// Η μέση του space.
const SURE: (f32, f32) = (5.0, 3.5 * ROW_H);
const UNIFORM: f32 = -4.1; // 1 / εμβαδόν πληκτρολογίου

#[derive(Clone, Copy)]
struct Hyp {
    score: f32,
    f: f32,
    node: u32,
    c2: u32,
    c1: u32,
    hist: u32,
    start: u32,
    /// Αρχή της λέξης που μόλις έκλεισε.
    from: u32,
    pend: u8,
    a: u8,
    b: u8,
    lit: bool,
}

#[derive(Clone, Copy)]
struct Hist {
    prev: u32,
    word: u32,
    start: u32,
    end: u32,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Word {
    pub text: String,
    /// Ποια αγγίγματα έδωσαν τη λέξη.
    pub touches: (usize, usize),
    pub known: bool,
}

/// Επιλογή στην μπάρα: 'r' ό,τι πατήθηκε, 'b' η διόρθωση, 'a' εναλλακτική, 'n' επόμενη λέξη.
#[derive(Clone, Debug)]
pub struct Chip {
    pub kind: char,
    pub label: String,
    /// Όλη η φράση αν επιλεγεί.
    pub full: String,
}

type Key = (u32, u32, u32, u32);

pub struct Decoder<'m> {
    m: &'m Model,
    pub p: Params,
    pub user: Rc<User>,
    greek: bool,
    before: (u32, u32),
    hist: Vec<Hist>,
    touches: Vec<(f32, f32)>,
    /// Τονισμένο γράμμα που διάλεξε ρητά ο χρήστης σε αυτό το άγγιγμα.
    marks: Vec<Option<char>>,
    /// Αγγίγματα που άρχισαν λέξη με κεφαλαίο επίτηδες, όχι επειδή αρχίζει πρόταση.
    caps: Vec<bool>,
    beams: Vec<Vec<Hyp>>,
    /// Αν το τελευταίο άγγιγμα ήταν κενό: οι υποθέσεις όπου είναι σίγουρα κενό. Αυτές φαίνονται, ώστε το κενό να γράφει ό,τι έδειχνε η μπάρα.
    /// Ένα κενό που έπεσε κοντά στα γράμματα μπορεί να αλλάξει σημασία μόνο αν ακολουθήσει κι άλλο γράμμα.
    sure: Vec<Hyp>,
    ctx: HashMap<(u32, u32), Ctx>,
    kept: Option<Kept>,
    /// Τα γράμματα και οι τόνοι της τελευταίας λέξης πριν από το `begin`.
    old: (Vec<u8>, Vec<Option<char>>),
}

/// Η πρώτη λέξη της σύνθεσης, όταν ο χρήστης την πείραξε με το ⌫: ως το επόμενο κενό τα γράμματά της δεν διορθώνονται.
struct Kept {
    /// Ό,τι έμεινε στην οθόνη μετά το ⌫.
    seen: Vec<char>,
    /// Ό,τι έμεινε από τα πλήκτρα που είχαν πατηθεί, αν η οθόνη έδειχνε άλλα γράμματα: κάποιοι σβήνουν χωρίς να κοιτούν.
    raw: Vec<u8>,
    /// Μορφή που έσβησε μαζί με τον τόνο της («πώς»): αν υπάρχει και άλλη («πως»), προτιμάται εκείνη.
    refused: String,
    /// Τόνοι που είχε διαλέξει ο ίδιος με κράτημα.
    marks: Vec<Option<char>>,
}

struct Spelled {
    score: f32,
    /// Η πιο πιθανή λέξη με αυτά τα γράμματα.
    word: Option<String>,
    /// Αν υπάρχει λέξη που αρχίζει έτσι.
    starts: bool,
}

fn low(c: char) -> char {
    c.to_lowercase().next().unwrap_or(c)
}

impl<'m> Decoder<'m> {
    pub fn new(m: &'m Model, p: Params, greek_layout: bool) -> Self {
        let mut d = Decoder { m, p, user: Default::default(), greek: greek_layout, before: (BOS, BOS), hist: vec![], touches: vec![], marks: vec![], caps: vec![], beams: vec![], sure: vec![], ctx: HashMap::new(), kept: None, old: Default::default() };
        d.reset();
        d
    }

    pub fn reset(&mut self) {
        self.touches.clear();
        self.marks.clear();
        self.caps.clear();
        self.ctx.clear();
        self.hist = vec![Hist { prev: 0, word: BOS, start: 0, end: 0 }];
        self.beams = vec![vec![Hyp { score: 0.0, f: 0.0, node: 0, c2: self.before.0, c1: self.before.1, hist: 0, start: 0, from: 0, pend: NONE, a: 26, b: 26, lit: true }]];
    }

    pub fn set_greek(&mut self, greek: bool) {
        self.greek = greek;
    }

    /// Ξεκινά νέα σύνθεση μετά από κείμενο που υπάρχει ήδη στο πεδίο.
    pub fn begin(&mut self, before: &str) {
        let mut c = (BOS, BOS);
        for w in before.split_inclusive(char::is_whitespace) {
            let t = w.trim_matches(|c: char| !c.is_alphabetic());
            let unk = if is_latin(t) { UNK_EN } else { UNK_EL };
            if !t.is_empty() {
                c = (c.1, self.user.find(self.m, t).unwrap_or(unk));
            }
            if w.contains(['.', '!', '?', ';', '\n', '…']) {
                c = (BOS, BOS);
            }
        }
        self.before = c;
        self.kept = None;
        let (a, b) = self.raw_word();
        self.old = ((a..b).map(|i| self.key(i)).collect(), self.marks[a..b].to_vec());
        self.reset();
    }

    /// Αμέσως μετά το `begin`, ή μετά από `backspace` στην ίδια λέξη.
    pub fn keep(&mut self, seen: &str, raw: &str, refused: &str) {
        let raw = word_keys(&raw.to_lowercase());
        let seen: Vec<char> = seen.chars().collect();
        let (keys, marks) = std::mem::take(&mut self.old);
        // Το ς στο τέλος είναι το ίδιο γράμμα με το σ.
        let same = |(&a, &b): (&u8, &u8)| a == b || self.sigma(a) && self.sigma(b);
        let marks = if raw.len() == seen.len() && raw.len() <= keys.len() && raw.iter().zip(&keys).all(same) { marks[..raw.len()].to_vec() } else { vec![] };
        self.kept = Some(Kept { seen, raw, refused: refused.to_lowercase(), marks });
    }

    /// Πού τελειώνει η λέξη που μένει όπως γράφτηκε.
    fn kept_end(&self) -> Option<usize> {
        self.kept.as_ref().map(|_| (0..self.touches.len()).find(|&i| self.key(i) == SPACE).unwrap_or(self.touches.len()))
    }

    /// Αν ήρθε το κενό μετά από αυτήν.
    fn kept_ended(&self) -> bool {
        self.kept_end().is_some_and(|e| e < self.touches.len())
    }

    /// Τα γράμματα μένουν όπως πατήθηκαν· μπαίνει μόνο ό,τι δεν πληκτρολογεί κανείς, ο τόνος και το κεφαλαίο ονόματος.
    fn kept_text(&self, k: &Kept, end: usize) -> String {
        let n = k.seen.len();
        let accent = k.seen.iter().any(|&c| bare(low(c)) != low(c));
        if end < n || end == n && accent {
            return k.seen[..end].iter().collect();
        }
        let keys: Vec<u8> = (0..end).map(|i| self.key(i)).collect();
        let marks = &self.marks[..end];
        let seen = self.spelled(&keys, marks, &k.refused);
        // Ό,τι έμεινε από λέξη που είχε τόνο και κόπηκε δεν ξαναπαίρνει στην τύχη.
        if end == n && seen.word.is_none() && !k.refused.is_empty() {
            return k.seen.iter().collect();
        }
        let raw = [&k.raw[..], &keys[n..]].concat();
        if end > n && !k.raw.is_empty() && raw != keys && marks[..n].iter().all(|m| m.is_none()) {
            let marks = [&vec![None; k.raw.len()], &marks[n..]].concat();
            let other = self.spelled(&raw, &marks, "");
            if other.score > seen.score + self.p.unseen {
                return self.dressed(&raw, &marks, &k.seen[..1], other);
            }
        }
        self.dressed(&keys, marks, &k.seen, seen)
    }

    /// Οι λέξεις με ακριβώς αυτά τα γράμματα.
    fn spelled(&self, keys: &[u8], marks: &[Option<char>], refused: &str) -> Spelled {
        let look = Look { m: self.m, u: &self.user };
        let same = |a: u8, b: u8| a == b || self.sigma(a) && self.sigma(b);
        let nodes = keys.iter().fold(vec![0], |at, &k| at.iter().flat_map(|&n| look.kids(n)).filter(|&c| same(look.node(c).key, k)).collect());
        let c = self.context(self.before.0, self.before.1);
        let ids = nodes.iter().map(|&n| look.node(n)).flat_map(|n| n.words..n.words + n.nwords as u32).map(|i| look.word(i)).filter(|&w| self.allowed(w));
        let mut words: Vec<(f32, String)> = ids.map(|w| (self.lm(&c, self.before.1, w), self.name(w))).collect();
        // Οι απόστροφοι είναι κι αυτές διόρθωση: το «well» δεν γίνεται «we'll».
        words.retain(|w| w.1.chars().count() == keys.len() && w.1.chars().zip(marks).all(|(c, m)| m.is_none_or(|m| m == low(c))));
        words.sort_by(|a, b| b.0.total_cmp(&a.0));
        if words.len() > 1 && words[0].1.to_lowercase() == refused && words[1].0 > words[0].0 - 5.0 {
            words.remove(0);
        }
        let lang = self.lang();
        let start = nodes.iter().map(|&n| self.m.best(look.node(n), &lang) - 3.0).fold(-30.0, f32::max);
        Spelled { score: words.first().map_or(start, |w| w.0), word: words.into_iter().next().map(|w| w.1), starts: !nodes.is_empty() }
    }

    fn sigma(&self, k: u8) -> bool {
        self.greek && (k == b's' - b'a' || k == b'w' - b'a')
    }

    /// Βάζει τόνο και κεφαλαίο στα γράμματα που πατήθηκαν.
    fn dressed(&self, keys: &[u8], marks: &[Option<char>], seen: &[char], w: Spelled) -> String {
        let end = keys.len();
        let mut plain: Vec<char> = keys.iter().zip(marks).map(|(&k, m)| m.unwrap_or(key_char(k, self.greek))).collect();
        for (i, c) in plain.iter_mut().enumerate().filter(|x| self.sigma(keys[x.0])) {
            *c = if i + 1 == end { 'ς' } else { 'σ' };
        }
        let mut out: Vec<char> = if let Some(w) = w.word {
            w.chars().collect()
        } else if !self.greek || marks.iter().any(|m| m.is_some()) {
            plain
        } else if w.starts && !self.kept_ended() || seen.iter().any(|&c| bare(low(c)) != low(c)) {
            // Μισή λέξη, ή άγνωστη που έχει ήδη τόνο: ο τόνος που φαίνεται μένει εκεί που είναι.
            seen.iter().map(|&c| low(c)).enumerate().filter(|x| bare(x.1) != x.1).for_each(|(i, c)| plain[i] = c);
            plain
        } else if stretched(keys) && end <= self.touches.len() && (0..end).map(|i| self.key(i)).eq(keys.iter().copied()) {
            self.stretched_text(&Hist { prev: 0, word: UNK_EL, start: 0, end: end as u32 }).chars().collect()
        } else {
            self.m.guess_accent(&plain.iter().collect::<String>()).chars().collect()
        };
        if out.last() == Some(&'σ') {
            out[end - 1] = 'ς';
        }
        for (o, _) in out.iter_mut().zip(seen).filter(|x| x.1.is_uppercase()) {
            *o = o.to_uppercase().next().unwrap_or(*o);
        }
        out.into_iter().collect()
    }

    /// Ξαναδιαβάζει τα ίδια αγγίγματα, π.χ. αφού μάθει μια λέξη.
    fn replay(&mut self) {
        let t = std::mem::take(&mut self.touches);
        let k = std::mem::take(&mut self.marks);
        let c = std::mem::take(&mut self.caps);
        self.reset();
        t.into_iter().zip(k).zip(c).for_each(|(((x, y), k), c)| self.press(x, y, k, c));
    }

    pub fn learn(&mut self, before: &str, text: &str, weight: f32) {
        let m = self.m;
        let prev = before.split_whitespace().next_back().filter(|w| w.ends_with(char::is_alphabetic)).and_then(|w| self.user.find(m, w)).unwrap_or(BOS);
        if Rc::make_mut(&mut self.user).learn(m, prev, text, weight) && !self.touches.is_empty() {
            self.replay();
        }
    }

    pub fn forget(&mut self, w: &str) {
        Rc::make_mut(&mut self.user).forget(self.m, w);
        self.replay();
    }

    fn id_en(&self, w: u32) -> bool {
        match (w as usize).checked_sub(self.m.words.len()) {
            Some(i) => is_latin(&self.user.words[i]),
            None => self.m.is_en(w),
        }
    }

    /// Τα γράμματα που πατήθηκαν μετά το τελευταίο space.
    pub fn raw_word(&self) -> (usize, usize) {
        let sp = |i: usize| nearest(self.touches[i].0, self.touches[i].1) == SPACE;
        let mut b = self.touches.len();
        while b > 0 && sp(b - 1) {
            b -= 1;
        }
        let mut a = b;
        while a > 0 && !sp(a - 1) {
            a -= 1;
        }
        (a, b)
    }

    /// Η τελευταία λέξη ακριβώς όπως πατήθηκε.
    pub fn raw_form(&self) -> String {
        let (a, b) = self.raw_word();
        let mut s = self.literal(a, b);
        if s.ends_with('σ') {
            s.pop();
            s.push('ς');
        }
        s
    }

    pub fn len(&self) -> usize {
        self.touches.len()
    }

    pub fn is_empty(&self) -> bool {
        self.touches.is_empty()
    }

    /// Οι γλώσσες δεν ανακατεύονται: κάθε διάταξη γράφει μόνο λέξεις της γλώσσας της.
    fn lang(&self) -> [f32; 2] {
        if self.greek { [0.0, OTHER] } else { [OTHER, 0.0] }
    }

    fn allowed(&self, w: u32) -> bool {
        self.id_en(w) != self.greek
    }

    fn ctx(&mut self, c2: u32, c1: u32) -> Ctx {
        if let Some(c) = self.ctx.get(&(c2, c1)) {
            return *c;
        }
        let c = self.context(c2, c1);
        self.ctx.insert((c2, c1), c);
        c
    }

    fn context(&self, c2: u32, c1: u32) -> Ctx {
        let n = self.m.words.len() as u32;
        // Μετά από αλλαγή γλώσσας ξεκινάμε σαν νέα φράση.
        let known = |w: u32| {
            if w == BOS || !self.allowed(w) {
                BOS
            } else if w < n {
                w
            } else if self.id_en(w) {
                UNK_EN
            } else {
                UNK_EL
            }
        };
        self.m.ctx(known(c2), known(c1), self.lang())
    }

    /// log-πυκνότητα του αγγίγματος για κάθε πλήκτρο (26 = space).
    fn touch_lp(&self, x: f32, y: f32) -> [f32; 27] {
        let p = &self.p;
        let g = |dx: f32, dy: f32| {
            let r = (dx / p.sx).powi(2) + (dy / p.sy).powi(2);
            let n = 1.0 / (std::f32::consts::TAU * p.sx * p.sy);
            // Δεύτερη, πιο πλατιά καμπάνα: τα γρήγορα δάχτυλα έχουν «ουρές».
            (n * ((1.0 - p.tail) * (-0.5 * r).exp() + p.tail / 5.0 * (-0.1 * r).exp()) + 1e-7).ln()
        };
        let mut o = [0.0; 27];
        for (k, c) in CENTERS.iter().enumerate() {
            o[k] = g(x - c.0, y - c.1);
        }
        let mid = (SPACE_X.0 + SPACE_X.1) / 2.0;
        let half = (SPACE_X.1 - SPACE_X.0) / 2.0;
        let dx = ((x - mid).abs() - half + p.sx).max(0.0);
        let norm = (std::f32::consts::TAU.sqrt() * p.sx / (2.0 * half)).ln();
        o[26] = g(dx, y - 3.5 * ROW_H) + norm;
        o
    }

    pub fn touch(&mut self, x: f32, y: f32) {
        self.press(x, y, None, false)
    }

    /// Άγγιγμα με κεφαλαίο που έβαλε ο ίδιος ο χρήστης στην αρχή της λέξης: μάλλον γράφει όνομα.
    pub fn capital(&mut self, x: f32, y: f32) {
        self.press(x, y, None, true)
    }

    /// Το τελευταίο άγγιγμα γίνεται ακριβώς αυτό το γράμμα, με τον τόνο του.
    pub fn accent(&mut self, c: char) {
        let c = c.to_lowercase().next().unwrap_or(c);
        if let (false, Some(k)) = (self.is_empty(), char_key(c)) {
            let cap = *self.caps.last().unwrap();
            self.backspace();
            let (x, y) = CENTERS[k as usize];
            self.press(x, y, Some(c), cap);
        }
    }

    /// Αν πατήθηκε μόνο ένα επιφώνημα («α», «ε», «ω») ενώ η `w` θέλει κι άλλα γράμματα: το «α» δεν γίνεται «θα».
    /// Τα άρθρα όχι: ένα «ο» στη θέση του «το» είναι συνήθως γράμμα που δεν πιάστηκε, και το δείχνουν οι γύρω λέξεις.
    fn whole(&self, start: u32, end: u32, w: u32) -> bool {
        end == start + 1 && self.greek && "αεω".contains(key_char(self.key(start as usize), true)) && word_keys(&self.name(w).to_lowercase()).len() > 1
    }

    /// Ο τόνος που έβαλε ο χρήστης πρέπει να υπάρχει στη λέξη, στην ίδια θέση.
    fn respects(&self, start: u32, end: u32, w: u32) -> bool {
        let (a, b) = (start as usize, end as usize);
        self.marks[a..b.min(self.marks.len())].iter().enumerate().filter_map(|(i, m)| Some((i, (*m)?))).all(|(i, m)| {
            self.name(w).to_lowercase().chars().enumerate().any(|(p, c)| c == m && p.abs_diff(i) <= 1)
        })
    }

    fn press(&mut self, x: f32, y: f32, mark: Option<char>, cap: bool) {
        let space = nearest(x, y) == SPACE;
        if space && (x, y) != SURE {
            self.advance(SURE.0, SURE.1, None, false);
            self.sure = self.beams.pop().unwrap();
            self.drop_last();
        }
        self.advance(x, y, mark, cap);
        if space && (x, y) == SURE {
            self.sure = self.beams.last().unwrap().clone();
        }
    }

    fn drop_last(&mut self) {
        self.touches.pop();
        self.marks.pop();
        self.caps.pop();
    }

    /// Αν πατηθεί τώρα κενό, τι θα γραφτεί. Το ίδιο δείχνει και η μπάρα όσο γράφεται η λέξη: η μεσαία πρόταση είναι πάντα αυτή που θα μπει.
    fn upcoming(&mut self) -> Vec<Word> {
        if self.is_empty() || self.key(self.len() - 1) == SPACE {
            return self.best(1).remove(0);
        }
        self.press(SURE.0, SURE.1, None, false);
        let ws = self.best(1).remove(0);
        self.beams.pop();
        self.drop_last();
        ws
    }

    fn advance(&mut self, x: f32, y: f32, mark: Option<char>, cap: bool) {
        let m = self.m;
        let p = self.p.clone();
        let t = self.touches.len() as u32;
        self.touches.push((x, y));
        self.marks.push(mark);
        self.caps.push(cap);
        let mut lp = self.touch_lp(x, y);
        let near = nearest(x, y);
        let mark = mark.or(self.kept.as_ref().and_then(|k| *k.marks.get(t as usize)?));
        *self.marks.last_mut().unwrap() = mark;
        if near == SPACE && t > 0 && self.kept_end() == Some(t as usize) {
            let text = self.kept_text(self.kept.as_ref().unwrap(), t as usize);
            let word = self.user.find(m, &text).unwrap_or(if self.greek { UNK_EL } else { UNK_EN });
            self.hist.push(Hist { prev: 0, word, start: 0, end: t });
            let f = p.alpha * m.best(&m.nodes[0], &self.lang());
            self.beams.push(vec![Hyp { score: 0.0, f, node: 0, c2: self.before.1, c1: word, hist: self.hist.len() as u32 - 1, start: t + 1, from: 0, pend: NONE, a: 26, b: 26, lit: true }]);
            return;
        }
        let run = if near == SPACE { 0 } else { (0..=t as usize).rev().take_while(|&i| self.key(i) == near).count() };
        let held = if run >= 3 { self.held(run) } else { vec![] };
        if run > 3 && !held.is_empty() {
            self.beams.push(held);
            return;
        }
        if mark.is_some() {
            lp = [f32::MIN; 27];
            lp[near as usize] = 0.0;
        }
        if !p.joint {
            if near == SPACE {
                lp = [f32::MIN; 27];
                lp[26] = 0.0;
            } else {
                lp[26] = f32::MIN;
            }
        }
        // Η ορθογραφική σύγχυση μπαίνει σαν μικρή πιθανότητα στα ομόηχα πλήκτρα.
        let mut lk = lp;
        for set in [&b"ihy"[..], &b"ov"[..]] {
            for &a in set {
                for &b in set {
                    if a != b && self.greek {
                        let (a, b) = ((a - b'a') as usize, (b - b'a') as usize);
                        lk[a] = lk[a].max(lp[b] + p.ortho);
                    }
                }
            }
        }
        let top = lk[..26].iter().cloned().fold(f32::MIN, f32::max);
        let ok = |k: u8| lk[k as usize] > top - 11.0 && lk[k as usize] > -1e30;
        let prev = std::mem::take(self.beams.last_mut().unwrap());
        let mut out = Next { map: HashMap::with_capacity_and_hasher(2048, Default::default()), v: Vec::with_capacity(2048), best: f32::MIN, width: p.width };
        let user = self.user.clone();
        let look = Look { m, u: &user };
        let kids = |n: u32| look.kids(n);

        for h in &prev {
            let lang = self.lang();
            let heur = |n: u32| p.alpha * m.best(look.node(n), &lang);
            if h.pend != NONE {
                if ok(h.pend) {
                    let s = h.score + lk[h.pend as usize];
                    out.push(Hyp { score: s, f: s + heur(h.node), pend: NONE, ..*h });
                }
                continue;
            }
            if h.node == OOV {
                if near != SPACE {
                    let l = !self.greek as usize;
                    let s = h.score + lp[near as usize] + p.alpha * m.char_lp(l, h.a, h.b, near);
                    let f = s + self.drawn(h.start as usize, t as usize + 1).map_or(0.0, |d| d.hope);
                    out.push(Hyp { score: s, f, a: h.b, b: near, ..*h });
                }
                if lp[26] > -30.0 {
                    let w = self.finish_oov(h, t);
                    let s = w.score + lp[26];
                    out.push(Hyp { score: s, f: s + w.f, start: t + 1, ..w });
                }
                continue;
            }
            // Κανονικά γράμματα, αντιμεταθέσεις, γράμματα που λείπουν.
            for c in kids(h.node) {
                let k = look.node(c).key;
                if ok(k) {
                    let s = h.score + lk[k as usize];
                    out.push(Hyp { score: s, f: s + heur(c), node: c, lit: h.lit && k == near, ..*h });
                }
                let e = h.score + p.omit.max(p.swap) + top;
                if e + heur(c) < out.best - p.width {
                    continue;
                }
                for g in kids(c) {
                    let k2 = look.node(g).key;
                    if !ok(k2) {
                        continue;
                    }
                    let hu = heur(g);
                    let mut o = p.omit;
                    if k2 == k {
                        o += 1.0;
                    }
                    let s = h.score + o + lk[k2 as usize];
                    out.push(Hyp { score: s, f: s + hu, node: g, lit: false, ..*h });
                    if k2 != k {
                        let s = h.score + p.swap + lk[k2 as usize];
                        out.push(Hyp { score: s, f: s + hu, node: g, pend: k, lit: false, ..*h });
                    }
                }
            }
            // Άγγιγμα που περισσεύει.
            if p.joint || near != SPACE {
                let s = h.score + p.insert + UNIFORM;
                out.push(Hyp { score: s, f: s + heur(h.node), lit: false, ..*h });
            }
            if h.node == 0 {
                if h.start == t && near != SPACE {
                    let l = !self.greek as usize;
                    let s = h.score + p.oov + if cap { p.cap_new } else { 0.0 } + lp[near as usize] + p.alpha * m.char_lp(l, 26, 26, near);
                    out.push(Hyp { score: s, f: s, node: OOV, a: 26, b: near, ..*h });
                }
                continue;
            }
            // Τέλος λέξης: με space, ή με space που ξεχάστηκε.
            let space = lp[26] > -30.0;
            let ends = [(h.node, 0.0)].into_iter().chain(kids(h.node).map(|c| (c, p.omit)));
            for (n, cost) in ends {
                let nd = look.node(n);
                if nd.nwords == 0 || h.score + cost + heur(n) + if space { lp[26] } else { p.miss_space + top } + 6.0 < out.best - p.width {
                    continue;
                }
                for wi in nd.words..nd.words + nd.nwords as u32 {
                    if !self.allowed(look.word(wi)) || !self.respects(h.start, t, look.word(wi)) || self.whole(h.start, t, look.word(wi)) {
                        continue;
                    }
                    let w = self.finish_word(h, look.word(wi), cost);
                    if space {
                        let s = w.score + lp[26];
                        out.push(Hyp { score: s, f: s + w.f, start: t + 1, ..w });
                    }
                    if p.joint && cost == 0.0 {
                        let lang = self.lang();
                        for c in kids(0) {
                            let k = look.node(c).key;
                            if ok(k) {
                                let s = w.score + p.miss_space + lk[k as usize];
                                out.push(Hyp { score: s, f: s + p.alpha * m.best(look.node(c), &lang), node: c, start: t, lit: k == near, ..w });
                            }
                        }
                    }
                }
            }
        }
        *self.beams.last_mut().unwrap() = prev;
        let mut v = out.v;
        if !held.is_empty() {
            // Μέσα σε τρία ίδια γράμματα δεν αρχίζει άλλη λέξη: «γραμμααα» δεν είναι «γράμμα Αα».
            let first = t - 2;
            v.retain(|h| h.node != OOV && (h.start < first || h.start == first && (h.hist == 0 || self.hist[h.hist as usize].end < first)));
            v.extend(held);
            out.best = v.iter().map(|h| h.f).fold(f32::MIN, f32::max);
        }
        let lim = out.best - p.width;
        v.retain(|h| h.f >= lim);
        if v.len() > p.beam {
            v.select_nth_unstable_by(p.beam, |a, b| b.f.total_cmp(&a.f));
            v.truncate(p.beam);
        }
        if !p.joint && near == SPACE {
            v.sort_by(|a, b| b.score.total_cmp(&a.score));
            v.truncate(1);
        }
        // Αν η λέξη σταμάτησε στη μέση μιας μακριάς («χθεσινοβρα»), καμία υπόθεση δεν τελειώνει εδώ: μένει όπως πατήθηκε, και η φράση συνεχίζεται.
        if near == SPACE && t > 0 && !v.iter().any(|h| h.node == 0) {
            self.touches.pop();
            let raw = self.held(1);
            self.touches.push((x, y));
            for h in raw {
                let w = self.finish_oov(&h, t);
                let s = w.score + lp[26];
                v.push(Hyp { score: s, f: s + w.f, start: t + 1, ..w });
            }
        } else if v.is_empty() && near != SPACE {
            v = self.held(1);
        }
        // Η ιστορία γράφεται μόνο για όσες υποθέσεις επέζησαν.
        for h in &mut v {
            if h.hist & NEW != 0 {
                self.hist.push(out_hist(h, t));
                h.hist = self.hist.len() as u32 - 1;
            }
        }
        self.beams.push(v);
    }

    fn key(&self, i: usize) -> u8 {
        nearest(self.touches[i].0, self.touches[i].1)
    }

    /// Οι υποθέσεις όπου η λέξη με τα `run` ίδια γράμματα στο τέλος μένει όπως πατήθηκε. Ξαναφτιάχνονται από την αρχή της,
    /// γιατί ως το τρίτο γράμμα μπορεί να είχαν κοπεί.
    fn held(&self, run: usize) -> Vec<Hyp> {
        let end = self.touches.len();
        let l = !self.greek as usize;
        let from = self.raw_word().0;
        let mut out = vec![];
        // Η λέξη ίσως αρχίζει μετά από ένα β που ήταν κενό.
        for s in from..=end - run {
            let (mut a, mut b, mut raw) = (26, 26, self.p.oov + if self.caps[s] { self.p.cap_new } else { 0.0 });
            for i in s..end {
                let k = self.key(i);
                let lp = if self.marks[i].is_some() { 0.0 } else { self.touch_lp(self.touches[i].0, self.touches[i].1)[k as usize] };
                raw += lp + self.p.alpha * self.m.char_lp(l, a, b, k);
                (a, b) = (b, k);
            }
            let hope = raw + self.drawn(s, end).map_or(0.0, |d| d.hope);
            let seeds = self.beams[s].iter().filter(|h| h.node == 0 && h.pend == NONE && (h.start == s as u32 || s == from));
            out.extend(seeds.map(|h| Hyp { score: h.score + raw, f: h.score + hope, node: OOV, start: s as u32, a, b, lit: false, ..*h }));
        }
        out.sort_by(|a, b| b.f.total_cmp(&a.f));
        out.truncate(self.p.beam);
        out
    }

    /// Οι θέσεις που μένουν αν κάθε τράβηγμα γίνει ένα ή δύο γράμματα: το «ναιιι» ήταν «ναι», το «αλλλλά» ήταν «αλλά».
    fn short(keys: &[u8]) -> [Vec<usize>; 2] {
        let run = |i: usize| {
            let before = keys[..i].iter().rev().take_while(|&&k| k == keys[i]).count();
            (before, before + keys[i..].iter().take_while(|&&k| k == keys[i]).count())
        };
        [1, 2].map(|keep| (0..keys.len()).filter(|&i| run(i).1 < 3 || run(i).0 < keep).collect())
    }

    /// Αν τα αγγίγματα είναι τραβηγμένη λέξη που χωρίς το τράβηγμα υπάρχει ή αρχίζει έτσι, πόσο πιθανή είναι.
    fn drawn(&self, a: usize, b: usize) -> Option<Drawn> {
        let keys: Vec<u8> = (a..b).map(|i| self.key(i)).collect();
        if !stretched(&keys) || keys.iter().all(|&k| k == keys[0]) {
            return None;
        }
        let look = Look { m: self.m, u: &self.user };
        let nodes = Self::short(&keys).map(|at| look.walk(&at.iter().map(|&i| keys[i]).collect::<Vec<u8>>()));
        let (l, lang) = (!self.greek as usize, self.lang());
        let top = |v: &[u32]| v.iter().map(|&n| self.m.best(look.node(n), &lang)).fold(f32::MIN, f32::max);
        // Τρία ίδια σύμφωνα εκεί που η λέξη έχει ήδη δύο («αλλλά») είναι πάτημα που ξέφυγε, όχι τράβηγμα.
        let vowel = |k: u8| if self.greek { b"aehioyv".contains(&(k + b'a')) } else { b"aeiouy".contains(&(k + b'a')) };
        let slip = |r: &[u8]| r.len() == 3 && !vowel(r[0]);
        if !nodes[1].is_empty() && top(&nodes[1]) >= top(&nodes[0]) - 1.0 && keys.chunk_by(|a, b| a == b).any(slip) {
            return None;
        }
        let (mut x, mut y, mut spell) = (26, 26, self.p.oov);
        for &k in &keys {
            spell += self.p.alpha * self.m.char_lp(l, x, y, k);
            (x, y) = (y, k);
        }
        let nodes = nodes.concat();
        if nodes.is_empty() {
            return None;
        }
        let best = top(&nodes);
        let words = nodes.iter().map(|&n| look.node(n)).flat_map(|n| n.words..n.words + n.nwords as u32).map(|i| look.word(i)).filter(|&w| self.allowed(w)).collect();
        Some(Drawn { hope: (self.p.alpha * best + self.p.stretch - spell).max(0.0), spell, words })
    }

    /// Τραβηγμένη λέξη: τα γράμματα όπως πατήθηκαν, με τον τόνο και το κεφαλαίο που έχει η λέξη χωρίς το τράβηγμα.
    fn stretched_text(&self, h: &Hist) -> String {
        let (a, b) = (h.start as usize, h.end as usize);
        let keys: Vec<u8> = (a..b).map(|i| self.key(i)).collect();
        let mut s: Vec<char> = self.literal(a, b).chars().collect();
        let look = Look { m: self.m, u: &self.user };
        let own = self.m.words.len();
        let words = |k: &[u8]| {
            let nodes = look.walk(k).into_iter().map(|n| look.node(n));
            nodes.flat_map(|n| n.words..n.words + n.nwords as u32).map(|i| look.word(i)).filter(|&w| self.allowed(w)).collect::<Vec<_>>()
        };
        if self.marks[a..b].iter().any(|m| m.is_some()) || keys.iter().all(|&k| k == keys[0]) {
            return s.into_iter().collect();
        }
        if let Some(&w) = words(&keys).iter().find(|&&w| w as usize >= own) {
            return self.name(w);
        }
        // Ανάμεσα σε «έλα» και «Ελα» διαλέγει όπως και στο κανονικό γράψιμο: με τις προηγούμενες λέξεις.
        let word = |i: u32, start: u32| if i == 0 { start } else { self.hist[i as usize].word };
        let c1 = word(h.prev, self.before.1);
        let c2 = if h.prev == 0 { self.before.0 } else { word(self.hist[h.prev as usize].prev, self.before.1) };
        let c = self.context(c2, c1);
        let likely = |w: u32| self.lm(&c, c1, w);
        let short = Self::short(&keys);
        let found = short.iter().flat_map(|at| words(&at.iter().map(|&i| keys[i]).collect::<Vec<u8>>()).into_iter().map(move |w| (w, at)));
        if let Some((w, at)) = found.max_by(|x, y| likely(x.0).total_cmp(&likely(y.0))) {
            let name: Vec<char> = self.name(w).chars().collect();
            let low: Vec<char> = name.iter().filter_map(|c| c.to_lowercase().next()).filter(|&c| char_key(c).is_some()).collect();
            for (&i, c) in at.iter().zip(low).filter(|x| bare(x.1) != x.1) {
                s[i] = c;
            }
            if name[0].is_uppercase() && !name.get(1).is_some_and(|c| c.is_uppercase()) {
                s[0] = s[0].to_uppercase().next().unwrap_or(s[0]);
            }
        }
        s.into_iter().collect()
    }

    fn lm(&self, c: &Ctx, c1: u32, w: u32) -> f32 {
        let lp = match (w as usize).checked_sub(self.m.words.len()) {
            Some(i) => self.user.uni_lp(i) + c.lang[self.id_en(w) as usize],
            None => self.m.logp(c, w),
        };
        self.user.mix(lp, c1, w)
    }

    /// Κλείνει μια λέξη. Στο `f` επιστρέφει την ευρετική της επόμενης.
    fn finish_word(&mut self, h: &Hyp, w: u32, cost: f32) -> Hyp {
        let c = self.ctx(h.c2, h.c1);
        let lit = if h.lit && cost == 0.0 { self.p.literal } else { 0.0 };
        let cap = if self.caps.get(h.start as usize) == Some(&true) && self.user.name(self.m, w).starts_with(char::is_uppercase) { self.p.cap_name } else { 0.0 };
        let s = h.score + cost + self.p.alpha * self.lm(&c, h.c1, w) + self.p.word + lit + cap;
        let lang = self.lang();
        // Με το NEW, το `hist` δείχνει ακόμα στην προηγούμενη λέξη· η εγγραφή γίνεται αν επιζήσει.
        Hyp { score: s, f: self.p.alpha * self.m.best(&self.m.nodes[0], &lang), node: 0, c2: h.c1, c1: w, hist: h.hist | NEW, start: h.start, from: h.start, pend: NONE, a: 26, b: 26, lit: true }
    }

    fn finish_oov(&mut self, h: &Hyp, end: u32) -> Hyp {
        let l = !self.greek as usize;
        let mut h2 = *h;
        h2.score += self.p.alpha * self.m.char_lp(l, h.a, h.b, 26) + self.p.literal;
        if let Some(d) = self.drawn(h.start as usize, end as usize) {
            // Μια τραβηγμένη λέξη είναι όσο πιθανή είναι η ίδια η λέξη, όχι όσο ένα τυχαίο ανακάτεμα γραμμάτων.
            let c = self.ctx(h.c2, h.c1);
            for w in d.words {
                h2.score = h2.score.max(h.score - d.spell + self.p.alpha * self.lm(&c, h.c1, w) + self.p.stretch);
            }
        }
        let w = if self.greek { UNK_EL } else { UNK_EN };
        let c = Hyp { c2: h.c1, c1: w, node: 0, hist: h.hist | NEW, from: h.start, a: 26, b: 26, lit: true, ..h2 };
        let lang = self.lang();
        Hyp { f: self.p.alpha * self.m.best(&self.m.nodes[0], &lang), ..c }
    }

    pub fn backspace(&mut self) {
        if self.is_empty() {
            return;
        }
        self.drop_last();
        self.beams.pop();
        self.ctx.clear();
        // Αν έμεινε κενό στο τέλος, ξαναφαίνεται ό,τι έγραψε εκείνο.
        if let Some(&(x, y)) = self.touches.last().filter(|t| nearest(t.0, t.1) == SPACE) {
            self.drop_last();
            self.beams.pop();
            self.press(x, y, None, false);
        }
    }

    /// Οι καλύτερες ερμηνείες όσων έχουν πατηθεί ως τώρα.
    pub fn best(&mut self, n: usize) -> Vec<Vec<Word>> {
        self.scored(n).into_iter().map(|x| x.1).collect()
    }

    fn scored(&mut self, n: usize) -> Vec<(f32, Vec<Word>)> {
        let user = self.user.clone();
        let look = Look { m: self.m, u: &user };
        let t = self.touches.len() as u32;
        let omit = self.p.omit;
        let spaced = self.p.joint && self.touches.last().is_some_and(|p| nearest(p.0, p.1) == SPACE);
        let beam = if spaced { self.sure.clone() } else { self.beams.last().unwrap().clone() };
        let mut ends: Vec<(f32, u32, Option<Hist>)> = vec![];
        for h in &beam {
            if h.pend != NONE {
                continue;
            }
            if h.node == 0 {
                ends.push((h.score, h.hist, None));
            } else if h.node == OOV {
                let w = self.finish_oov(h, t);
                ends.push((w.score, h.hist, Some(Hist { prev: h.hist, word: w.c1, start: h.start, end: t })));
            } else {
                let kids = look.kids(h.node).map(|c| (c, omit));
                for (n, cost) in [(h.node, 0.0)].into_iter().chain(kids) {
                    let nd = look.node(n);
                    for wi in nd.words..nd.words + nd.nwords as u32 {
                        let id = look.word(wi);
                        if !self.allowed(id) || !self.respects(h.start, t, id) {
                            continue;
                        }
                        let w = self.finish_word(h, id, cost);
                        ends.push((w.score, h.hist, Some(Hist { prev: h.hist, word: id, start: h.start, end: t })));
                    }
                }
            }
        }
        ends.sort_by(|a, b| b.0.total_cmp(&a.0));
        let mut out: Vec<(f32, Vec<Word>)> = vec![];
        for (score, hist, last) in ends {
            let mut ws: Vec<Word> = last.iter().map(|h| self.word(h)).collect();
            let mut i = hist;
            while i != 0 {
                let h = self.hist[i as usize];
                ws.push(self.word(&h));
                i = h.prev;
            }
            ws.reverse();
            self.cover(&mut ws);
            if !out.iter().any(|o| o.1.iter().map(|w| &w.text).eq(ws.iter().map(|w| &w.text))) {
                out.push((score, ws));
                if out.len() == n {
                    break;
                }
            }
        }
        if let (Some(k), true) = (&self.kept, t > 0 && self.kept_end() == Some(t as usize)) {
            // Η διόρθωση μένει στην μπάρα, για όποιον τη θέλει.
            let text = self.kept_text(k, t as usize);
            out.retain(|(_, ws)| ws.len() > 1 || ws.iter().any(|w| w.text != text));
            let known = self.user.find(self.m, &text).is_some();
            let top = out.first().map_or(0.0, |x| x.0);
            out.insert(0, (top, vec![Word { text, touches: (0, t as usize), known }]));
            out.truncate(n);
        }
        if out.is_empty() {
            out.push((0.0, vec![Word { text: self.literal(0, t as usize), touches: (0, t as usize), known: false }]));
        }
        out
    }

    /// Αν το κενό που μόλις πατήθηκε μπορεί να ήταν γράμμα που ξέφυγε: έπεσε πολύ κοντά στα γράμματα, ή άφησε πίσω του κάτι που δεν είναι λέξη.
    /// Τότε η λέξη ίσως δεν έχει τελειώσει («κα ημέρα»), και δεν πρέπει να κλειδώσει ακόμα.
    pub fn doubtful(&mut self) -> bool {
        let Some(&(x, y)) = self.touches.last() else { return false };
        nearest(x, y) == SPACE && (y < (3.0 + self.p.edge) * ROW_H || self.best(1)[0].last().is_some_and(|w| !w.known))
    }

    /// Κλείνει οριστικά τις πρώτες `n` λέξεις, για να μη μεγαλώνει άπειρα η σύνθεση.
    pub fn freeze(&mut self, n: usize) {
        let ws = self.upcoming();
        if n == 0 || n >= ws.len() {
            return;
        }
        let id = |i: usize| self.user.find(self.m, &ws[i].text).unwrap_or(if is_latin(&ws[i].text) { UNK_EN } else { UNK_EL });
        let c1 = id(n - 1);
        let c2 = if n > 1 { id(n - 2) } else { self.before.1 };
        self.before = (c2, c1);
        self.kept = None;
        self.touches.drain(..ws[n].touches.0);
        self.marks.drain(..ws[n].touches.0);
        self.caps.drain(..ws[n].touches.0);
        self.replay();
    }

    /// Οι πιο πιθανές επόμενες λέξεις.
    pub fn predict(&mut self, c2: u32, c1: u32, n: usize) -> Vec<String> {
        let c = self.ctx(c2, c1);
        let mut ids = self.m.followers(&c);
        ids.extend(self.user.followers(c1));
        ids.sort_unstable();
        ids.dedup();
        let mut v: Vec<(f32, u32)> = ids.into_iter().filter(|&w| self.allowed(w)).map(|w| (self.lm(&c, c1, w), w)).collect();
        v.sort_by(|a, b| b.0.total_cmp(&a.0));
        v.into_iter().take(n).map(|x| self.name(x.1)).collect()
    }

    /// Η μπάρα πάνω από τα πλήκτρα. Ό,τι πατήθηκε είναι πάντα εκεί, αν διαφέρει από τη διόρθωση.
    pub fn bar(&mut self) -> Vec<Chip> {
        let chip = |kind, label: &str, head: &str| Chip { kind, label: label.into(), full: format!("{head} {label}").trim().into() };
        if self.touches.is_empty() {
            let (c2, c1) = self.before;
            return self.predict(c2, c1, 3).iter().map(|w| chip('n', w, "")).collect();
        }
        let all = self.scored(5);
        let join = |w: &[Word]| w.iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ");
        let best = &self.upcoming();
        let (a, b) = self.raw_word();
        let cut = best.iter().position(|w| w.touches.1 > a).unwrap_or(best.len());
        let head = join(&best[..cut]);
        let last = join(&best[cut..]);
        let keys = |s: &str| crate::layout::word_keys(&s.to_lowercase().replace('ς', "σ"));
        let raw = self.raw_form();
        let mut out = vec![];
        let spaced = b < self.touches.len();
        // Μετά το space δείχνουμε το ωμό κείμενο μόνο αν άλλαξαν γράμματα, όχι απλώς τόνοι ή κεφαλαία.
        if !raw.is_empty() && raw != last && (!spaced || keys(&raw) != keys(&last)) {
            out.push(chip('r', &raw, &head));
        }
        if spaced {
            let id = |i: usize| best.len().checked_sub(i).map(|i| self.user.find(self.m, &best[i].text).unwrap_or(UNK_EL));
            let c1 = id(1).unwrap_or(self.before.1);
            let c2 = id(2).unwrap_or(self.before.1);
            let full = join(best);
            for w in self.predict(c2, c1, 3) {
                out.push(chip('n', &w, &full));
            }
        } else {
            out.push(chip('b', &last, &head));
            let mut more: Vec<(f32, Chip)> = vec![];
            // Ίδια γράμματα, άλλος τόνος: που/πού, άλλα/αλλά.
            let id = |i: usize| best[..cut].len().checked_sub(i).map_or(if i == 1 { self.before.1 } else { self.before.0 }, |i| self.user.find(self.m, &best[i].text).unwrap_or(UNK_EL));
            let c = self.context(id(2), id(1));
            let lm = |w: &str| self.user.find(self.m, w).map_or(-20.0, |w| self.p.alpha * self.lm(&c, id(1), w));
            for w in self.siblings(&last) {
                more.push((all[0].0 + lm(&w) - lm(&last), chip('a', &w, &head)));
            }
            // Ολόκληρες λέξεις, όταν έχει αρχίσει να φαίνεται ποια είναι.
            let begins: Vec<usize> = (cut..best.len()).filter(|&i| i == cut || i + 1 == best.len()).collect();
            for i in begins.into_iter().filter(|_| b - a > 1) {
                more.extend(self.complete(best[i].touches.0, 4).into_iter().map(|(s, w)| (s, chip('a', &w, &join(&best[..i])))));
            }
            for (s, ws) in &all {
                let i = ws.iter().zip(best).take_while(|(a, b)| a.text == b.text).count().min(ws.len() - 1);
                // Ό,τι δεν είναι λέξη δεν προτείνεται ποτέ· αυτό που πατήθηκε έχει δική του θέση.
                if ws[i..].iter().all(|w| w.known) {
                    more.push((*s, chip('a', &join(&ws[i..]), &join(&ws[..i]))));
                }
            }
            more.sort_by(|a, b| b.0.total_cmp(&a.0));
            for (_, c) in more {
                if !out.iter().any(|o| o.label == c.label) {
                    out.push(c);
                }
            }
        }
        out.truncate(5);
        out
    }

    /// Ό,τι έγραψε ο χρήστης ανάμεσα σε κενά δεν εξαφανίζεται ποτέ ολόκληρο, ακόμα κι αν μοιάζει με τυχαίο άγγιγμα.
    fn cover(&self, ws: &mut Vec<Word>) {
        let mut a = 0;
        for b in 0..=self.touches.len() {
            if b < self.touches.len() && nearest(self.touches[b].0, self.touches[b].1) != SPACE {
                continue;
            }
            if a < b && !ws.iter().any(|w| w.touches.0 < b && w.touches.1 > a) {
                let i = ws.iter().take_while(|w| w.touches.0 < a).count();
                ws.insert(i, Word { text: self.literal(a, b), touches: (a, b), known: false });
            }
            a = b + 1;
        }
    }

    /// Αν αυτά τα γράμματα είναι η αρχή κάποιας λέξης. Τότε ο τόνος δεν μαντεύεται: το «ευχα» ήταν να γίνει «ευχαριστώ», όχι «ευχά».
    fn half(&self, a: usize, b: usize) -> bool {
        let look = Look { m: self.m, u: &self.user };
        look.walk(&(a..b).map(|i| self.key(i)).collect::<Vec<u8>>()).iter().any(|&n| look.node(n).n > 0)
    }

    /// Οι κόμβοι από τους οποίους περνά μια λέξη πριν τελειώσει.
    fn path(&self, w: u32) -> Vec<u32> {
        let look = Look { m: self.m, u: &self.user };
        let keys = word_keys(&self.name(w).to_lowercase());
        let (mut at, mut all) = (vec![0], vec![]);
        for k in &keys[..keys.len().saturating_sub(1)] {
            at = at.iter().flat_map(|&n| look.kids(n)).filter(|&c| look.node(c).key == *k).collect();
            all.extend(&at);
        }
        all
    }

    /// Ολόκληρες λέξεις που αρχίζουν με όσα έχουν πατηθεί, ακόμα και με κάποιο λάθος γράμμα. Μαζί και πόσο πιθανή είναι καθεμία.
    fn complete(&self, start: usize, n: usize) -> Vec<(f32, String)> {
        let look = Look { m: self.m, u: &self.user };
        let lang = self.lang();
        let mut hyps: Vec<&Hyp> = self.beams.last().unwrap().iter().filter(|h| h.pend == NONE && h.node != 0 && h.node != OOV && h.start as usize == start).collect();
        hyps.sort_by(|a, b| b.f.total_cmp(&a.f));
        hyps.truncate(12);
        let mut out: Vec<(f32, u32)> = vec![];
        // Όσες ακολουθούν συχνά την προηγούμενη λέξη, με τους κόμβους από όπου περνά η καθεμία. Ίδιες για όλες τις υποθέσεις με την ίδια προηγούμενη.
        let mut after: HashMap<(u32, u32), Vec<(u32, Vec<u32>)>> = HashMap::new();
        for h in hyps {
            let c = self.context(h.c2, h.c1);
            let next = after.entry((h.c2, h.c1)).or_insert_with(|| {
                let ids = self.m.followers(&c).into_iter().chain(self.user.followers(h.c1)).filter(|&w| w >= FIRST_WORD && self.allowed(w));
                ids.map(|w| (w, self.path(w))).collect()
            });
            let lit = if h.lit { self.p.literal } else { 0.0 };
            let score = |w: u32| h.score + lit + self.p.alpha * self.lm(&c, h.c1, w);
            // Πρώτα όσες ακολουθούν συχνά την προηγούμενη λέξη.
            out.extend(next.iter().filter(|x| x.1.contains(&h.node)).map(|x| (score(x.0), x.0)));
            // Μετά οι πιο συχνές κάτω από αυτόν τον κόμβο: ανοίγει πάντα ο πιο υποσχόμενος.
            let top = |n: u32| self.m.best(look.node(n), &lang);
            let mut open: Vec<(f32, u32)> = look.kids(h.node).map(|n| (top(n), n)).collect();
            for _ in 0..60 {
                let Some(i) = (0..open.len()).max_by(|&a, &b| open[a].0.total_cmp(&open[b].0)) else { break };
                let (_, n) = open.swap_remove(i);
                let nd = look.node(n);
                out.extend((nd.words..nd.words + nd.nwords as u32).map(|i| look.word(i)).filter(|&w| self.allowed(w)).map(|w| (score(w), w)));
                open.extend(look.kids(n).map(|n| (top(n), n)));
            }
        }
        out.retain(|x| self.respects(start as u32, self.touches.len() as u32, x.1));
        out.sort_by(|a, b| b.0.total_cmp(&a.0));
        let mut seen = vec![];
        let words = out.into_iter().filter(|x| !seen.contains(&x.1) && { seen.push(x.1); true });
        words.take(n).map(|(s, w)| (s, self.name(w))).collect()
    }

    fn siblings(&self, w: &str) -> Vec<String> {
        let w = w.to_lowercase();
        let look = Look { m: self.m, u: &self.user };
        let mut n = 0;
        for k in crate::layout::word_keys(&w) {
            match look.kids(n).find(|&c| look.node(c).key == k) {
                Some(c) => n = c,
                None => return vec![],
            }
        }
        let nd = look.node(n);
        if n == 0 || w.contains(' ') {
            return vec![];
        }
        let mut v: Vec<u32> = (nd.words..nd.words + nd.nwords as u32).map(|i| look.word(i)).filter(|&i| self.allowed(i) && self.name(i).to_lowercase() != w).collect();
        v.retain(|&i| self.respects(self.raw_word().0 as u32, self.touches.len() as u32, i));
        v.into_iter().take(2).map(|i| self.name(i)).collect()
    }

    /// Όλη η κατάσταση για την οθόνη, μία εγγραφή ανά γραμμή, πεδία με tab.
    pub fn state(&mut self) -> String {
        let mut s = String::new();
        if !self.touches.is_empty() {
            for w in &self.upcoming() {
                s += &format!("w\t{}\t{}\t{}\n", w.text, w.touches.0, w.touches.1);
            }
        }
        for c in self.bar() {
            s += &format!("c\t{}\t{}\t{}\n", c.kind, c.label, c.full);
        }
        s
    }

    fn name(&self, w: u32) -> String {
        self.user.name(self.m, w).to_string()
    }

    pub fn text(&mut self) -> String {
        self.best(1)[0].iter().map(|w| w.text.as_str()).collect::<Vec<_>>().join(" ")
    }

    /// Ό,τι θα έγραφε ένα πληκτρολόγιο χωρίς διόρθωση.
    pub fn literal(&self, a: usize, b: usize) -> String {
        (a..b).map(|i| self.marks[i].unwrap_or_else(|| key_char(nearest(self.touches[i].0, self.touches[i].1), self.greek))).collect()
    }

    fn word(&self, h: &Hist) -> Word {
        let known = h.word >= FIRST_WORD;
        let (a, b) = (h.start as usize, h.end as usize);
        if let (Some(k), true) = (&self.kept, a == 0 && b < self.touches.len() && self.kept_end() == Some(b)) {
            return Word { text: self.kept_text(k, b), touches: (a, b), known };
        }
        let text = if known {
            self.name(h.word)
        } else {
            let drawn = stretched(&(a..b).map(|i| self.key(i)).collect::<Vec<u8>>());
            let mut s = if drawn { self.stretched_text(h) } else { self.literal(a, b).trim().to_string() };
            if s.ends_with('σ') {
                s.pop();
                s.push('ς');
            }
            if !drawn && self.greek && self.marks[a..b].iter().all(|m| m.is_none()) && !self.half(a, b) { self.m.guess_accent(&s) } else { s }
        };
        Word { text, touches: (a, b), known }
    }
}

struct Drawn {
    /// Πόσο θα κερδίσει η υπόθεση όταν κλείσει η λέξη.
    hope: f32,
    /// Όσα πλήρωσε ως τώρα σαν άγνωστη λέξη.
    spell: f32,
    /// Οι λέξεις χωρίς το τράβηγμα.
    words: Vec<u32>,
}

/// Ενιαία όψη γενικού και προσωπικού λεξικού.
struct Look<'a> {
    m: &'a Model,
    u: &'a User,
}

impl Look<'_> {
    fn node(&self, n: u32) -> &Node {
        self.m.nodes.get(n as usize).unwrap_or_else(|| &self.u.nodes[n as usize - self.m.nodes.len()])
    }

    fn kids(&self, n: u32) -> impl Iterator<Item = u32> {
        let r = |n: &Node| n.first..n.first + n.n as u32;
        let own = if n == 0 { self.u.nodes.first().map_or(0..0, r) } else { 0..0 };
        r(self.node(n)).chain(own)
    }

    /// Οι κόμβοι όπου φτάνουν ακριβώς αυτά τα πλήκτρα, στο γενικό και στο προσωπικό λεξικό.
    fn walk(&self, keys: &[u8]) -> Vec<u32> {
        keys.iter().fold(vec![0], |at, &k| at.iter().flat_map(|&n| self.kids(n)).filter(|&c| self.node(c).key == k).collect())
    }

    fn word(&self, i: u32) -> u32 {
        *self.m.node_words.get(i as usize).unwrap_or_else(|| &self.u.node_words[i as usize - self.m.node_words.len()])
    }
}

const NEW: u32 = 1 << 31;

fn out_hist(h: &Hyp, t: u32) -> Hist {
    Hist { prev: h.hist & !NEW, word: h.c1, start: h.from, end: t }
}

#[derive(Default)]
struct Fx(u64);
impl std::hash::Hasher for Fx {
    fn finish(&self) -> u64 {
        self.0 ^ (self.0 >> 29)
    }
    fn write(&mut self, b: &[u8]) {
        for &c in b {
            self.write_u32(c as u32)
        }
    }
    fn write_u32(&mut self, x: u32) {
        self.0 = (self.0.rotate_left(5) ^ x as u64).wrapping_mul(0x517cc1b727220a95);
    }
}

struct Next {
    map: HashMap<Key, u32, std::hash::BuildHasherDefault<Fx>>,
    v: Vec<Hyp>,
    best: f32,
    width: f32,
}

impl Next {
    fn push(&mut self, h: Hyp) {
        if h.f < self.best - self.width {
            return;
        }
        self.best = self.best.max(h.f);
        let x = h.pend as u32 | (h.a as u32) << 8 | (h.b as u32) << 16;
        let n = if h.node == OOV { OOV - 1 - h.start } else { h.node };
        match self.map.entry((n, h.c1, h.c2, x)) {
            std::collections::hash_map::Entry::Occupied(e) => {
                let o = &mut self.v[*e.get() as usize];
                if h.score > o.score {
                    *o = h;
                }
            }
            std::collections::hash_map::Entry::Vacant(e) => {
                e.insert(self.v.len() as u32);
                self.v.push(h);
            }
        }
    }
}
