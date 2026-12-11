# Prebuilt native libraries

Speech recognition libraries, arm64-v8a and x86_64. They are not built by Gradle.

| File | Version | Source | sha256 |
|---|---|---|---|
| `libsherpa-onnx-jni.so` | sherpa-onnx 2.0.1 (git `af2d8d81`, Oct 26 2026) | `jniLibs/arm64-v8a/` of the official release archive [sherpa-onnx-v2.0.1-android.tar.bz2](https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.1/sherpa-onnx-v2.0.1-android.tar.bz2), unchanged | `5db8f89f12b2c900a98c9e01e00c475c59db35e9437a62e36e27839ec48b5575` |
| `libonnxruntime.so` | ONNX Runtime 1.28.2 | same archive, unchanged | `33847ad43bffe204699fd4a27f7f3603452a8cdaf2f9a44983a0bc31ffcf2da1` |

The archive's sha256 is `39003753ec293425ed56723ea9b972b98841a490af3311670c3060548d654330`.
The library versions are reported by `VersionInfo` (`getVersionStr2`, `getGitSha12`, `getGitDate2`) and by the strings in the files.

`libsherpa-onnx-jni.so` reads the fields of the Kotlin config classes by name, so
`app/src/main/kotlin/com/k2fsa/sherpa/onnx/*.kt` must come from the same sherpa-onnx version
(`sherpa-onnx/kotlin-api/` of tag v2.0.1). Update the libraries and the Kotlin files together.

`libvgtinyasr.so` (arm64-v8a and x86_64): TinyASR at `5144cc9dc6251fc6f451d59f3431e1664ab07fc3`,
GPL-3.0-or-later. Built from pinned source with a frame-aligned PCM reservation by `scripts/stt/build_vgtinyasr.sh` and our JNI wrapper
in `app/jni/vgtinyasr/`. Rust std, zlib (Android system), libc++ static; 16 KiB ELF load alignment.
Weights are not bundled. The x86_64 library permits native emulator checks.

Vosk Small Streaming RU uses the online API only. Do not load arm64 ORT via libndk_translation.
The native x86_64 pair is from the same verified sherpa-onnx v2.0.1 archive:

- `libsherpa-onnx-jni.so` SHA-256 `878d61116f244131263eec24297ef05bf508d02bccdede2a4e3ad3202bbdaa48`
- `libonnxruntime.so` SHA-256 `087e84297cad64acb823c3d901d6e0cc934e91add7cdb20da802cd1c0bea5c3e`
