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
    d.learn("", "Μπρεζάνα", ADDED);
    d.user = Rc::new(User::load(&m, &d.user.save(&m)));
    d.begin("");
    assert_eq!(typed(&mut d, "η μπρεζαμα ειναι"), "η Μπρεζάνα είναι");
    d.forget("μπρεζάνα");
    assert!(!d.text().contains("Μπρεζάνα") || d.text().is_empty());
}

#[test]
fn habits_shift_choices() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    assert_eq!(typed(&mut d, "ηρθε ο ζμπακη "), "ήρθε ο ζμπάκη");
    d.begin("");
    for _ in 0..4 {
        d.learn("", "ήρθε ο ζμπακή", TYPED);
    }
    assert_eq!(typed(&mut d, "ηρθε ο ζμπακη"), "ήρθε ο ζμπακή");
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

/// Τα αρχεία πριν την 0.10 δεν έγραφαν πότε γράφτηκε κάτι. Διαβάζονται ολόκληρα.
#[test]
fn old_file_is_read() {
    let m = model();
    let u = User::load(&m, "w Μπρεζάνα 6\nw brzk 1\nn <s> Μπρεζάνα 4\nn Μπρεζάνα είναι 2.5\n");
    let mut s: Vec<String> = u.save(&m).lines().map(Into::into).collect();
    s.sort();
    assert_eq!(s, ["n <s> Μπρεζάνα 4 0", "n Μπρεζάνα είναι 2.5 0", "t 0", "w brzk 1 0", "w Μπρεζάνα 6 0"]);
}

/// Όταν γεμίσει, ξεχνά πρώτα όσα γράφτηκαν λίγο και παλιά, και ποτέ λέξη του λεξικού.
#[test]
fn forgets_old_and_rare_first() {
    let m = model();
    let common: Vec<&String> = m.words.iter().filter(|w| w.chars().count() > 3 && m.find(&w.to_lowercase()).is_some()).take(400).collect();
    let mut s = String::from("t 900000\nw ζορμπαξ 6 0\n");
    for i in 0..5000 {
        s += &format!("w λεξηξ{} 1 {}\n", i, if i < 100 { 890 } else { 1 });
    }
    let mut pairs = vec![];
    'all: for a in &common {
        for b in &common {
            pairs.push(format!("{a} {b}"));
            if pairs.len() == 80_000 {
                break 'all;
            }
        }
    }
    for (i, p) in pairs.iter().enumerate() {
        // 100 συνήθειες που κρατούν από παλιά, 100 πρόσφατες, και οι υπόλοιπες μία φορά και παλιά.
        s += &format!("n {p} {} {}\n", if i < 100 { 20 } else { 1 }, if (100..200).contains(&i) { 899 } else { 500 });
    }
    let out = User::load(&m, &s).save(&m);
    let has = |l: &str| out.contains(&format!("\n{l} "));
    assert_eq!(out.lines().filter(|l| l.starts_with("n ")).count(), MAX_PAIRS);
    assert_eq!(out.lines().filter(|l| l.starts_with("w ")).count(), MAX_UNKNOWN + 1);
    assert!(has("w ζορμπαξ 6"));
    assert!((0..100).all(|i| has(&format!("w λεξηξ{i} 1"))));
    assert!(pairs[..200].iter().all(|p| has(&format!("n {p}"))));
    // Ό,τι έμεινε ξαναδιαβάζεται ίδιο.
    let mut a: Vec<&str> = out.lines().collect();
    let again = User::load(&m, &out).save(&m);
    let mut b: Vec<&str> = again.lines().collect();
    a.sort();
    b.sort();
    assert_eq!(a, b);
}

/// Ένα γράμμα πατημένο πολλές φορές επίτηδες μένει όπως γράφτηκε, με τον τόνο της κανονικής λέξης.
#[test]
fn stretched_words_stay() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    for (keys, want) in [
        ("γραμμααα", "γράμμααα"),
        ("γραμμααααααα", "γράμμααααααα"),
        ("ναιιιι", "ναιιιι"),
        ("πολυυυυ", "πολύυυυ"),
        ("μπραβοοοο", "μπράβοοοο"),
        ("αααα", "αααα"),
        ("καλημεραααα τι κανεισ", "καλημέραααα τι κάνεις"),
        ("καιβγραμμαααα", "και γράμμαααα"),
    ] {
        d.begin("");
        assert_eq!(typed(&mut d, keys), want);
    }
    // Όποια μορφή διαλέγει για το «ελα» από όσες έμαθε, την ίδια διαλέγει και για το «ελαααα».
    for (learned, want) in [("w Ελα 5\nn <s> έλα 40\n", "έλα"), ("w Ελα 40\nn <s> Ελα 40\n", "Ελα")] {
        d.user = Rc::new(User::load(&m, learned));
        d.begin("");
        assert_eq!(typed(&mut d, "ελα"), want);
        d.begin("");
        assert_eq!(typed(&mut d, "ελαααα"), format!("{want}ααα"));
    }
    d.user = Default::default();
    d.set_greek(false);
    for w in ["nooooo", "sooo good", "yesssss"] {
        d.begin("");
        assert_eq!(typed(&mut d, w), w);
    }
}

