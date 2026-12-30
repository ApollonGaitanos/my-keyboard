//! Εξαγωγές για τη σελίδα δοκιμής (WebAssembly, ένα νήμα).

use crate::{decoder::*, layout::*, model::Model};
use std::ptr::addr_of_mut;

static mut DEC: Option<Decoder<'static>> = None;
static mut MODEL: Option<&'static Model> = None;
static mut OUT: String = String::new();

fn dec() -> &'static mut Decoder<'static> {
    unsafe { (*addr_of_mut!(DEC)).as_mut().unwrap() }
}

#[no_mangle]
pub extern "C" fn alloc(n: usize) -> *mut u8 {
    Box::leak(vec![0u8; n].into_boxed_slice()).as_mut_ptr()
}

/// # Safety
/// Το `p` προέρχεται από `alloc(n)`.
#[no_mangle]
pub unsafe extern "C" fn load(p: *mut u8, n: usize) -> bool {
    let data = Box::from_raw(std::ptr::slice_from_raw_parts_mut(p, n));
    let Some(m) = Model::load(&data) else { return false };
    let m: &'static Model = Box::leak(Box::new(m));
    MODEL = Some(m);
    DEC = Some(Decoder::new(m, Params::default(), true));
    true
}

#[no_mangle]
pub extern "C" fn layout(greek: bool) {
    dec().set_greek(greek)
}

#[no_mangle]
pub extern "C" fn touch(x: f32, y: f32) {
    dec().touch(x, y)
}

#[no_mangle]
pub extern "C" fn backspace() {
    dec().backspace()
}

#[no_mangle]
pub extern "C" fn row_height() -> f32 {
    ROW_H
}

fn text(p: *mut u8, n: usize) -> String {
    let b = unsafe { Box::from_raw(std::ptr::slice_from_raw_parts_mut(p, n)) };
    String::from_utf8_lossy(&b).into_owned()
}

fn give(s: String) -> *const u8 {
    let out = unsafe { &mut *addr_of_mut!(OUT) };
    *out = s;
    out.as_ptr()
}

#[no_mangle]
pub extern "C" fn begin(p: *mut u8, n: usize) {
    dec().begin(&text(p, n))
}

#[no_mangle]
pub extern "C" fn learn(p: *mut u8, n: usize, weight: f32) {
    dec().learn("", &text(p, n), weight)
}

#[no_mangle]
pub extern "C" fn load_user(p: *mut u8, n: usize) {
    let m = unsafe { (*addr_of_mut!(MODEL)).unwrap() };
    dec().user = std::rc::Rc::new(crate::user::User::load(m, &text(p, n)));
    dec().reset();
}

#[no_mangle]
pub extern "C" fn save_user() -> *const u8 {
    let m = unsafe { (*addr_of_mut!(MODEL)).unwrap() };
    give(dec().user.save(m))
}

/// Πρώτη γραμμή: τι πατήθηκε. Μετά, η κατάσταση του αποκωδικοποιητή.
#[no_mangle]
pub extern "C" fn result() -> *const u8 {
    let d = dec();
    let s = d.literal(0, d.len()) + "\n" + &d.state();
    give(s)
}

#[no_mangle]
pub extern "C" fn result_len() -> usize {
    let out = unsafe { &*addr_of_mut!(OUT) };
    out.len()
}
