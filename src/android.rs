//! Γέφυρα προς το Kotlin (com.kb.app.Engine). Όλες οι κλήσεις εκτός από το load γίνονται στο κύριο νήμα.
//! Το load ετοιμάζει και όσα έχει μάθει, ώστε το loadUser να μην κρατά το πληκτρολόγιο.

use crate::{decoder::*, model::Model, user::User};
use jni::objects::{JClass, JFloatArray, JString};
use jni::sys::{jboolean, jfloat, jint, jstring};
use jni::JNIEnv;
use std::ptr::addr_of_mut;
use std::rc::Rc;
use std::sync::{Mutex, OnceLock};

static MODEL: OnceLock<Model> = OnceLock::new();
static USER: Mutex<Option<User>> = Mutex::new(None);
static mut DEC: Option<Decoder<'static>> = None;

/// Δημιουργείται στην πρώτη κλήση από το κύριο νήμα, αφού έχει φορτωθεί το μοντέλο.
fn dec() -> &'static mut Decoder<'static> {
    let d = unsafe { &mut *addr_of_mut!(DEC) };
    d.get_or_insert_with(|| Decoder::new(MODEL.get().expect("το μοντέλο δεν φορτώθηκε"), Params::default(), true))
}

fn text(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(Into::into).unwrap_or_default()
}

fn give(env: &JNIEnv, s: String) -> jstring {
    env.new_string(s).map_or(std::ptr::null_mut(), |s| s.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_load(mut env: JNIEnv, _: JClass, path: JString, user: JString) -> jboolean {
    let (path, user) = (text(&mut env, &path), text(&mut env, &user));
    if MODEL.get().is_none() {
        let Some(m) = std::fs::read(path).ok().and_then(|d| Model::load(&d)) else { return 0 };
        let _ = MODEL.set(m);
    }
    let u = User::load(MODEL.get().unwrap(), &user);
    *USER.lock().unwrap() = Some(u);
    1
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_loadUser(_: JNIEnv, _: JClass) {
    let d = dec();
    d.user = Rc::new(USER.lock().unwrap().take().unwrap_or_default());
    d.reset();
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_saveUser(env: JNIEnv, _: JClass) -> jstring {
    give(&env, dec().user.save(MODEL.get().unwrap()))
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_greek(_: JNIEnv, _: JClass, on: jboolean) {
    dec().set_greek(on != 0)
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_begin(mut env: JNIEnv, _: JClass, before: JString) {
    let s = text(&mut env, &before);
    dec().begin(&s)
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_keep(mut env: JNIEnv, _: JClass, seen: JString, raw: JString, refused: JString) {
    let (s, w, r) = (text(&mut env, &seen), text(&mut env, &raw), text(&mut env, &refused));
    dec().keep(&s, &w, &r)
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_touch(_: JNIEnv, _: JClass, x: jfloat, y: jfloat, capital: jboolean) {
    if capital != 0 { dec().capital(x, y) } else { dec().touch(x, y) }
}

fn spots(env: &JNIEnv, path: &JFloatArray) -> Vec<Spot> {
    let mut v = vec![0.0; env.get_array_length(path).unwrap_or(0).max(0) as usize];
    let _ = env.get_float_array_region(path, 0, &mut v);
    v.chunks_exact(2).map(|p| (p[0], p[1])).collect()
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_cut(env: JNIEnv, _: JClass, path: JFloatArray, from: jboolean, to: jboolean) -> jint {
    dec().cut(&spots(&env, &path), (from != 0, to != 0)).map_or(-1, |i| i as jint)
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_slide(env: JNIEnv, _: JClass, path: JFloatArray, from: jboolean, to: jboolean) -> jstring {
    let words: Vec<String> = dec().slide(&spots(&env, &path), (from != 0, to != 0), 3).into_iter().map(|x| x.1).collect();
    give(&env, words.join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_backspace(_: JNIEnv, _: JClass) {
    dec().backspace()
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_freeze(_: JNIEnv, _: JClass, n: jint) {
    dec().freeze(n.max(0) as usize)
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_doubtful(_: JNIEnv, _: JClass) -> jboolean {
    dec().doubtful() as jboolean
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_state(env: JNIEnv, _: JClass) -> jstring {
    give(&env, dec().state())
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_learn(mut env: JNIEnv, _: JClass, before: JString, s: JString, weight: jfloat) {
    let (b, s) = (text(&mut env, &before), text(&mut env, &s));
    dec().learn(&b, &s, weight)
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_forget(mut env: JNIEnv, _: JClass, w: JString) {
    let w = text(&mut env, &w);
    dec().forget(&w)
}

#[no_mangle]
pub extern "system" fn Java_com_kb_app_Engine_accent(mut env: JNIEnv, _: JClass, c: JString) {
    if let Some(c) = text(&mut env, &c).chars().next() {
        dec().accent(c)
    }
}
