//! Функции для Android и Windows: Kotlin находит их по именам. При ошибке бросают `IllegalStateException`.

use jni::objects::{JClass, JString};
use jni::sys::{jlong, jstring};
use jni::JNIEnv;

use crate::{Core, Failure};

#[no_mangle]
pub extern "system" fn Java_app_meshmap_engine_NativeCore_open(mut env: JNIEnv, _: JClass, path: JString) -> jlong {
    match read(&mut env, &path).and_then(|path| Core::open(&path)) {
        Ok(handle) => handle,
        Err(error) => {
            throw(&mut env, &error);
            0
        }
    }
}

/// # Safety
/// `handle` получен из `open` и ещё не закрыт.
#[no_mangle]
pub unsafe extern "system" fn Java_app_meshmap_engine_NativeCore_dispatch(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    unix_ms: jlong,
    steady_ms: jlong,
    event: JString,
) -> jstring {
    let reply = read(&mut env, &event).and_then(|event| Core::at(handle).dispatch(unix_ms, steady_ms, &event));
    answer(&mut env, reply)
}

/// # Safety
/// `handle` получен из `open` и ещё не закрыт.
#[no_mangle]
pub unsafe extern "system" fn Java_app_meshmap_engine_NativeCore_restore(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    unix_ms: jlong,
    steady_ms: jlong,
) -> jstring {
    let reply = Core::at(handle).restore(unix_ms, steady_ms);
    answer(&mut env, reply)
}

/// # Safety
/// `handle` получен из `open` и ещё не закрыт.
#[no_mangle]
pub unsafe extern "system" fn Java_app_meshmap_engine_NativeCore_snapshot(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    unix_ms: jlong,
    steady_ms: jlong,
) -> jstring {
    let reply = Core::at(handle).snapshot(unix_ms, steady_ms);
    answer(&mut env, reply)
}

/// # Safety
/// `handle` получен из `open` и ещё не закрыт.
#[no_mangle]
pub unsafe extern "system" fn Java_app_meshmap_engine_NativeCore_answer(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    unix_ms: jlong,
    steady_ms: jlong,
    query: JString,
) -> jstring {
    let reply = read(&mut env, &query).and_then(|query| Core::at(handle).answer(unix_ms, steady_ms, &query));
    answer(&mut env, reply)
}

/// # Safety
/// `handle` получен из `open`, после этого вызова он недействителен.
#[no_mangle]
pub unsafe extern "system" fn Java_app_meshmap_engine_NativeCore_close(_: JNIEnv, _: JClass, handle: jlong) {
    Core::close(handle);
}

fn read(env: &mut JNIEnv, text: &JString) -> Result<String, Failure> {
    Ok(env.get_string(text)?.into())
}

fn answer(env: &mut JNIEnv, reply: Result<String, Failure>) -> jstring {
    let sent = reply.and_then(|text| Ok(env.new_string(text)?));
    match sent {
        Ok(text) => text.into_raw(),
        Err(error) => {
            throw(env, &error);
            std::ptr::null_mut()
        }
    }
}

fn throw(env: &mut JNIEnv, error: &Failure) {
    // Если бросить исключение не вышло, виртуальная машина уже сама в исключении.
    let _ = env.throw_new("java/lang/IllegalStateException", error.to_string());
}
