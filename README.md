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

Add the dependency (via JitPack, or your own Maven once published):

```kotlin
dependencies {
    implementation("com.github.colorface-inc:umicat-android-sdk:0.1.0")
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

`act` / `complete` are `suspend` functions. Sign-in and renewal are automatic:
the first call signs in, and a `401` signs in again and retries once.

## When it refuses

Each failure is a `UmicatException` with a `.code`, the HTTP `.status`, and the
service's message. Treat `PAYMENT_REQUIRED` and `RATE_LIMITED` as "the character
is quiet for now", never a crash.

| code | status | meaning |
| --- | --- | --- |
| `UNAUTHORIZED` | 401 | token/attestation refused (already retried once) |
| `PAYMENT_REQUIRED` | 402 | the developer's budget or credits are out |
| `FORBIDDEN` | 403 | app access off, or the device failed integrity |
| `NOT_FOUND` | 404 | no such service, or the playbook isn't in the release |
| `CONFLICT` | 409 | nothing released yet, or a nonce was reused |
| `RATE_LIMITED` | 429 | back off |
| `UPSTREAM` | 502 | the developer's model key/provider was refused |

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
