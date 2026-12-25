use std::mem::{size_of, zeroed};
use std::os::windows::io::RawHandle;
use std::ptr::null;

use windows_sys::Win32::Foundation::{CloseHandle, HANDLE};
use windows_sys::Win32::System::JobObjects::{
    AssignProcessToJobObject, CreateJobObjectW, JobObjectExtendedLimitInformation, SetInformationJobObject, JOBOBJECT_EXTENDED_LIMIT_INFORMATION,
    JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
};

/// Чужая программа, которая закроется вместе с нашей, даже если наша упала.
pub struct Leash(HANDLE);

// SAFETY: ручку можно держать и закрыть в любом потоке.
unsafe impl Send for Leash {}
unsafe impl Sync for Leash {}

impl Leash {
    pub fn tie(process: RawHandle) -> Self {
        // SAFETY: структура заполнена целиком, размер указан её же.
        unsafe {
            let job = CreateJobObjectW(null(), null());
            let mut limits: JOBOBJECT_EXTENDED_LIMIT_INFORMATION = zeroed();
            limits.BasicLimitInformation.LimitFlags = JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
            let size = size_of::<JOBOBJECT_EXTENDED_LIMIT_INFORMATION>() as u32;
            SetInformationJobObject(job, JobObjectExtendedLimitInformation, (&raw const limits).cast(), size);
            AssignProcessToJobObject(job, process.cast());
            Self(job)
        }
    }
}

impl Drop for Leash {
    fn drop(&mut self) {
        // SAFETY: ручка наша и закрывается один раз.
        unsafe { CloseHandle(self.0) };
    }
}
