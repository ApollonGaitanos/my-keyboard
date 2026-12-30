//! Κοινή γεωμετρία για ελληνικά και αγγλικά: το ίδιο άγγιγμα είναι «ν» ή «n».
//! Μονάδα μήκους = πλάτος ενός πλήκτρου.

pub const ROW_H: f32 = 1.45;
pub const SPACE: u8 = 26;
pub const SPACE_X: (f32, f32) = (3.0, 7.0);

/// Κέντρα των πλήκτρων a..z (θέσεις QWERTY).
pub const CENTERS: [(f32, f32); 26] = {
    let rows: [&[u8]; 3] = [b"qwertyuiop", b"asdfghjkl", b"zxcvbnm"];
    let x0 = [0.5f32, 1.0, 2.0];
    let mut c = [(0.0f32, 0.0f32); 26];
    let mut r = 0;
    while r < 3 {
        let mut i = 0;
        while i < rows[r].len() {
            c[(rows[r][i] - b'a') as usize] = (x0[r] + i as f32, (r as f32 + 0.5) * ROW_H);
            i += 1;
        }
        r += 1;
    }
    c
};

const GREEK: [char; 26] = [
    'α', 'β', 'ψ', 'δ', 'ε', 'φ', 'γ', 'η', 'ι', 'ξ', 'κ', 'λ', 'μ', 'ν', 'ο', 'π', ';', 'ρ', 'σ',
    'τ', 'θ', 'ω', 'ς', 'χ', 'υ', 'ζ',
];

pub fn key_char(k: u8, greek: bool) -> char {
    if k == SPACE {
        ' '
    } else if greek {
        GREEK[k as usize]
    } else {
        (b'a' + k) as char
    }
}

/// Χαρακτήρας -> πλήκτρο, χωρίς τόνους. Το ς έχει δικό του πλήκτρο.
pub fn char_key(c: char) -> Option<u8> {
    let c = match c {
        'ά' => 'α',
        'έ' => 'ε',
        'ή' => 'η',
        'ί' | 'ϊ' | 'ΐ' => 'ι',
        'ό' => 'ο',
        'ύ' | 'ϋ' | 'ΰ' => 'υ',
        'ώ' => 'ω',
        c => c,
    };
    if c == ' ' {
        return Some(SPACE);
    }
    if c.is_ascii_lowercase() {
        return Some(c as u8 - b'a');
    }
    if c == ';' {
        return None;
    }
    GREEK.iter().position(|&g| g == c).map(|i| i as u8)
}

/// Οι χαρακτήρες που πατά κάποιος για μια λέξη (οι απόστροφοι παραλείπονται).
pub fn word_keys(w: &str) -> Vec<u8> {
    w.chars().filter_map(char_key).collect()
}

/// Τραβηγμένη λέξη («ναιιιι»): το ίδιο γράμμα τουλάχιστον τρεις φορές στη σειρά.
pub fn stretched(keys: &[u8]) -> bool {
    keys.windows(3).any(|k| k[0] != SPACE && k[0] == k[1] && k[1] == k[2])
}

/// Το πλήκτρο που βρίσκεται κάτω από το άγγιγμα, χωρίς καμία εξυπνάδα.
pub fn nearest(x: f32, y: f32) -> u8 {
    if y >= 3.0 * ROW_H {
        return SPACE;
    }
    nearest_letter(x, y)
}

pub fn nearest_letter(x: f32, y: f32) -> u8 {
    let row = ((y / ROW_H).floor().clamp(0.0, 2.0) + 0.5) * ROW_H;
    let mut b = (f32::MAX, 0);
    for (i, c) in CENTERS.iter().enumerate() {
        if (c.1 - row).abs() < 0.01 {
            let d = (c.0 - x).abs();
            if d < b.0 {
                b = (d, i as u8);
            }
        }
    }
    b.1
}
