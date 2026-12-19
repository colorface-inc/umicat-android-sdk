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
- `PlayerIdentity.kt` — opt-in player identity (`PlayerIdentity.None` default,
  `PlayerIdentity.PlayGames(serverClientId, activity?)`) + the internal
  `PlayerIdentitySource` seam. With PlayGames, `playSignIn` asks the source for
  a proof BEFORE the nonce: not authenticated → no `identity` key (server applies
  the developer's unidentified-player setting, may 403); authenticated →
  `identity: {type:"playgames", authCode}`; authenticated but no code → throws
  `IDENTITY_UNAVAILABLE` (a failing proof is refused, never downgraded to anon).
  A NEW code is requested every sign-in incl. the 401 re-sign (codes are
  single-use). The SDK never shows UI — the game owns PGS init/sign-in.
  `currentPlayerId` = session `steamId` (`pgs:…` / `anon:google:…` / `dev:…`).
- `PlayGamesIdentitySource.kt` — the ONLY file importing Play Games
  (`isAuthenticated()` → `requestServerSideAccess(serverClientId, false)`).
  Activity: `PlayGames(activity = {…})` or the constructor's Context if it is an
  Activity (held weakly); neither → `IDENTITY_UNAVAILABLE`.
- `Seams.kt` — internal `Transport` / `IntegrityTokenSource`; the internal
  primary constructor of `UmicatAI` takes fakes for these + the identity source
  (public constructor unchanged). Tests use them, no Robolectric/MockWebServer.
- Surface mirrors the engine/iOS SDKs (configure/act/complete/signIn,
  isDevSession, useDrafts/fakeReplies, the error-code set).

Deps: `com.google.android.play:integrity`, `kotlinx-coroutines-android`.
`play-services-games-v2` is **`compileOnly`** on purpose: most games don't use
Play Games, and a normal dep would force GMS Games (and its manifest/app-id
requirements) on all of them. Games that opt in add it themselves.
Consequences handled: `PlayGamesIdentitySource.create` checks the class exists
(`Class.forName`) and throws a sentence instead of NoClassDefFoundError, and
`consumer-rules.pro` has `-dontwarn com.google.android.gms.games.**` so R8 in
apps without it doesn't fail on the missing references. Keep all PGS
references inside that one file.
minSdk 23, compileSdk 34. Test deps: junit 4, kotlinx-coroutines-test, real
`org.json:json` (android.jar's org.json is a throwing stub on the JVM).

**Validation:** `./gradlew :umicat:test :umicat:assembleRelease` — JVM unit
tests (`src/test`, `PlayerIdentityTest`) fake transport/integrity/identity.
The dev-token layer-3 e2e runs against prod with no device. **On a real device:**
Play Integrity passed on prod 2026-12-12, and Play Games identity 2026-12-18
(test app `ai.umicat.aitest`, umicat-android-aitest: `pgs:` session, a reused
auth code refused, anonymous pool) — see umicat-design ADR-071.

Related: ADR-071, the iOS SDK (umicat-ios-sdk), the engine SDKs.

## Request options and reply flags

- `UmicatOptions.depth` / `CompleteRequest.depth` (0.3.1): `"simple"` (default)
  or `"complex"` — which model the service's Routing sends to. The game never
  names a model (`model` is ignored server-side on the routed path).
- `maxTokens`: the visible reply's cap. Unset = as long as the model allows
  (server, ADR-074 D10, 2026-12-19). A reply that stopped at the cap comes back
  with `truncated == true` on `ActResponse` / `CompleteResponse` (0.3.0).

## Releasing

Public repo (MIT), served by **JitPack** from git tags: `vX.Y.Z` →
`com.github.colorface-inc:umicat-android-sdk:vX.Y.Z`. `umicat/build.gradle.kts`
has `maven-publish` (release variant + sources) and `jitpack.yml` pins JDK 17;
without them JitPack builds nothing usable. To release: bump the fallback
version in `umicat/build.gradle.kts` and the README/docs install line, check
`./gradlew :umicat:test :umicat:publishToMavenLocal` (the POM must NOT list
`play-services-games-v2` — it is compileOnly), commit, `git tag -a vX.Y.Z`,
push with `--follow-tags`, then request
`https://jitpack.io/com/github/colorface-inc/umicat-android-sdk/vX.Y.Z/umicat-android-sdk-vX.Y.Z.pom`
once to trigger the build and confirm 200. Versions: v0.3.0, v0.3.1, v0.4.0
(arg limits, `required`, `rejected`/`missing`) and v0.5.0 (memory, `UmicatException.reason`), all 2026-12-19 (the repo was private before). The docs page is
umicat-docs `content/docs/en/ai-service/android.mdx`.
