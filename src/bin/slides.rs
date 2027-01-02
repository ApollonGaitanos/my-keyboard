//! Μετρά το γράψιμο με σύρσιμο σε πραγματικά ίχνη: slides <μοντέλο> <αρχείο> [όνομα=τιμή ...]
//! Κάθε γραμμή του αρχείου: λέξη, προηγούμενες λέξεις, σημεία «x,y,ms».

use kbengine::{decoder::*, layout::ROW_H, model::Model};
use std::sync::atomic::{AtomicUsize, Ordering::Relaxed};

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let m = Model::load(&std::fs::read(&a[1]).unwrap()).expect("άκυρο μοντέλο");
    let mut p = Params::default();
    let (mut step, mut show, mut open, mut deep) = (1, 0, (false, false), 0.3);
    for kv in &a[3..] {
        let (k, v) = kv.split_once('=').unwrap();
        let v: f32 = v.parse().unwrap();
        let s = &mut p.slide;
        match k {
            "step" => s.step = v, "sx" => s.sx = v, "sy" => s.sy = v, "ex" => s.ex = v, "ey" => s.ey = v, "tail" => s.tail = v,
            "bend" => s.bend = v, "letter" => s.letter = v, "shape" => s.shape = v, "low" => s.low = v, "alpha" => s.alpha = v, "ortho" => s.ortho = v, "gap" => s.gap = v, "rb" => s.run.0 = v, "rl" => s.run.1 = v, "open" => open = (v > 0.0, v > 0.0), "deep" => deep = v, "beam" => s.beam = v as usize, "width" => s.width = v,
            "every" => step = v as usize, "show" => show = v as usize,
            _ => panic!("άγνωστη παράμετρος {k}"),
        }
    }
    let text = std::fs::read_to_string(&a[2]).unwrap();
    if text.lines().next().unwrap().split('\t').count() == 2 { return phrases(&m, &p, &text, deep, show) }
    let rows: Vec<(&str, &str, Vec<Spot>)> = text.lines().step_by(step).map(|l| {
        let f: Vec<&str> = l.split('\t').collect();
        (f[0], f[1], f[2].split(' ').map(|q| { let v: Vec<f32> = q.split(',').map(|x| x.parse().unwrap()).collect(); (v[0], v[1]) }).collect())
    }).collect();
    let greek = rows[0].0.chars().any(|c| !c.is_ascii());
    let (next, app, one, three, known) = (AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0), AtomicUsize::new(0));
    let us = std::sync::Mutex::new(vec![]);
    let miss = std::sync::Mutex::new(vec![]);
    std::thread::scope(|sc| for _ in 0..std::thread::available_parallelism().map_or(4, |n| n.get()) {
        sc.spawn(|| {
            let mut d = Decoder::new(&m, p.clone(), greek);
            let mut t = vec![];
            while let Some((w, before, path)) = rows.get(next.fetch_add(1, Relaxed)) {
                d.begin(&format!("{before} "));
                let t0 = std::time::Instant::now();
                let out: Vec<String> = d.slide(path, open, 3).into_iter().map(|x| x.1.to_lowercase()).collect();
                t.push(t0.elapsed().as_micros() as u32);
                let mut got = format!("{before} ");
                if !open.0 { whole(&mut d, path, deep, &mut got) }
                app.fetch_add((got.to_lowercase().trim() == format!("{before} {w}").to_lowercase().trim()) as usize, Relaxed);
                known.fetch_add(m.find(w).is_some() as usize, Relaxed);
                one.fetch_add((out.first().map(|s| s.as_str()) == Some(w)) as usize, Relaxed);
                three.fetch_add(out.iter().any(|o| o == w) as usize, Relaxed);
                if out.first().map(|s| s.as_str()) != Some(w) { miss.lock().unwrap().push(format!("{w} → {}", out.join(", "))) }
            }
            us.lock().unwrap().append(&mut t);
        });
    });
    let pc = |x: &AtomicUsize| 100.0 * x.load(Relaxed) as f32 / rows.len() as f32;
    let mut us = us.into_inner().unwrap();
    us.sort();
    println!("πρώτη {:.2}%  στις τρεις {:.2}%  στο λεξικό {:.2}%  όπως στην εφαρμογή {:.2}%  ({} λέξεις)  χρόνος: διάμεσος {} μs, p99 {} μs", pc(&one), pc(&three), pc(&known), pc(&app), rows.len(), us[us.len() / 2], us[us.len() * 99 / 100]);
    for l in miss.into_inner().unwrap().iter().take(show) { println!("{l}") }
}

