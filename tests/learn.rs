use kbengine::{decoder::*, layout::*, model::Model, user::*};
use std::rc::Rc;

fn model() -> Model {
    Model::load(&std::fs::read("model/kb.bin").unwrap()).unwrap()
}
fn typed(d: &mut Decoder, s: &str) -> String {
    for k in s.chars().filter_map(char_key) {
        let (x, y) = if k == SPACE { (5.0, 3.5 * ROW_H) } else { CENTERS[k as usize] };
        d.touch(x, y);
    }
    d.text()
}

#[test]
fn added_word_stays() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), false);
    d.learn("", "brzk", ADDED);
    assert_eq!(typed(&mut d, "so brzk is"), "so brzk is");
}

#[test]
fn languages_stay_apart() {
    let m = model();
    let latin = |s: &str| s.chars().any(|c| c.is_ascii_alphabetic());
    let mut d = Decoder::new(&m, Params::default(), true);
    d.learn("", "brzk", ADDED);
    for s in ["στειλε μου το λινκ για το μεετινγ ", "το και αν με", "ςτφ", "βρζκ"] {
        d.begin("");
        let t = typed(&mut d, s);
        assert!(!latin(&t), "{t}");
        assert!(d.bar().iter().all(|c| !latin(&c.full)), "{:?}", d.bar());
    }
    d.set_greek(false);
    d.begin("στείλε μου το ");
    let t = typed(&mut d, "meeting to me");
    assert_eq!(t, "meeting to me");
    assert!(d.bar().iter().all(|c| c.full.is_ascii()), "{:?}", d.bar());
}

#[test]
fn learned_word_is_corrected_too_and_survives_save() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    d.learn("", "Αδριανή", ADDED);
    d.user = Rc::new(User::load(&m, &d.user.save(&m)));
    d.begin("");
    assert_eq!(typed(&mut d, "η αδριανβ ειναι"), "η Αδριανή είναι");
    d.forget("αδριανή");
    assert!(!d.text().contains("Αδριανή") || d.text().is_empty());
}

#[test]
fn habits_shift_choices() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    assert_eq!(typed(&mut d, "ηρθε ο ακη"), "ήρθε ο ακή");
    d.begin("");
    for _ in 0..4 {
        d.learn("", "ήρθε ο άκη", TYPED);
    }
    assert_eq!(typed(&mut d, "ηρθε ο ακη"), "ήρθε ο άκη");
}

#[test]
fn context_comes_from_the_field() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    d.begin("δεν ξέρω ");
    assert_eq!(typed(&mut d, "τι"), "τι");
    typed(&mut d, "βκανεισ");
    for _ in 0..7 {
        d.backspace();
    }
    assert_eq!(d.len(), 2);
}

#[test]
fn picking_twice_teaches_the_word() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), false);
    d.learn("", "etv", PICKED);
    assert_ne!(typed(&mut d, "etv"), "etv");
    d.begin("");
    d.learn("", "etv", PICKED);
    assert_eq!(typed(&mut d, "etv"), "etv");
}

#[test]
fn bar_shows_what_was_typed() {
    let m = model();
    for (greek, w) in [(true, "ςτφ"), (false, "etv")] {
        let mut d = Decoder::new(&m, Params::default(), greek);
        for s in [w, " "] {
            let t = typed(&mut d, s);
            let b = d.bar();
            assert!(t == w || b.iter().any(|c| c.kind == 'r' && c.full == w), "{t} {b:?}");
        }
    }
}

#[test]
fn freezing_keeps_the_text() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    let all = typed(&mut d, "δεν ξερω ακομαβθα σου πω το βραδυ οταν γυρισω σπιτι ");
    let ws = d.best(1).remove(0);
    let head: Vec<_> = ws[..6].iter().map(|w| w.text.clone()).collect();
    d.freeze(6);
    assert_eq!(format!("{} {}", head.join(" "), d.text()), all);
}

#[test]
fn predicts_next_word() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    d.begin("καλό ");
    let b = d.bar();
    println!("{b:?}");
    assert!(b.len() == 3 && b.iter().all(|c| c.kind == 'n'));
}

#[test]
fn chosen_accents_are_respected() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    let mut go = |s: &str| {
        d.begin("");
        for c in s.chars() {
            let (x, y) = if c == ' ' { (5.0, 3.5 * ROW_H) } else { CENTERS[char_key(c).unwrap() as usize] };
            d.touch(x, y);
            if "άέήίόύώ".contains(c) {
                d.accent(c);
            }
        }
        d.text()
    };
    for w in ["αλλά", "άλλα", "πού", "πώς", "θέα", "θεά"] {
        assert_eq!(go(w), w);
    }
    assert_eq!(go("τα άλλα παιδια"), "τα άλλα παιδιά");
}

#[test]
fn bar_offers_other_accent() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    let t = typed(&mut d, "αλλα");
    let other = if t == "αλλά" { "άλλα" } else { "αλλά" };
    assert!(d.bar().iter().any(|c| c.label == other), "{:?}", d.bar());
}

#[test]
fn single_letters_never_vanish() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    for c in "αβγδεζηθικλμνξοπρστυφχψω".chars() {
        for before in ["", "π.", "ναι ", "θα "] {
            for after in ["", " ", " κ"] {
                d.begin(before);
                typed(&mut d, &format!("{c}{after}"));
                let first = d.state().lines().next().unwrap_or("").to_string();
                assert!(first.starts_with("w\t") && first.split('\t').nth(2) == Some("0"), "{before}|{c}{after} -> {first}");
            }
        }
    }
}
