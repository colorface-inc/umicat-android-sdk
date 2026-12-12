# umicat Android SDK (ADR-071)

Kotlin Android library (`:umicat`, namespace `ai.umicat.sdk`). A thin client for
a umicat AI service; the one Android-specific part is Play Integrity in sign-in.
The HTTP contract is ADR-069 §5 (same as every engine SDK); this only wraps it.
Policy is all server-side — no secret ships here.

- `UmicatAI.kt` — the client (suspend fns, HttpURLConnection on Dispatchers.IO,
  org.json). signIn: POST `/google/nonce` → Play Integrity classic token over
  the nonce → POST `/google/session`. act/complete attach the token and re-sign
  once on 401. Dev path (`devToken`) uses `/dev/session`, with `useDrafts` /
  `fakeReplies`. No stored key — Play Integrity needs none (unlike iOS App Attest).
- `PlayIntegrityProvider.kt` — `IntegrityManager.requestIntegrityToken` with the
  server nonce; the returned token is the encrypted verdict the SERVER decrypts
  with the project's own response keys. This side holds no secret.
- Surface mirrors the engine/iOS SDKs (configure/act/complete/signIn,
  isDevSession, useDrafts/fakeReplies, the error-code set).

Deps: `com.google.android.play:integrity`, `kotlinx-coroutines-android`.
minSdk 23, compileSdk 34.

**Validation:** `./gradlew :umicat:assembleRelease` compiles. The dev-token
layer-3 e2e runs against prod with no device; real Play Integrity is layer 4-5
(a real device + a Play Console app with Integrity enabled), deferred like the
engines' real-Steam-library launch.

Related: ADR-071, the iOS SDK (umicat-ios-sdk), the engine SDKs.
