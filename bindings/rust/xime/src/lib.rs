//! Safe Rust wrapper over the XIME C ABI (ADR-006).

mod ffi;

pub const ABI_VERSION: u32 = xime_sys::XIME_ABI_VERSION;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Error {
    InvalidArgument,
    OutOfMemory,
    AbiMismatch,
    Unsupported,
    Backend,
    NotReady,
    Unknown(i32),
}

impl Error {
    pub(crate) fn from_status(status: i32) -> Self {
        match status {
            xime_sys::XIME_ERROR_INVALID_ARGUMENT => Self::InvalidArgument,
            xime_sys::XIME_ERROR_OUT_OF_MEMORY => Self::OutOfMemory,
            xime_sys::XIME_ERROR_ABI_MISMATCH => Self::AbiMismatch,
            xime_sys::XIME_ERROR_UNSUPPORTED => Self::Unsupported,
            xime_sys::XIME_ERROR_BACKEND => Self::Backend,
            xime_sys::XIME_ERROR_NOT_READY => Self::NotReady,
            other => Self::Unknown(other),
        }
    }
}

/// Returns the ABI version reported by the loaded `xime_core` native library.
pub fn abi_version() -> u32 {
    ffi::raw_abi_version()
}

/// Returns the static version string of the loaded `xime_core` native library.
pub fn version_string() -> &'static str {
    ffi::raw_version_string()
}

/// Owned handle to a `xime_context`, freed on `Drop`.
/// Thread-safety: `ABI.md` says contexts may be created on any thread but must not be
/// destroyed while another thread uses them; left `!Send` and `!Sync` by default.
pub struct Context {
    ptr: *mut xime_sys::xime_context,
}

impl Context {
    pub fn new() -> Result<Self, Error> {
        ffi::raw_context_create(ABI_VERSION)
            .map(|ptr| Self { ptr })
            .map_err(Error::from_status)
    }
}

impl Drop for Context {
    fn drop(&mut self) {
        ffi::raw_context_destroy(self.ptr);
    }
}

/// Applies XIME's stateless in-place RGBA8888 stack blur (`xime_blur_rgba8888`) to `pixels`,
/// returning the input image hash.
///
/// Thread-safety: `xime_blur.h` and `ABI.md` document `xime_blur_rgba8888` as stateless and safe
/// to call concurrently from multiple threads on disjoint pixel buffers.
pub fn blur_rgba8888(
    pixels: &mut [u8],
    width: u32,
    height: u32,
    stride_bytes: usize,
    radius: i32,
    scale: i32,
) -> Result<u64, Error> {
    let min_stride = (width as usize).checked_mul(4).ok_or(Error::InvalidArgument)?;
    if width == 0 || height == 0 || stride_bytes < min_stride {
        return Err(Error::InvalidArgument);
    }
    let needed = stride_bytes.checked_mul(height as usize).ok_or(Error::InvalidArgument)?;
    if pixels.len() < needed {
        return Err(Error::InvalidArgument);
    }
    ffi::raw_blur_rgba8888(pixels, width, height, stride_bytes, radius, scale)
        .map_err(Error::from_status)
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct FileChecksums {
    pub md5: String,
    pub sha1: String,
    pub sha256: String,
    pub crc32: String,
}

fn c_buf_to_string(buf: &[core::ffi::c_char]) -> String {
    let bytes: Vec<u8> = buf.iter().take_while(|&&c| c != 0).map(|&c| c as u8).collect();
    String::from_utf8_lossy(&bytes).into_owned()
}

/// Computes MD5, SHA-1, SHA-256 and CRC32 of a file in a single streaming pass (`xime_file_checksums`).
pub fn file_checksums(path: &str) -> Result<FileChecksums, Error> {
    if path.is_empty() {
        return Err(Error::InvalidArgument);
    }
    let raw = ffi::raw_file_checksums(path).map_err(Error::from_status)?;
    Ok(FileChecksums {
        md5: c_buf_to_string(&raw.md5),
        sha1: c_buf_to_string(&raw.sha1),
        sha256: c_buf_to_string(&raw.sha256),
        crc32: c_buf_to_string(&raw.crc32),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn abi_version_matches_header() {
        assert_eq!(abi_version(), ABI_VERSION);
        assert_eq!(abi_version(), xime_sys::XIME_ABI_VERSION);
        assert!(!version_string().is_empty());
    }

    #[test]
    fn context_lifecycle() {
        let _ctx = Context::new().expect("xime_context_create should succeed");
    }

    #[test]
    fn blur_rgba8888_spreads_energy_and_checks_bounds() {
        let (w, h) = (16u32, 16u32);
        let stride = (w as usize) * 4;
        let mut buf = vec![0u8; stride * (h as usize)];
        for px in buf.chunks_exact_mut(4) {
            px[3] = 255; // opaque black background
        }
        for y in 6..10usize {
            for x in 6..10usize {
                let o = y * stride + x * 4;
                buf[o..o + 4].copy_from_slice(&[255, 255, 255, 255]);
            }
        }
        let hash = blur_rgba8888(&mut buf, w, h, stride, 2, 1).expect("blur_rgba8888 should succeed");
        assert_ne!(hash, 0);
        let neighbor = 5 * stride + 7 * 4;
        assert!(buf[neighbor] > 0 && buf[neighbor] < 255, "expected blurred neighbor, got {}", buf[neighbor]);
        let mut short = vec![0u8; 10];
        assert_eq!(blur_rgba8888(&mut short, w, h, stride, 2, 1), Err(Error::InvalidArgument));
    }

    #[test]
    fn file_checksums_known_vector() {
        let p = std::env::temp_dir().join("xime_rust_abc.bin");
        std::fs::write(&p, b"abc").unwrap();
        let res = file_checksums(p.to_str().unwrap()).expect("file_checksums should succeed");
        let _ = std::fs::remove_file(&p);
        assert_eq!(res.md5, "900150983cd24fb0d6963f7d28e17f72");
        assert_eq!(res.sha1, "a9993e364706816aba3e25717850c26c9cd0d89d");
        assert_eq!(res.sha256, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        assert_eq!(res.crc32, "352441c2");
    }
}
