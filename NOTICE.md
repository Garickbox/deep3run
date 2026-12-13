# NOTICE

Deep3Run is based on the author's own **deep2run** project
(`Garickbox/deep2run`, Copyright (c) 2026 Garickbox) and gradually ports
features from **Aether** (`aether-aiagent/aether`).

## Ported Aether components

The following files are ported from Aether, which is distributed under the
MIT License, Copyright (c) 2026 Sanuu7
(<https://github.com/aether-aiagent/aether/blob/main/LICENSE>):

- `app/src/main/java/com/garickbox/deepapk/harness/SecretRedactor.kt`
  (verbatim, only the package name was adapted)
- `app/src/test/java/com/garickbox/deepapk/SecretRedactorTest.kt`
  (adapted package/imports only)

Per the MIT terms, the Aether copyright notice and permission notice are
included here and in the ported source file header. Future ports from Aether
must be added to this list with their source paths.

The Aether repository itself is **not** vendored into this repo; it is used
as a read-only reference during porting.

## Third-party dependencies

Runtime dependencies are declared in `app/build.gradle.kts` and keep their
own licenses (AndroidX/Compose, OkHttp, ML Kit, Tesseract4Android, Kotlin
coroutines, JUnit for tests).
