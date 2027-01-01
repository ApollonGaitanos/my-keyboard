//! Λεξικό (trie πάνω στα πλήκτρα) και γλωσσικό μοντέλο trigram, σε συμπαγείς πίνακες.

use crate::layout::word_keys;

pub const BOS: u32 = 0;
pub const UNK_EL: u32 = 1;
pub const UNK_EN: u32 = 2;
pub const FIRST_WORD: u32 = 3;
pub const EL: usize = 0;
pub const EN: usize = 1;

const STEP: f32 = 1.0 / 14.0;
fn q(x: f32) -> u8 {
    (-x / STEP).round().clamp(0.0, 255.0) as u8
}
fn dq(x: u32) -> f32 {
    -(x as f32) * STEP
}

/// N-gram πίνακας: λέξη στα χαμηλά 24 bit, κβαντισμένη log-πιθανότητα στα 8 ψηλά.
pub fn pack(w: u32, lp: f32) -> u32 {
    w | (q(lp) as u32) << 24
}
fn find(s: &[u32], w: u32) -> Option<usize> {
    s.binary_search_by_key(&w, |e| e & 0xff_ffff).ok()
}

#[derive(Clone, Default, Debug)]
pub struct Node {
    pub first: u32,
    pub words: u32,
    pub n: u8,
    pub key: u8,
    pub nwords: u8,
    /// Η καλύτερη unigram log-πιθανότητα κάτω από τον κόμβο, ανά γλώσσα.
    pub best: [u8; 2],
}

#[derive(Default)]
pub struct Model {
    pub words: Vec<String>,
    pub en: Vec<bool>,
    pub uni: Vec<f32>,
    pub bo1: Vec<f32>,
    pub bi_off: Vec<u32>,
    pub bi: Vec<u32>,
    pub bo2: Vec<u8>,
    pub tri_off: Vec<u32>,
    pub tri: Vec<u32>,
    pub chars: [Vec<f32>; 2],
    pub nodes: Vec<Node>,
    pub node_words: Vec<u32>,
}

/// Προεπεξεργασμένα συμφραζόμενα δύο λέξεων.
#[derive(Clone, Copy)]
pub struct Ctx {
    c1: u32,
    bi: (u32, u32),
    tri: (u32, u32),
    bo2: f32,
    pub lang: [f32; 2],
}

pub fn quant_bo(x: f32) -> u8 {
    q(x)
}

const ACCENTS: [(char, char); 9] =
    [('α', 'ά'), ('ε', 'έ'), ('η', 'ή'), ('ι', 'ί'), ('ο', 'ό'), ('υ', 'ύ'), ('ω', 'ώ'), ('ι', 'ϊ'), ('υ', 'ϋ')];
pub fn bare(c: char) -> char {
    ACCENTS.iter().find(|a| a.1 == c).map_or(c, |a| a.0)
}
fn accent(c: char) -> char {
    ACCENTS.iter().find(|a| a.0 == c).map_or(c, |a| a.1)
}

/// Συλλαβές μιας ελληνικής λέξης, χωρίς τη συνίζηση.
pub fn syllables(w: &str) -> usize {
    let k: Vec<char> = w.chars().collect();
    let v = |c: char| "αεηιουωάέήίόύώϊϋΐΰ".contains(c);
    let (mut n, mut i) = (0, 0);
    while i < k.len() {
        if v(k[i]) {
            n += 1;
            if i + 1 < k.len() && matches!((k[i], k[i + 1]), ('α' | 'ε' | 'ο' | 'υ', 'ι' | 'ί') | ('α' | 'ε' | 'ο' | 'η', 'υ' | 'ύ')) {
                i += 1;
            }
        }
        i += 1;
    }
    n
}

impl Model {
    pub fn is_en(&self, w: u32) -> bool {
        self.en[w as usize]
    }

    pub fn best(&self, n: &Node, lang: &[f32; 2]) -> f32 {
        (dq(n.best[0] as u32) + lang[0]).max(dq(n.best[1] as u32) + lang[1])
    }

    pub fn ctx(&self, c2: u32, c1: u32, lang: [f32; 2]) -> Ctx {
        let r = |o: &[u32], i: usize| (o[i], o[i + 1]);
        let mut tri = (0, 0);
        let mut bo2 = 0.0;
        let b = r(&self.bi_off, c2 as usize);
        if let Some(i) = find(&self.bi[b.0 as usize..b.1 as usize], c1) {
            let i = b.0 as usize + i;
            tri = r(&self.tri_off, i);
            bo2 = dq(self.bo2[i] as u32);
        }
        Ctx { c1, bi: r(&self.bi_off, c1 as usize), tri, bo2, lang }
    }

