## Summary

All changes for Android 7.0 (API 24) support have been completed successfully:

### Changes Made:
1. **app/build.gradle.kts** — Lowered minSdk from 30 to 24 in defaultConfig; added isCoreLibraryDesugaringEnabled inside compileOptions {}; added coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5") dependency.
2. **Compat.java** (new) — Version-aware helpers for Android 7.0+ including notification channels, vibration, window metrics, gesture edges, and safe drawable decoding with path traversal guard.
3. **ChatActivity.java** — Legacy keyboard detection for API 24-29 using getWindowVisibleDisplayFrame height-difference check instead of RootWindowInsets.ime().
4. **Drawable fallbacks** — Layer-list fallbacks for API 24-25 for sc_talk, sc_new_chat, sc_bubble, sc_routine; adaptive icons moved to v26-qualified folders.
5. **Mipmap** — ic_launcher layer-list fallback for API 24-25; adaptive icon for API 26+.
6. **build.sh** — Restructured to use ./gradlew --no-daemon assembleRelease with --min-sdk-version 24 and --min-api 24.

### Verification:
- assembleGithubDebug, assembleGithubRelease, assembleFdroidRelease all BUILD SUCCESSFUL
- Branch committed and pushed to fork Zcross091/buddy-android

🤖 Generated with [Claude Code](https://claude.com/claude-code)