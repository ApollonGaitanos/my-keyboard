//! Γράψιμο με σύρσιμο: βρίσκει τη λέξη από το ίχνος του δαχτύλου και τις προηγούμενες λέξεις.
//! Το ίχνος κόβεται σε ίσα βήματα. Κάθε υπόθεση είναι ένας κόμβος του λεξικού και η θέση του ίχνους όπου πέρασε το τελευταίο γράμμα του.

use super::*;

#[derive(Clone, Debug)]
pub struct Slide {
    /// Απόσταση ανάμεσα στα σημεία του ίχνους, σε πλάτη πλήκτρου.
    pub step: f32,
    /// Πόσο μακριά από το κέντρο του πλήκτρου περνά το δάχτυλο: στη μέση της λέξης και στα δύο άκρα.
    pub sx: f32,
    pub sy: f32,
    pub ex: f32,
    pub ey: f32,
    /// Πόσο συχνά περνά πολύ πιο μακριά.
    pub tail: f32,
    /// Ανάμεσα σε δύο γράμματα το δάχτυλο πάει ευθεία: κόστος για κάθε πλάτος πλήκτρου παραπάνω.
    pub bend: f32,
    /// Σταθερά ανά γράμμα.
    pub letter: f32,
    /// Πόσο μετρά η απόσταση όλου του ίχνους από τον δρόμο της λέξης.
    pub shape: f32,
    /// Πόσο πιο χαμηλά από το κέντρο του πλήκτρου ακουμπά και σηκώνεται το δάχτυλο.
    pub low: f32,
    /// Βάρος του γλωσσικού μοντέλου.
    pub alpha: f32,
    /// Ορθογραφική σύγχυση ι/η/υ, ο/ω.
    pub ortho: f32,
    /// Το `bend` και το `letter` για λέξη που αρχίζει ή τελειώνει στο κενό, χωρίς να σηκωθεί το δάχτυλο.
    pub run: (f32, f32),
    /// Πόσο πρέπει να κερδίζουν δύο λέξεις τη μία, όταν το δάχτυλο μόλις που άγγιξε το κενό.
    pub gap: f32,
    pub beam: usize,
    pub width: f32,
}

impl Default for Slide {
    fn default() -> Self {
        Slide { step: 0.25, sx: 0.39, sy: 0.38, ex: 0.4, ey: 0.3, tail: 0.05, bend: 2.0, letter: 0.45, shape: 6.0, low: 0.08, alpha: 0.675, ortho: -4.0, run: (3.0, 0.8), gap: 1.0, beam: 100, width: 11.0 }
    }
}

/// Σημείο του ίχνους, σε μονάδες πλήκτρων.
pub type Spot = (f32, f32);

/// Το ίχνος σε ίσα βήματα, με τα δύο άκρα του στη θέση τους.
fn even(path: &[Spot], step: f32) -> Vec<Spot> {
    let d = |a: Spot, b: Spot| ((a.0 - b.0).powi(2) + (a.1 - b.1).powi(2)).sqrt();
    let len: f32 = path.windows(2).map(|w| d(w[0], w[1])).sum();
    let n = (len / step).round().max(1.0) as usize;
    let step = len / n as f32;
    let mut out = vec![path[0]];
    let mut left = step;
    for w in path.windows(2) {
        let (mut a, b) = (w[0], w[1]);
        let mut l = d(a, b);
        while l >= left && out.len() < n {
            let t = left / l;
            a = (a.0 + (b.0 - a.0) * t, a.1 + (b.1 - a.1) * t);
            out.push(a);
            l -= left;
            left = step;
        }
        left -= l;
    }
    out.push(*path.last().unwrap());
    out
}

#[derive(Clone, Copy)]
struct At {
    node: u32,
    score: f32,
    f: f32,
}