/// Τρία ίδια γράμματα κατά λάθος διορθώνονται όπως πάντα.
#[test]
fn slips_are_still_corrected() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    for (keys, want) in [("γραμμαα", "γράμματα"), ("αλλλα", "αλλά"), ("ποοοσ", "ποιος"), ("τι σσσ ειπε", "τι σας είπε")] {
        d.begin("");
        assert_eq!(typed(&mut d, keys), want);
    }
    d.set_greek(false);
    d.begin("");
    assert_eq!(typed(&mut d, "i willl call you"), "I will call you");
}

/// Όσο συχνά κι αν γραφτούν, δεν γεμίζουν το λεξικό. Μπαίνουν μόνο αν τις βάλει ο χρήστης.
#[test]
fn stretched_words_are_not_learned() {
    let m = model();
    let mut u = User::default();
    for _ in 0..5 {
        assert!(!u.learn(&m, 0, "έλαααα τώρα", TYPED));
        assert!(!u.learn(&m, 0, "έλαααα", PICKED));
    }
    assert!(!u.save(&m).contains("έλαααα"));
    assert!(u.learn(&m, 0, "Έλαααα", ADDED));
    let mut d = Decoder::new(&m, Params::default(), true);
    d.user = Rc::new(u);
    assert_eq!(typed(&mut d, "ελαααα"), "Έλαααα");
}

/// Μετά το ⌫ μένουν τα γράμματα του χρήστη. Η διόρθωση υπάρχει μόνο στην μπάρα.
#[test]
fn hand_fixed_words_keep_their_letters() {
    let m = model();
    let on = |d: &mut Decoder, before: &str, seen: &str, raw: &str, refused: &str, rest: &str| {
        d.begin(before);
        d.keep(seen, raw, refused);
        let s: String = seen.to_lowercase().chars().collect();
        typed(d, &(s + rest))
    };
    let mut d = Decoder::new(&m, Params::default(), false);
    for (seen, rest, want) in [("t", "eh", "teh"), ("et", "v", "etv"), ("w", "ell", "well"), ("d", "ont", "dont"), ("th", "e qick", "the quick"), ("te", "h is", "teh is")] {
        assert_eq!(on(&mut d, "", seen, seen, "", rest).to_lowercase(), want);
    }
    assert_eq!(on(&mut d, "", "t", "t", "", "eh"), "teh");
    assert!(d.bar().iter().any(|c| c.label == "the"), "{:?}", d.bar());
    d.set_greek(true);
    for (seen, raw, rest, want) in [
        ("καλημ", "καλημ", "ερα τι κανεισ", "καλημέρα τι κάνεις"),
        // Η οθόνη έδειχνε άλλα γράμματα από τα πλήκτρα.
        ("καλημέρ", "καλημ", "ερα", "καλημέρα"),
        ("τ", "γ", "ια", "για"),
        // Σβήστηκαν όλα τα πλήκτρα: μετρά μόνο ό,τι φαίνεται.
        ("ό", "", "σο", "όσο"),
        // Χωρίς νέο γράμμα μένει ακριβώς ό,τι φαίνεται.
        ("άλλα", "αλλα", "", "άλλα"),
        ("αλλά", "αλλα", " ", "αλλά"),
        ("Σάββα", "σαββα", "το", "Σάββατο"),
        ("ςφδ", "ςφδ", "γκ", "σφδγκ"),
        ("τι", "τι", "ςβ", "τισβ"),
    ] {
        assert_eq!(on(&mut d, "", seen, raw, "", rest), want);
    }
    let one = on(&mut d, "", "αλλ", "αλλ", "", "α");
    let two = on(&mut d, "", "αλλ", "αλλ", &one, "α");
    assert_eq!(on(&mut d, "", "αλλ", "αλλ", &two, "α"), one);
    assert_ne!(one, two);
    // Όσες λέξεις κλείνουν μπροστά, η επόμενη διορθώνεται κανονικά.
    on(&mut d, "", "καλημ", "καλημ", "", "ερα τι κανεισ");
    d.freeze(1);
    assert_eq!(d.text(), "τι κάνεις");
}

/// Ο τόνος που διάλεξε με κράτημα δεν χάνεται όταν σβήσει το γράμμα που ξέφυγε μετά.

