//! Δοκιμή από γραμμή εντολών: κάθε χαρακτήρας γίνεται άγγιγμα στο κέντρο του πλήκτρου του.
//! Χρήση: echo "καλημεραβτιβκανεισ" | try model/kb.bin [en]

use kbengine::{decoder::*, layout::*, model::Model};
use std::io::BufRead;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let m = Model::load(&std::fs::read(&a[1]).unwrap()).expect("άκυρο μοντέλο");
    for l in std::io::stdin().lock().lines().map_while(Result::ok) {
        let mut d = Decoder::new(&m, Params::default(), a.get(2).is_none_or(|x| x != "en"));
        for k in l.to_lowercase().chars().filter_map(char_key) {
            let (x, y) = if k == SPACE { (5.0, 3.5 * ROW_H) } else { CENTERS[k as usize] };
            d.touch(x, y);
        }
        println!("{l}\n   → {}", d.text());
    }
}
