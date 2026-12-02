//! Isolated FFI boundary calling into `xime-sys`.
//! All `unsafe` in the `xime` crate lives in this module.

use core::ffi::CStr;

pub(crate) fn raw_abi_version() -> u32 {
    // SAFETY: `xime_abi_version` is thread-safe, takes no pointers, and returns a u32.
    unsafe { xime_sys::xime_abi_version() }
}

pub(crate) fn raw_version_string() -> &'static str {
    // SAFETY: `xime_version_string` returns a static NUL-terminated ASCII string.
    unsafe {
        let ptr = xime_sys::xime_version_string();
        if ptr.is_null() {
            ""
        } else {
            CStr::from_ptr(ptr).to_str().unwrap_or("")
        }
    }
}

pub(crate) fn raw_context_create(abi_version: u32) -> Result<*mut xime_sys::xime_context, i32> {
    let mut ptr: *mut xime_sys::xime_context = core::ptr::null_mut();
    // SAFETY: `out_context` is a valid non-null pointer; C ABI sets it on success.
    let status = unsafe { xime_sys::xime_context_create(abi_version, &mut ptr) };
    if status == xime_sys::XIME_OK && !ptr.is_null() {
        Ok(ptr)
    } else {
        Err(status)
    }
}

pub(crate) fn raw_context_destroy(ptr: *mut xime_sys::xime_context) {
    // SAFETY: `ptr` was created by `xime_context_create` (or is null, which is allowed).
    unsafe { xime_sys::xime_context_destroy(ptr) };
}

pub(crate) fn raw_blur_rgba8888(
    pixels: &mut [u8],
    width: u32,
    height: u32,
    stride_bytes: usize,
    radius: i32,
    scale: i32,
) -> Result<u64, i32> {
    let mut hash: u64 = 0;
    // SAFETY: Caller verified `pixels.len() >= stride_bytes * height` and `stride_bytes >= width * 4`.
    // `xime_blur_rgba8888` is stateless and mutates only the provided buffer in place.
    let status = unsafe {
        xime_sys::xime_blur_rgba8888(
            pixels.as_mut_ptr().cast(),
            width,
            height,
            stride_bytes,
            radius,
            scale,
            &mut hash,
        )
    };
    if status == xime_sys::XIME_OK {
        Ok(hash)
    } else {
        Err(status)
    }
}

pub(crate) fn raw_file_checksums(path: &str) -> Result<xime_sys::xime_file_checksums_result, i32> {
    let mut out = core::mem::MaybeUninit::<xime_sys::xime_file_checksums_result>::zeroed();
    // SAFETY: `path` bytes are valid for `path.len()`, `out` is a valid writable struct pointer.
    let status = unsafe {
        xime_sys::xime_file_checksums(
            path.as_ptr().cast(),
            path.len(),
            out.as_mut_ptr(),
        )
    };
    if status == xime_sys::XIME_OK {
        // SAFETY: `xime_file_checksums` initializes all 4 NUL-terminated ASCII hex strings on XIME_OK.
        Ok(unsafe { out.assume_init() })
    } else {
        Err(status)
    }
}