/// Ολόκληρες φράσεις χωρίς να σηκωθεί το δάχτυλο: «φράση, σημεία». Κόβονται όπως στο `KeyboardView.kt`, μόλις το δάχτυλο μπει `deep` μέσα στο κενό.
fn phrases(m: &Model, p: &Params, text: &str, deep: f32, show: usize) {
    let rows: Vec<(Vec<&str>, Vec<Spot>)> = text.lines().map(|l| {
        let (s, path) = l.split_once('\t').unwrap();
        (s.split(' ').collect(), path.split(' ').map(|q| { let v: Vec<f32> = q.split(',').map(|x| x.parse().unwrap()).collect(); (v[0], v[1]) }).collect())
    }).collect();
    let greek = rows[0].0[0].chars().any(|c| !c.is_ascii());
    let next = AtomicUsize::new(0);
    let sum = std::sync::Mutex::new((0, 0, 0, vec![]));
    std::thread::scope(|sc| for _ in 0..std::thread::available_parallelism().map_or(4, |n| n.get()) {
        sc.spawn(|| {
            let mut d = Decoder::new(m, p.clone(), greek);
            while let Some((want, path)) = rows.get(next.fetch_add(1, Relaxed)) {
                let mut got = String::new();
                whole(&mut d, path, deep, &mut got);
                let got: Vec<&str> = got.split_whitespace().collect();
                // Κοινές λέξεις στη σειρά.
                let mut t = vec![vec![0; got.len() + 1]; want.len() + 1];
                for i in 0..want.len() { for j in 0..got.len() {
                    t[i + 1][j + 1] = if got[j].to_lowercase() == want[i] { t[i][j] + 1 } else { t[i][j + 1].max(t[i + 1][j]) };
                } }
                let mut s = sum.lock().unwrap();
                s.0 += want.len();
                s.1 += t[want.len()][got.len()];
                s.2 += (got.len() != want.len()) as usize;
                if got.join(" ").to_lowercase() != want.join(" ") { s.3.push(format!("{}\n  → {}", want.join(" "), got.join(" "))) }
            }
        });
    });
    let (n, ok, other, miss) = sum.into_inner().unwrap();
    println!("σωστές λέξεις {:.2}%  φράσεις με άλλο πλήθος λέξεων {:.2}%  ({n} λέξεις, {} φράσεις)", 100.0 * ok as f32 / n as f32, 100.0 * other as f32 / rows.len() as f32, rows.len());
    for l in miss.iter().take(show) { println!("{l}") }
}

fn whole(d: &mut Decoder, path: &[Spot], deep: f32, got: &mut String) {
    let (mut from, mut stop) = (0, false);
    for (i, s) in path.iter().enumerate() {
        let y = s.1 / ROW_H - 3.0;
        if stop && y < -0.1 { (from, stop) = (i, false) }
        if !stop && (y > deep || i == path.len() - 1) {
            write(d, &path[from..=i], (from > 0, y > deep), got);
            stop = true;
        }
    }
}

fn write(d: &mut Decoder, path: &[Spot], open: (bool, bool), got: &mut String) {
    if !path.iter().any(|s| s.1 < 2.7 * ROW_H) { return }
    d.begin(got);
    if let Some(i) = d.cut(path, open) {
        write(d, &path[..=i], (open.0, true), got);
        return write(d, &path[i..], (true, open.1), got);
    }
    if let Some((_, w)) = d.slide(path, open, 1).pop() { *got += &(w + " ") }
}
