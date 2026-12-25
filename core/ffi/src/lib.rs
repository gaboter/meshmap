//! Граница с Kotlin. Шесть функций, данные идут строками JSON.

use std::path::Path;
use std::sync::Mutex;

use jni::objects::{JClass, JString};
use jni::sys::{jlong, jstring};
use jni::JNIEnv;
use meshmap_engine::{Engine, Now};

type Handle = Mutex<Engine>;
type Failure = Box<dyn std::error::Error>;

#[no_mangle]
pub extern "system" fn Java_app_meshmap_engine_NativeCore_open(mut env: JNIEnv, _: JClass, path: JString) -> jlong {
    let opened = read(&mut env, &path).and_then(|path| Ok(Engine::open(Path::new(&path))?));
    match opened {
        Ok(engine) => Box::into_raw(Box::new(Handle::new(engine))) as jlong,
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
    let reply = read(&mut env, &event).and_then(|event| {
        let event = serde_json::from_str(&event)?;
        with_engine(handle, |engine| {
            let outcome = engine.dispatch(event, now(unix_ms, steady_ms))?;
            Ok(serde_json::to_string(&outcome)?)
        })
    });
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
    let reply = with_engine(handle, |engine| Ok(serde_json::to_string(&engine.restore(now(unix_ms, steady_ms))?)?));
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
    let reply = with_engine(handle, |engine| Ok(serde_json::to_string(&engine.snapshot(now(unix_ms, steady_ms))?)?));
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
    let reply = read(&mut env, &query).and_then(|query| {
        let query = serde_json::from_str(&query)?;
        with_engine(handle, |engine| Ok(serde_json::to_string(&engine.answer(query, now(unix_ms, steady_ms))?)?))
    });
    answer(&mut env, reply)
}

/// # Safety
/// `handle` получен из `open`, после этого вызова он недействителен.
#[no_mangle]
pub unsafe extern "system" fn Java_app_meshmap_engine_NativeCore_close(_: JNIEnv, _: JClass, handle: jlong) {
    drop(Box::from_raw(handle as *mut Handle));
}

unsafe fn with_engine<T>(handle: jlong, work: impl FnOnce(&mut Engine) -> Result<T, Failure>) -> Result<T, Failure> {
    let engine = &*(handle as *const Handle);
    let mut engine = engine.lock().map_err(|_| "ядро остановилось после сбоя")?;
    work(&mut engine)
}

fn now(unix_ms: jlong, steady_ms: jlong) -> Now {
    Now { unix_ms: unix_ms.max(0) as u64, steady_ms: steady_ms.max(0) as u64 }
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
