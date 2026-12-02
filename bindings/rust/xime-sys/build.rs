use std::env;
use std::path::PathBuf;

fn main() {
    println!("cargo:rerun-if-env-changed=XIME_NATIVE_DIR");

    let native_dir = match env::var("XIME_NATIVE_DIR") {
        Ok(dir) if !dir.trim().is_empty() => PathBuf::from(dir),
        _ => {
            let manifest_dir = PathBuf::from(env::var("CARGO_MANIFEST_DIR").unwrap());
            manifest_dir.join("../../../build/native")
        }
    };

    println!("cargo:rustc-link-search=native={}", native_dir.display());
    println!("cargo:rustc-link-lib=dylib=xime_core");

    let blur_dir = native_dir.join("blur");
    if blur_dir.exists() {
        println!("cargo:rustc-link-search=native={}", blur_dir.display());
        println!("cargo:rustc-link-lib=dylib=xime_blur_c");
    }

    let files_dir = native_dir.join("files");
    if files_dir.exists() {
        println!("cargo:rustc-link-search=native={}", files_dir.display());
        println!("cargo:rustc-link-lib=dylib=xime_files_c");
    }
}