#[test]
fn hand_fixed_words_get_their_accent() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    // (όσα έμειναν μετά το ⌫, τι είχε κοπεί, τι γίνονται με το κενό)
    for (left, refused, end) in [
        ("παπαδοπουλου", "", "Παπαδοπούλου"),
        ("σημερα", "", "σήμερα"),
        ("άλλα", "", "άλλα"),
        ("αλλ", "αλλά", "αλλ"),
        ("σκρολαρω", "", "σκρολάρω"),
    ] {
        d.begin("");
        d.keep(left, left, refused);
        assert_eq!(typed(&mut d, &format!("{left} ")), end);
    }
}

#[test]
fn chosen_accent_survives_backspace() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    for (head, c, tail, seen, raw, rest, want) in [("πο", 'ό', "τς", "πότ", "ποτ", "ποτε", "πότε"), ("ποτε", 'έ', "ς", "ποτέ", "ποτε", "ποτε", "ποτέ"), ("ποτε", 'έ', "ς", "ποτ", "ποτ", "ποτ", "ποτ")] {
        d.begin("");
        typed(&mut d, head);
        d.accent(c);
        typed(&mut d, tail);
        d.begin("");
        d.keep(seen, raw, "");
        assert_eq!(typed(&mut d, rest), want);
    }
}

/// Πληκτρολογεί μια λέξη με κεφαλαίο που έβαλε ο ίδιος ο χρήστης.
fn named(d: &mut Decoder, s: &str) -> String {
    for (i, k) in s.chars().filter_map(char_key).enumerate() {
        let (x, y) = CENTERS[k as usize];
        if i == 0 { d.capital(x, y) } else { d.touch(x, y) }
    }
    d.text()
}

#[test]
fn capital_means_a_name() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    d.begin("ήρθε ο ");
    assert_ne!(typed(&mut d, "κοντορηγας "), "κοντορήγας");
    d.begin("ήρθε ο ");
    named(&mut d, "κοντορηγας");
    d.touch(5.0, 3.5 * ROW_H);
    assert_eq!(d.text(), "κοντορήγας");
    // Ένα λάθος σε γνωστό όνομα διορθώνεται όπως πριν.
    d.begin("ήρθε η ");
    assert_eq!(named(&mut d, "μσρια"), "Μαρία");
    // Η διόρθωση μετά από ⌫ δεν ξεχνά ότι ήταν όνομα.
    d.begin("ήρθε ο ");
    named(&mut d, "κοντορηγαςα");
    d.backspace();
    d.touch(5.0, 3.5 * ROW_H);
    assert_eq!(d.text(), "κοντορήγας");
}

#[test]
fn chosen_case_is_kept_and_saved() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), false);
    assert_eq!(typed(&mut d, "my netflix "), "my Netflix");
    d.learn("", "netflix", ADDED);
    d.learn("", "Apple", ADDED);
    d.user = Rc::new(User::load(&m, &d.user.save(&m)));
    d.begin("");
    assert_eq!(typed(&mut d, "my netflix "), "my netflix");
    d.begin("");
    assert_eq!(typed(&mut d, "my apple "), "my Apple");
    d.forget("netflix");
    d.begin("");
    assert_eq!(typed(&mut d, "my netflix "), "my Netflix");
    // Κεφαλαίο που γράφτηκε ή διαλέχτηκε απλώς δεν αλλάζει κοινή λέξη.
    d.forget("apple");
    for _ in 0..5 {
        d.learn("", "Apple", PICKED);
    }
    d.begin("");
    assert_eq!(typed(&mut d, "my apple "), "my apple");
}

/// Η μεσαία πρόταση είναι πάντα αυτή που θα γράψει το κενό, όπου κι αν πατηθεί.
#[test]
fn middle_is_what_space_writes() {
    let m = model();
    for (greek, text) in [(true, "α ε εεε ω τι χμμ κανεισ ευχα χθεσινοβρα καλα ειμαι στο σπιτι λονο μπρεζανα και ερχομαι σε λιγο αντε α ναι"), (false, "i a o the teh hm yo what are you doing tomorow zorpix and x then eh ok")] {
        for y in [3.05, 3.5, 3.9] {
            let mut d = Decoder::new(&m, Params::default(), greek);
            d.set_greek(greek);
            for w in text.split(' ') {
                let mut mid = String::new();
                for k in w.chars() {
                    let (x, y) = CENTERS[char_key(k).unwrap() as usize];
                    d.touch(x, y);
                    mid = d.bar().into_iter().find(|c| c.kind == 'b').unwrap().full;
                }
                d.touch(4.5, y * ROW_H);
                assert_eq!(d.text(), mid, "{w}");
            }
        }
    }
}

/// «Α», «Ε», «Εεε»: τα επιφωνήματα μένουν όπως γράφτηκαν.
#[test]
fn interjections_stay() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    for before in ["", "ναι ", "και μου λέει ", "τι έγινε; "] {
        for w in ["α", "ε", "ω", "εε", "εεε", "αχ", "ωχ", "ουφ", "μπα", "χμ", "χμμ", "μμ"] {
            d.begin(before);
            assert_eq!(typed(&mut d, &format!("{w} ")), w, "{before}");
        }
    }
}