    /// log P(w | c2 c1)
    pub fn logp(&self, c: &Ctx, w: u32) -> f32 {
        let t = &self.tri[c.tri.0 as usize..c.tri.1 as usize];
        if let Some(i) = find(t, w) {
            return dq(t[i] >> 24);
        }
        let b = &self.bi[c.bi.0 as usize..c.bi.1 as usize];
        if let Some(i) = find(b, w) {
            return c.bo2 + dq(b[i] >> 24);
        }
        c.bo2 + self.bo1[c.c1 as usize] + self.uni[w as usize] + c.lang[self.en[w as usize] as usize]
    }

    /// Υποψήφιες επόμενες λέξεις από όσα έχουν εμφανιστεί μετά τα συμφραζόμενα.
    pub fn followers(&self, c: &Ctx) -> Vec<u32> {
        let mut v = self.tri[c.tri.0 as usize..c.tri.1 as usize].to_vec();
        let mut b = self.bi[c.bi.0 as usize..c.bi.1 as usize].to_vec();
        // Τα πιο πιθανά έχουν τη μικρότερη τιμή στα 8 ψηλά bit. Στην αρχή πρότασης είναι χιλιάδες.
        for (x, n) in [(&mut v, 200), (&mut b, 60)] {
            if x.len() > n {
                x.select_nth_unstable(n);
                x.truncate(n);
            }
        }
        v.append(&mut b);
        v.iter().map(|e| e & 0xff_ffff).collect()
    }

    pub fn char_lp(&self, lang: usize, a: u8, b: u8, c: u8) -> f32 {
        self.chars[lang][(a as usize * 27 + b as usize) * 27 + c as usize]
    }

    /// Τόνος για άγνωστη λέξη, από τις γνωστές με την πιο μακριά κοινή κατάληξη
    /// (Σωτηροπουλος -> Σωτηρόπουλος).
    pub fn guess_accent(&self, w: &str) -> String {
        let k: Vec<char> = w.chars().collect();
        // Οι μονοσύλλαβες δεν παίρνουν τόνο: «ευχ», «μπρο».
        if k.len() < 3 || syllables(w) < 2 {
            return w.into();
        }
        let mut best = 0;
        let mut votes = vec![0u32; k.len() + 1];
        for (v, _) in self.words.iter().zip(&self.en).skip(FIRST_WORD as usize).filter(|x| !*x.1) {
            let (mut same, mut acc) = (0, None);
            for (i, c) in v.chars().rev().enumerate() {
                if i >= k.len() || bare(c) != k[k.len() - 1 - i] {
                    break;
                }
                if bare(c) != c && !"ϊϋ".contains(c) {
                    acc = Some(i);
                }
                same = i + 1;
            }
            let Some(a) = acc else { continue };
            if same > best {
                best = same;
                votes.fill(0);
            }
            if same == best {
                votes[a] += 1;
            }
        }
        let top = (0..votes.len()).max_by_key(|&i| votes[i]).unwrap();
        if best < 2 || votes[top] == 0 {
            return w.into();
        }
        let n = k.len() - 1 - top;
        k.iter().enumerate().map(|(i, &c)| if i == n { accent(c) } else { c }).collect()
    }

    pub fn build_trie(&mut self) {
        let list: Vec<_> = (FIRST_WORD..self.words.len() as u32)
            .map(|i| (self.words[i as usize].to_lowercase(), i, self.en[i as usize], self.uni[i as usize]))
            .collect();
        (self.nodes, self.node_words) = build_trie(&list, 0, 0);
    }

    pub fn save(&self) -> Vec<u8> {
        let mut o: Vec<u8> = b"KBE2".to_vec();
        fn put<const N: usize>(o: &mut Vec<u8>, n: usize, it: impl Iterator<Item = [u8; N]>) {
            o.extend((n as u32).to_le_bytes());
            it.for_each(|b| o.extend(b));
        }
        let text = self.words.join("\n");
        put(&mut o, text.len(), text.bytes().map(|b| [b]));
        put(&mut o, self.en.len(), self.en.iter().map(|&b| [b as u8]));
        for f in [&self.uni, &self.bo1, &self.chars[0], &self.chars[1]] {
            put(&mut o, f.len(), f.iter().map(|x| x.to_le_bytes()));
        }
        put(&mut o, self.bo2.len(), self.bo2.iter().map(|&b| [b]));
        put(&mut o, self.nodes.len(), self.nodes.iter().map(|n| {
            let (f, w) = (n.first.to_le_bytes(), n.words.to_le_bytes());
            [f[0], f[1], f[2], f[3], w[0], w[1], w[2], w[3], n.n, n.key, n.nwords, n.best[0], n.best[1]]
        }));
        for f in [&self.bi_off, &self.bi, &self.tri_off, &self.tri, &self.node_words] {
            put(&mut o, f.len(), f.iter().map(|x| x.to_le_bytes()));
        }
        o
    }

