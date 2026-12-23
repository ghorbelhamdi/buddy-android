# Buddy Engine in the APK

The on-device build script can package a separately compiled Buddy Engine.
The default build includes none of its binaries. The engine runs only
Qwen4-35B-A3B, and a build without it doesn't offer that model. Other
models keep llama.cpp's official build. No model files or service keys
belong in the APK.

The usual route: `tools/engine_from_repo.sh` takes the engine from its repo
at the commit in `tools/ENGINE_COMMIT` (a clean clone, never a working copy
with changes), builds it in Termux, packages it as below and runs
`./build.sh` with the variables set. Raise `tools/ENGINE_COMMIT` to ship a
newer engine. The release on GitHub is built by its workflow, which takes the
engine the same way with the NDK (`tools/engine_for_gradle.sh`, into
`app/src/engine`), for the GitHub APK and Buddy Code only: F-Droid's APK and
Buddy MCP are built without it.

To package a build by hand, set these variables for the existing on-device
build workflow.

* `BUDDY_ENGINE_SRC` points to the engine checkout with its LICENSE and
  licenses directory.
* `BUDDY_ENGINE_DIR` contains the arm64 Android PIE named `buddy-engine`
  built with SERVER=1, DOTPROD=1 and VULKAN=1, the runtime at
  `lib/libc++_shared.so`, and SHA256SUMS listing both paths. Remove any
  Termux-specific RUNPATH before recording checksums. Include
  `licenses/LICENSE-libcxx-LLVM.TXT` and `licenses/libc++-termux-copyright`.
* Optional `BUDDY_DSP_DIR` contains `build/libbuddy_q8_skel.so` and
  `build/SHA256SUMS` listing that path relative to the directory. Use
  the matching Hexagon v75 module and engine host. Omit the variable to
  leave offload disabled.

Use trusted local builds. The checksums detect accidental changes only.
The packer validates architecture, required identifiers and duplicate
entries before appending the libraries and license notices to the unsigned
APK. Run `python3 tools/pack_buddy_engine_test.py` for fixture tests.
The normal build then aligns and signs the result.

With the matching DSP packaged on SM8650, Auto tries the combined
CPU, GPU and Hexagon configuration first. If startup fails, it retries
with CPU and GPU, then CPU only. Explicit NPU uses CPU plus Hexagon.
When the module is absent or incompatible, explicit NPU doesn't start
Qwen4 and says to pick Auto instead. For a live test, verify a positive `hvx_calls`
count in the engine log after a prompt. The selected device label alone
does not demonstrate that the DSP accepted work.