impl Decoder<'_> {
    /// Οι πιο πιθανές λέξεις για ένα ίχνος, μετά από όσα είχε δώσει το `begin`. Το `open` λέει αν η αρχή και το τέλος του
    /// ίχνους είναι πέρασμα από το κενό ή από στίξη, και όχι το πρώτο και το τελευταίο γράμμα.
    pub fn slide(&self, path: &[Spot], open: (bool, bool), n: usize) -> Vec<(f32, String)> {
        self.along(path, open, self.before).into_iter().take(n).map(|(s, w)| (s, self.name(w))).collect()
    }

    /// Αν το ίχνος μόλις που άγγιξε το κενό, και ταιριάζει καλύτερα σε δύο λέξεις παρά σε μία: το σημείο όπου χωρίζονται.
    pub fn cut(&self, path: &[Spot], open: (bool, bool)) -> Option<usize> {
        let up = |s: &Spot| s.1 < 2.7 * ROW_H;
        let first = path.iter().position(up)?;
        let last = path.iter().rposition(up)?;
        let at = (first..=last).max_by(|&a, &b| path[a].1.total_cmp(&path[b].1)).filter(|&i| path[i].1 > 2.8 * ROW_H)?;
        let left = *self.along(&path[..=at], (open.0, true), self.before).first()?;
        let right = self.along(&path[at..], (true, open.1), (self.before.1, left.1)).first()?.0;
        let one = self.along(path, open, self.before).first().map_or(f32::MIN, |x| x.0);
        (left.0 + right > one + self.p.slide.gap).then_some(at)
    }

    fn along(&self, path: &[Spot], open: (bool, bool), before: (u32, u32)) -> Vec<(f32, u32)> {
        let p = &self.p.slide;
        let (bend, letter) = if open.0 || open.1 { p.run } else { (p.bend, p.letter) };
        if path.len() < 2 {
            return vec![];
        }
        let pts = even(path, p.step);
        let end = pts.len() - 1;
        let step = pts.windows(2).map(|w| ((w[0].0 - w[1].0).powi(2) + (w[0].1 - w[1].1).powi(2)).sqrt()).sum::<f32>() / end as f32;
        // Πόσο καλά ταιριάζει κάθε πλήκτρο σε κάθε σημείο.
        let fit = |k: usize, i: usize| {
            let tip = i == 0 && !open.0 || i == end && !open.1;
            let (sx, sy, low) = if tip { (p.ex, p.ey, p.low) } else { (p.sx, p.sy, 0.0) };
            let r = ((pts[i].0 - CENTERS[k].0) / sx).powi(2) + ((pts[i].1 - low - CENTERS[k].1) / sy).powi(2);
            ((1.0 - p.tail) * (-0.5 * r).exp() + p.tail * (-0.1 * r).exp() + 1e-6).ln()
        };
        // Για κάθε πλήκτρο, τα σημεία όπου το ίχνος περνά πιο κοντά του.
        let mut near: Vec<Vec<(usize, f32)>> = (0..26).map(|k| {
            let c: Vec<f32> = (0..=end).map(|i| fit(k, i)).collect();
            (0..=end).filter(|&i| c[i] > -9.0 && (i == 0 || i == end || c[i] >= c[i - 1] && c[i] > c[i + 1])).map(|i| (i, c[i] + letter)).collect()
        }).collect();
        if self.greek {
            let own = near.clone();
            for set in [&b"ihy"[..], &b"ov"[..]] {
                for (&a, &b) in set.iter().flat_map(|a| set.iter().map(move |b| (a, b))).filter(|x| x.0 != x.1) {
                    near[(a - b'a') as usize].extend(own[(b - b'a') as usize].iter().map(|&(i, c)| (i, c + p.ortho)));
                }
            }
        }
        let look = Look { m: self.m, u: &self.user };
        let lang = self.lang();
        let heur = |n: u32| p.alpha * self.m.best(look.node(n), &lang);
        let mut at: Vec<HashMap<u32, At, std::hash::BuildHasherDefault<Fx>>> = vec![HashMap::default(); end + 1];
        let put = |at: &mut Vec<HashMap<u32, At, _>>, i: usize, h: At| {
            at[i].entry(h.node).and_modify(|o| if h.score > o.score { *o = h }).or_insert(h);
        };
        // Όσο πιο λοξά πήγε το δάχτυλο από το ένα σημείο στο άλλο, τόσο πιο απίθανο να μην πέρασε από άλλο γράμμα.
        let detour = |i: usize, j: usize| {
            let chord = ((pts[i].0 - pts[j].0).powi(2) + (pts[i].1 - pts[j].1).powi(2)).sqrt();
            bend * ((j - i) as f32 * step - chord).max(0.0)
        };
        for n in look.kids(0) {
            for &(i, c) in near[look.node(n).key as usize].iter().filter(|x| x.0 == 0 || open.0) {
                let score = c - detour(0, i);
                put(&mut at, i, At { node: n, score, f: score + heur(n) });
            }
        }
        for i in 0..=end {
            let mut v: Vec<At> = at[i].values().copied().collect();
            let best = v.iter().map(|h| h.f).fold(f32::MIN, f32::max);
            v.retain(|h| h.f > best - p.width);
            if v.len() > p.beam {
                v.select_nth_unstable_by(p.beam, |a, b| b.f.total_cmp(&a.f));
                v.truncate(p.beam);
            }
            // Διπλά γράμματα μένουν στο ίδιο σημείο, γι' αυτό η λίστα μεγαλώνει όσο διαβάζεται.
            let mut x = 0;
            while x < v.len() {
                let h = v[x];
                x += 1;
                let key = look.node(h.node).key;
                for c in look.kids(h.node) {
                    let k = look.node(c).key;
                    if k == key {
                        let t = At { node: c, score: h.score, f: h.score + heur(c) };
                        v.push(t);
                        put(&mut at, i, t);
                    }
                    for &(j, fit) in near[k as usize].iter().filter(|q| q.0 > i) {
                        let score = h.score + fit - detour(i, j);
                        put(&mut at, j, At { node: c, score, f: score + heur(c) });
                    }
                }
            }
        }
        let c = self.context(before.0, before.1);
        let mut out: Vec<(f32, u32)> = vec![];
        for i in if open.1 { 0 } else { end }..=end {
            for h in at[i].values() {
                let nd = look.node(h.node);
                for w in (nd.words..nd.words + nd.nwords as u32).map(|i| look.word(i)).filter(|&w| self.allowed(w)) {
                    out.push((h.score - detour(i, end) + p.alpha * self.lm(&c, before.1, w), w));
                }
            }
        }
        out.sort_by(|a, b| b.0.total_cmp(&a.0));
        let mut seen: Vec<u32> = vec![];
        out.retain(|x| !seen.contains(&x.1) && { if seen.len() < 40 { seen.push(x.1) } true });
        out.truncate(40);
        // Δεύτερη ματιά στις καλύτερες: ολόκληρο το ίχνος δίπλα στον δρόμο που θα έκανε η κάθε λέξη.
        let few = |v: &[Spot]| -> Vec<Spot> { let n = v.len().min(SHAPE); (0..n).map(|i| v[i * (v.len() - 1) / (n - 1).max(1)]).collect() };
        let mine = few(&pts);
        for (s, w) in &mut out {
            let mut road: Vec<Spot> = word_keys(&self.name(*w).to_lowercase()).iter().map(|&k| CENTERS[k as usize]).collect();
            if open.0 { road.insert(0, pts[0]) }
            if open.1 { road.push(pts[end]) }
            let road = few(&even(&road, p.step));
            *s -= p.shape * apart(&mine, &road);
        }
        out.sort_by(|a, b| b.0.total_cmp(&a.0));
        out
    }
}

/// Με πόσα σημεία συγκρίνονται δύο δρόμοι.
const SHAPE: usize = 48;

/// Η μέση απόσταση δύο δρόμων, όταν το ένα σημείο περιμένει το άλλο όπου χρειάζεται.
fn apart(a: &[Spot], b: &[Spot]) -> f32 {
    let mut row = [f32::MAX; SHAPE + 1];
    for (i, p) in a.iter().enumerate() {
        let mut diag = if i == 0 { 0.0 } else { f32::MAX };
        row[0] = f32::MAX;
        for (j, q) in b.iter().enumerate() {
            let d = ((p.0 - q.0).powi(2) + (p.1 - q.1).powi(2)).sqrt();
            let best = diag.min(row[j]).min(row[j + 1]);
            diag = row[j + 1];
            row[j + 1] = best + d;
        }
    }
    row[b.len()] / a.len().max(b.len()) as f32
}
