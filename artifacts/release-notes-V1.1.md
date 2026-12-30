## V1.1 Debug APK

- Version: `1.1` (versionCode `11`)
- Package: `com.lan.filetransfer`
- minSdk: 26; targetSdk: 35; fixed HTTP port: 12123
- APK SHA-256: `C5B825D1F80A4EE53BAA290AF993A89BE86D63DC94B1DE9853CC6110320D0BBF`

### Verification
- Android Gradle build and lint task succeeded (Lint reports 38 warnings).
- Core JVM tests: 28 passed, 1 skipped, 0 failed; includes 256 MiB streaming and SHA-256 validation.
- APK v2 signature verified.
- No Android device/emulator was connected, so installation and on-device behavior are not verified.

### Known gaps
This package reflects the current local V1.1 build. Pause/resume after service restart, peer device names/live cross-device transfer state, and all-files-access settings authorization are not implemented. SAF multi-select remains the supported import flow.

The repository's `main` branch currently remains at the V1.0 source commit; this V1.1 Release publishes the locally built APK and its evidence without synchronizing source changes to `main`.