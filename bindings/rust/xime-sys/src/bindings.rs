// Checked-in raw C ABI bindings for XIME (bindings/c/include/XIME/xime.h & xime_blur.h).
// Regenerate / verify with: tools/regen-rust-bindings.sh

use core::ffi::{c_char, c_void};

pub const XIME_ABI_VERSION_MAJOR: u32 = 0;
pub const XIME_ABI_VERSION_MINOR: u32 = 2;
pub const XIME_ABI_VERSION: u32 = (XIME_ABI_VERSION_MAJOR << 16) | XIME_ABI_VERSION_MINOR;
pub const XIME_BLUR_MAX_RADIUS: i32 = 254;

pub type xime_status = i32;
pub const XIME_OK: xime_status = 0;
pub const XIME_ERROR_INVALID_ARGUMENT: xime_status = 1;
pub const XIME_ERROR_OUT_OF_MEMORY: xime_status = 2;
pub const XIME_ERROR_ABI_MISMATCH: xime_status = 3;
pub const XIME_ERROR_UNSUPPORTED: xime_status = 4;
pub const XIME_ERROR_BACKEND: xime_status = 5;
pub const XIME_ERROR_NOT_READY: xime_status = 6;

#[repr(C)]
pub struct xime_context {
    _private: [u8; 0],
}

#[repr(C)]
#[derive(Clone, Copy)]
pub struct xime_file_checksums_result {
    pub md5: [c_char; 33],
    pub sha1: [c_char; 41],
    pub sha256: [c_char; 65],
    pub crc32: [c_char; 9],
}

unsafe extern "C" {
    pub fn xime_abi_version() -> u32;
    pub fn xime_version_string() -> *const c_char;
    pub fn xime_status_string(status: xime_status) -> *const c_char;
    pub fn xime_context_create(abi_version: u32, out_context: *mut *mut xime_context) -> xime_status;
    pub fn xime_context_destroy(context: *mut xime_context);

    // xime_blur.h
    pub fn xime_blur_rgba8888(
        pixels: *mut c_void,
        width: u32,
        height: u32,
        stride_bytes: usize,
        radius: i32,
        scale: i32,
        input_hash: *mut u64,
    ) -> xime_status;

    // xime_files.h
    pub fn xime_file_checksums(
        path: *const c_char,
        path_length: usize,
        out: *mut xime_file_checksums_result,
    ) -> xime_status;
}