/// Μισή λέξη και κενό: μένει όπως γράφτηκε, και η φράση συνεχίζει να διορθώνεται.
#[test]
fn half_words_do_not_stop_correction() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    assert_eq!(typed(&mut d, "χθεσινοβρα "), "χθεσινοβρα");
    assert!(typed(&mut d, "θα ερθω αυριο ").ends_with("θα έρθω αύριο"));
}

/// Η μπάρα δείχνει μόνο λέξεις που υπάρχουν, ή ακριβώς όσα πατήθηκαν.
/// Το δάχτυλο περνά ακριβώς από τα κέντρα των γραμμάτων. Τα πραγματικά ίχνη τα μετρά το `slides`.
#[test]
fn sliding_finds_common_words() {
    let m = model();
    for (greek, before, words) in [
        (true, "", "και να το τι πω ναι δεν θα είναι καλημέρα ευχαριστώ σήμερα αύριο δουλειά κάνεις σπίτι"),
        (true, "καλημέρα ", "τι πώς όλα μαμά αλλά άλλα ξέρω"),
        (false, "", "the you hello what good thanks tomorrow are"),
        (false, "see ", "you her them tomorrow"),
    ] {
        let mut d = Decoder::new(&m, Params::default(), greek);
        for w in words.split(' ') {
            d.begin(before);
            let path: Vec<Spot> = word_keys(w).iter().map(|&k| CENTERS[k as usize]).collect();
            let found = d.slide(&path, (false, false), 3);
            assert!(!found.is_empty() && found.len() <= 3, "{w}");
            let plain = |s: &str| word_keys(&s.to_lowercase());
            assert!(found.iter().any(|f| plain(&f.1) == plain(w)), "{before}{w}: {found:?}");
            assert!(found.iter().all(|f| f.1.chars().all(|c| c.is_ascii() != greek)), "{found:?}");
        }
        // Άκυρα ίχνη δεν δίνουν λέξη και δεν κολλάνε.
        d.begin(before);
        for path in [vec![], vec![(1.0, 1.0)], vec![(1.0, 1.0); 50], vec![(f32::NAN, 1.0); 3]] { d.slide(&path, (false, false), 3); }
    }
}

#[test]
fn bar_never_invents_words() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    for w in ["ευχαριστω", "μονο", "λονδινο", "παπαδοπουλου", "καταλαβαινω", "χθεσινοβραδινος"] {
        d.begin("");
        for (i, k) in w.chars().enumerate() {
            let (x, y) = CENTERS[char_key(k).unwrap() as usize];
            d.touch(x, y);
            let raw: String = w.chars().take(i + 1).collect();
            for c in d.bar() {
                let real = c.label.split(' ').all(|w| m.find(&w.to_lowercase()).is_some());
                let as_typed = c.label.replace('ς', "σ") == raw.replace('ς', "σ");
                assert!(real || as_typed || i + 1 == w.chars().count(), "{raw}: {c:?}");
            }
        }
    }
}

#[test]
fn bar_completes_words() {
    let m = model();
    let mut d = Decoder::new(&m, Params::default(), true);
    for (before, s, want) in [("", "ευχ", "ευχαριστώ"), ("", "καλημ", "καλημέρα"), ("τι θα κάνεις ", "σημ", "σήμερα"), ("", "εθχα", "ευχαριστώ")] {
        d.begin(before);
        typed(&mut d, s);
        let bar = d.bar();
        let first = bar.iter().find(|c| c.kind == 'a').map(|c| c.label.to_lowercase());
        assert_eq!(first.as_deref(), Some(want), "{bar:?}");
    }
    d.set_greek(false);
    d.begin("");
    typed(&mut d, "tomor");
    assert!(d.bar().iter().any(|c| c.label == "tomorrow"), "{:?}", d.bar());
}

/// Σκουπίδια των υποτίτλων που έβγαιναν στην μπάρα, και λέξεις που πρέπει να υπάρχουν.
#[test]
fn dictionary_is_clean() {
    let m = model();
    for w in ["λόνο", "εύχ", "λλωστε", "φαίνετε", "ακουσέ", "τί", "μού", "γιά", "ανάπτυ", "χωρις", "did'nt"] {
        assert!(m.find(w).is_none(), "{w}");
    }
    for w in ["μόνο", "ευχαριστώ", "άλλωστε", "τι", "πως", "πώς", "που", "πού", "βοήθησέ", "ομαδάρα", "ίντερνετ", "λάικ", "έφη", "άκη", "didn't", "iphone"] {
        assert!(m.find(w).is_some(), "{w}");
    }
}