    pub fn load(mut d: &[u8]) -> Option<Model> {
        fn take<'a>(d: &mut &'a [u8], n: usize) -> Option<&'a [u8]> {
            let r = d.get(..n)?;
            *d = &d[n..];
            Some(r)
        }
        fn len(d: &mut &[u8]) -> Option<usize> {
            Some(u32::from_le_bytes(take(d, 4)?.try_into().ok()?) as usize)
        }
        fn words(d: &mut &[u8]) -> Option<Vec<u32>> {
            let n = len(d)?;
            Some(take(d, n * 4)?.chunks_exact(4).map(|c| u32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect())
        }
        let floats = |d: &mut &[u8]| Some(words(d)?.into_iter().map(f32::from_bits).collect::<Vec<_>>());
        if take(&mut d, 4)? != b"KBE2" {
            return None;
        }
        let mut m = Model::default();
        let n = len(&mut d)?;
        m.words = std::str::from_utf8(take(&mut d, n)?).ok()?.split('\n').map(String::from).collect();
        let n = len(&mut d)?;
        m.en = take(&mut d, n)?.iter().map(|&b| b != 0).collect();
        m.uni = floats(&mut d)?;
        m.bo1 = floats(&mut d)?;
        m.chars = [floats(&mut d)?, floats(&mut d)?];
        let n = len(&mut d)?;
        m.bo2 = take(&mut d, n)?.to_vec();
        let n = len(&mut d)?;
        m.nodes = take(&mut d, n * 13)?.chunks_exact(13).map(|c| Node {
            first: u32::from_le_bytes([c[0], c[1], c[2], c[3]]),
            words: u32::from_le_bytes([c[4], c[5], c[6], c[7]]),
            n: c[8],
            key: c[9],
            nwords: c[10],
            best: [c[11], c[12]],
        }).collect();
        m.bi_off = words(&mut d)?;
        m.bi = words(&mut d)?;
        m.tri_off = words(&mut d)?;
        m.tri = words(&mut d)?;
        m.node_words = words(&mut d)?;
        Some(m)
    }
}

/// Φτιάχνει trie από (λέξη, id, αγγλική, log-πιθανότητα). Οι δείκτες ξεκινούν από `node0`, `word0`.
pub fn build_trie(list: &[(String, u32, bool, f32)], node0: u32, word0: u32) -> (Vec<Node>, Vec<u32>) {
    let mut paths: Vec<(Vec<u8>, usize)> = vec![];
    for (i, (w, ..)) in list.iter().enumerate() {
        let k = word_keys(w);
        if k.is_empty() {
            continue;
        }
        // Το τελικό ς γράφεται είτε με το πλήκτρο ς είτε με το σ.
        if w.ends_with('ς') {
            let mut k2 = k.clone();
            *k2.last_mut().unwrap() = b's' - b'a';
            paths.push((k2, i));
        }
        paths.push((k, i));
    }
    paths.sort();
    paths.dedup();
    let mut nodes = vec![Node::default()];
    let mut words = vec![];
    // BFS ώστε τα παιδιά κάθε κόμβου να είναι συνεχόμενα.
    let mut queue = std::collections::VecDeque::from([(0usize, 0usize, paths.len(), 0usize)]);
    while let Some((node, mut lo, hi, depth)) = queue.pop_front() {
        let mut best = [f32::MIN; 2];
        for p in &paths[lo..hi] {
            let (_, _, en, lp) = list[p.1];
            best[en as usize] = best[en as usize].max(lp);
        }
        let start = words.len();
        while lo < hi && paths[lo].0.len() == depth {
            words.push(list[paths[lo].1].1);
            lo += 1;
        }
        let first = nodes.len();
        while lo < hi {
            let key = paths[lo].0[depth];
            let mut e = lo;
            while e < hi && paths[e].0[depth] == key {
                e += 1;
            }
            queue.push_back((nodes.len(), lo, e, depth + 1));
            nodes.push(Node { key, ..Default::default() });
            lo = e;
        }
        let n = (nodes.len() - first) as u8;
        let nd = &mut nodes[node];
        nd.best = [q(best[0]), q(best[1])];
        nd.words = word0 + start as u32;
        nd.nwords = (words.len() - start) as u8;
        nd.first = node0 + first as u32;
        nd.n = n;
    }
    (nodes, words)
}
