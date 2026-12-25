use std::ptr::{null, null_mut};

use windows_sys::Win32::Foundation::LocalFree;
use windows_sys::Win32::Security::Cryptography::{CryptProtectData, CryptUnprotectData, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB};

/// Закрывает секрет так, что открыть его сможет только этот же пользователь на этом компьютере.
pub fn protect(secret: &[u8]) -> Option<Vec<u8>> {
    // SAFETY: входные данные живут до конца вызова, остальные необязательные параметры пустые.
    call(secret, |input, output| unsafe {
        CryptProtectData(input, null(), null(), null(), null(), CRYPTPROTECT_UI_FORBIDDEN, output)
    })
}

pub fn unprotect(sealed: &[u8]) -> Option<Vec<u8>> {
    // SAFETY: то же, что в `protect`.
    call(sealed, |input, output| unsafe {
        CryptUnprotectData(input, null_mut(), null(), null(), null(), CRYPTPROTECT_UI_FORBIDDEN, output)
    })
}

fn call(bytes: &[u8], work: impl FnOnce(*const CRYPT_INTEGER_BLOB, *mut CRYPT_INTEGER_BLOB) -> i32) -> Option<Vec<u8>> {
    let input = CRYPT_INTEGER_BLOB { cbData: u32::try_from(bytes.len()).ok()?, pbData: bytes.as_ptr().cast_mut() };
    let mut output = CRYPT_INTEGER_BLOB { cbData: 0, pbData: null_mut() };
    if work(&input, &mut output) == 0 {
        return None;
    }
    // SAFETY: при успехе Windows выделила `cbData` байт, освобождать их должны мы.
    unsafe {
        let copy = std::slice::from_raw_parts(output.pbData, output.cbData as usize).to_vec();
        LocalFree(output.pbData.cast());
        Some(copy)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn secret_comes_back_only_untouched() {
        let mut sealed = protect(b"key").unwrap();
        assert!(!sealed.windows(3).any(|part| part == b"key"));
        assert_eq!(unprotect(&sealed).as_deref(), Some(&b"key"[..]));
        *sealed.last_mut().unwrap() ^= 1;
        assert_eq!(unprotect(&sealed), None);
    }
}
