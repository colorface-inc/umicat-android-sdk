# umicat AI service — Android SDK

A thin Kotlin client for a [umicat](https://umicat.ai) **AI service**: a game
you build for Android calls a character that talks and acts, over HTTPS, without
shipping a model key. The token the app holds works only for your one service
and lasts ~15 minutes.

On Android the sign-in proves the caller is *your* app, on a genuine device,
with **Play Integrity** over a server-issued nonce. Nothing secret lives in the
app, so this SDK is open source (MIT): the verdict is decrypted server-side with
your project's own Play Integrity keys (ADR-071).

## Install

Add JitPack to your repositories, then the dependency:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories { google(); mavenCentral(); maven("https://jitpack.io") }
}

// your app's build.gradle.kts
dependencies {
    implementation("com.github.colorface-inc:umicat-android-sdk:v0.3.1")
}
```

In umicat's **Dashboard → App access**, enter your app's **package name**, its
**signing-certificate SHA-256**, and the **Play Integrity response keys** you
download from Play Console (self-managed decryption). umicat decrypts the
verdict with those — it never holds a Google service account.

## Use

```kotlin
import ai.umicat.sdk.*

val ai = UmicatAI(context, projectId = "your-service-id")

val reply = ai.act(ActRequest(
    playbook = "suspect",
    observation = mapOf("room" to "lobby"),
    history = listOf(UmicatMessage("player", "Where were you?")),
    actions = listOf(UmicatActionDef("confess", "Admit the truth", mapOf("to" to "string"))),
))

println(reply.say)              // what the character says
for (action in reply.actions) { // what it chose — your code validates each one
    // the AI proposes, your game decides
}
```

A **task** is one of the app's one-shot text jobs — name an item, classify what
the player typed. The prompt is a file in your AI service project
(`public/tasks/<name>.md`); the app sends its name and its variables:

```kotlin
val out = ai.task("name_item", mapOf("rarity" to "rare", "level" to 12, "theme" to "frost"))
if (out.ok) label.text = out.text
```

A value that does not fit what the task declares throws, naming the variable.
See [Tasks](https://docs.umicat.ai/en/docs/ai-service/tasks).

`complete` sends a prompt written in the app. A released app is refused (403)
unless the project's owner turned on *Accept prompts written in the game*; it
always works in a developer session:

```kotlin
val out = ai.complete(CompleteRequest(prompt = "A gruff innkeeper greets a stranger."))
```

`options = UmicatOptions(depth = "complex")` asks for the model set for
*complex* in your service's Routing (default *simple*); `maxTokens` caps the
reply, and with none it may be as long as the model allows. A reply that
stopped at the cap has `truncated == true`.

`act` / `complete` are `suspend` functions. Sign-in and renewal are automatic:
the first call signs in, and a `401` signs in again and retries once.

## When it refuses

Each failure is a `UmicatException` with a `.code`, the HTTP `.status`, and the
service's message. Treat `PAYMENT_REQUIRED` and `RATE_LIMITED` as "the character
is quiet for now", never a crash.

| code | status | meaning |
| --- | --- | --- |
| `IDENTITY_UNAVAILABLE` | 0 | Play Games identity opted in but no proof (no Activity, library missing, or no auth code) |
| `UNAUTHORIZED` | 401 | token/attestation refused (already retried once) |
| `PAYMENT_REQUIRED` | 402 | the developer's budget or credits are out |
| `FORBIDDEN` | 403 | app access off, or the device failed integrity |
| `NOT_FOUND` | 404 | no such service, or the playbook isn't in the release |
| `CONFLICT` | 409 | nothing released yet, or a nonce was reused |
| `RATE_LIMITED` | 429 | back off |
| `UPSTREAM` | 502 | the developer's model key/provider was refused |

## Player identity (Play Games, optional)

By default every session is anonymous. To let your AI service count and limit
usage **per player**, opt in to Play Games Services v2 identity:

```kotlin
// your app's build.gradle.kts — the SDK does not bring this in
implementation("com.google.android.gms:play-services-games-v2:20.1.2")
```

```kotlin
val ai = UmicatAI(activity, projectId = "your-service-id")   // an Activity, held weakly
ai.playerIdentity = PlayerIdentity.PlayGames(
    serverClientId = "1234-abc.apps.googleusercontent.com",  // your WEB OAuth client id
    // activity = { currentActivity },  // optional, if you didn't pass an Activity above
)

ai.act(...)              // sign-in attaches a fresh Play Games server auth code
println(ai.currentPlayerId)  // "pgs:<playerId>" when identified, "anon:google:…" when not
```

Your game owns the Play Games flow (`PlayGamesSdk.initialize`, sign-in, any
"Sign in" button) — the SDK never shows UI. At each umicat sign-in it checks
whether the player is signed in to Play Games:

- **signed in** → it requests a new one-time server auth code and sends it; the
  service redeems it with Google and checks it belongs to your Play Games app.
  If no code can be obtained, sign-in fails with `IDENTITY_UNAVAILABLE` rather
  than continuing anonymously.
- **not signed in** → it signs in without identity, and the service applies your
  setting for unidentified players — possibly a `FORBIDDEN` (403) with the
  service's sentence, which you can show the player.

Setup: in Google Cloud create an OAuth client of type **Web application**, link
it to your game in Play Console → Play Games Services → Configuration →
Credentials, then in umicat's **Client access → Player sign-in** enter that
client's **id and secret** and your **Play Games application id**. Use the same
client id as `serverClientId` above.

## Developing without Play Integrity

Play Integrity can't pass on an emulator. For development, set a
[umicat personal access token](https://umicat.ai) (Settings → Access tokens) —
owner or collaborators only — and sign-in uses `/dev/session`:

```kotlin
ai.devToken = BuildConfig.UMICAT_DEV_TOKEN  // never ship one in a release build
ai.useDrafts = true     // the unreleased playbooks in your workspace
ai.fakeReplies = true   // a made-up reply, no model call, never billed
```

For any other engine, the [HTTP API](https://docs.umicat.ai/en/docs/ai-service/api)
is the whole interface.
