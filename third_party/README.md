# Third-party components

Formulas in the chat are drawn by **JLaTeXMath** (the Android port), which is kept here as Java source and built
into the app with it; its fonts and tables ship inside the APK as assets. Buddy's built-in Linux runs through
**proot**, which ships inside the APK as native libraries
(named `lib*.so` so Android extracts them). They are built from source by [`native/build.sh`](../native/build.sh)
with the Android NDK in CI (or Termux's clang on a phone), the way Termux builds them. The sources are here:
proot and libandroid-shmem as git submodules at their release tags, and the three files of talloc that the build
uses (`talloc.c`, `talloc.h`, `lib/replace/replace.h`), unchanged from the talloc 2.5.0 release.

| File in the APK | Component | Version | Licence | Source |
|---|---|---|---|---|
| `libproot.so`, `libproot-loader.so` | PRoot (Termux fork) | 5.1.107.102 | GPL-2.0 ([text](proot-LICENSE.txt)) | [`proot/`](proot), https://github.com/termux/proot (tag v5.1.107.102) |
| `libtalloc.so` | talloc | 2.5.0 | LGPL-3.0-or-later ([text](talloc-LICENSE.txt)) | [`talloc/`](talloc), from https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz |
| `libandroid-shmem.so` | libandroid-shmem | 0.7 | BSD-3-Clause ([text](libandroid-shmem-LICENSE.txt)) | [`libandroid-shmem/`](libandroid-shmem), https://github.com/termux/libandroid-shmem (tag v0.7) |
| `libbuddystt.so` | Buddy's own on-phone speech to text ([`native/stt.c`](../native/stt.c)), built with sherpa-onnx's C API header | 2.0.1 | Apache-2.0 ([text](sherpa-onnx-LICENSE.txt)) | [`sherpa-onnx/c-api.h`](sherpa-onnx), unchanged from https://github.com/k2-fsa/sherpa-onnx (tag v2.0.1) |
| `classes.dex`, `assets/third_party/jlatexmath/res` | JLaTeXMath (Scilab), Android port by noties | 0.2.0, changed (see its README) | GPL-2.0-or-later with a linking exception; fonts: Knuth's licence, the dsrom licence and SIL OFL 1.1 ([texts](jlatexmath-LICENSE.txt)) | [`jlatexmath/`](jlatexmath), https://github.com/noties/jlatexmath-android (tag v0.2.0) |

Downloaded at runtime, not bundled: Alpine Linux (minirootfs and packages, various open-source licences,
https://alpinelinux.org), Claude Code (Anthropic, installed with Anthropic's official installer under
Anthropic's terms), Codex (OpenAI, from npm), Android build-tools and the Android platform (Google,
Android SDK terms), fetched only when developer mode's toolchain is set up. Only when the user installs Antigravity:
the Antigravity CLI (Google, under Google's terms) and, because it needs glibc, two packages from Debian 12,
unchanged: libc6 2.36-9+deb12u14 (GNU C Library, LGPL-2.1-or-later) and libgcc-s1 12.2.0-14+deb12u1 (GCC's runtime
library, GPL-3.0-or-later with the GCC Runtime Library Exception), from https://deb.debian.org or
https://snapshot.debian.org, which have their sources too. Only when the user downloads Parakeet
(Settings → Voice): sherpa-onnx 2.0.1's Android libraries (Apache-2.0) with ONNX Runtime (MIT), from k2-fsa/sherpa-onnx's
GitHub release, and NVIDIA's Parakeet TDT 0.6B v3 speech model (CC BY 4.0) in sherpa-onnx's format, from Hugging Face
(csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8). Only when the user downloads Gemma 4 E2B (Pixel), on a phone with
a Tensor G5: three libraries of Google's, each Apache-2.0 as its Maven entry states, from
https://dl.google.com/android/maven2: litertlm-android 0.21.0 (LiteRT-LM, whose Java interface Buddy declares in
`app/src/full/java/com/google/ai/edge/litertlm`), litert-ynnpack 2.5.0 and litert-npu-runtime-google-tensor 2.5.0 (LiteRT).

Fonts: Geist and Geist Mono (SIL Open Font License, `app/src/main/assets/fonts/OFL-Geist.txt`).
Icons: Material Symbols (Apache-2.0).
