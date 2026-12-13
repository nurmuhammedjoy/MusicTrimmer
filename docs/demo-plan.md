# Plan: one-screen demo app that proves innertubex works

Goal: on a real phone, paste a YouTube video id, press Load, hear audio, with a
mini player pinned to the bottom. If the library fails, the screen must say why.
Nothing else. No search, no lists, no playlists, no downloads.

Host project: `MusicTrimmer` (has a working CI workflow). New module `:demo`.
`MusicTrimmer`'s `:app` stays untouched.

Library: consumed from JitPack, no local build, no changes to innertubex.

```
com.github.MetrolistGroup.innertubex:innertubex-android:v0.14.0
```

Confirmed on JitPack: `v0.14.0` build status `ok`, aar pom resolves, pulls
ktor 3.6.2, kotlinx-serialization 1.13.0, coroutines 1.11.0, quackjs-android 0.1.4.
Library facts from source: `minSdk 23`, `compileSdk 37`, Kotlin `2.5.0`.

## Hard constraints found while reading the library

1. `InnerTube.search()` returns a raw ktor `HttpResponse`, not parsed models.
   Parsing search renderers is its own chunk of work and proves nothing extra.
   So the demo takes a video id, not a search query. (Ponytail: skip it.)
2. `InnerTubeExtractor` has no public factory and needs 3 collaborators:
   `InnerTube`, `YouTubeCipherService`, `YtConfigParserImpl`. Copy the harness
   recipe (`innertubex/harness/.../Main.kt:442-459`), it is the only public example.
3. `ExtractedStream.audioUrl` can be `sabr://...`, an HLS manifest, or a plain
   googlevideo URL. Only the plain URL is trivial to play. Default hints
   (`wantVideo=false`, SABR/HLS allowed) usually land on the direct path, but the
   demo must refuse non-https URLs with a readable message instead of crashing.
4. No PO token provider exists for Android in this library (`TokenProvider` is a
   host-owned interface). Many videos will fail with playability/po-token errors.
   That is the experiment. Phase 2 would be a WebView token provider. Out of scope.
5. `compileSdk 37` in the aar forces the consumer to compile against 37, while
   MusicTrimmer uses AGP 8.13.2. Expect AGP to complain; suppress it per module.

## Versions to pin (checked to exist)

| thing | version |
| --- | --- |
| Kotlin + compose compiler plugin | `2.5.0` |
| androidx.compose:compose-bom | `2026.12.00` |
| androidx.activity:activity-compose | `1.13.0` |
| androidx.media3:media3-exoplayer | `1.11.1` |
| io.ktor:ktor-client-okhttp | `3.6.2` |
| innertubex | `v0.14.0` |

Do not upgrade `:app` or AGP. Only `:demo` gets new tooling.

## Files to touch

- `settings.gradle.kts`: add `jitpack.io` repo, content-filtered to the two
  `com.github.MetrolistGroup.*` groups (same pattern as innertubex's own settings),
  and `include(":demo")`.
- `build.gradle.kts`: declare `org.jetbrains.kotlin.android` and
  `org.jetbrains.kotlin.plugin.compose`, both `2.5.0`, `apply false`.
- `demo/build.gradle.kts`: `com.android.application` + both kotlin plugins,
  `namespace com.example.demo`, `minSdk 23`, `compileSdk 37`, `targetSdk 35`,
  `compileOptions`/`kotlin jvmTarget 17`, `buildFeatures.compose = true`,
  and `android.suppressUnsupportedCompileSdk=37` via
  `properties["android.suppressUnsupportedCompileSdk"] = "37"` (or gradle.properties).
- `demo/src/main/AndroidManifest.xml`: `<uses-permission android:name="android.permission.INTERNET"/>`,
  single `MainActivity`, `android:usesCleartextTraffic` not needed.
- `demo/src/main/kotlin/com/example/demo/MainActivity.kt`: activity + Compose screen.
- `demo/src/main/kotlin/com/example/demo/Tube.kt`: the library wiring (below).
- `demo/src/main/kotlin/com/example/demo/PlayerBox.kt`: ExoPlayer wrapper.
- `.github/workflows/android.yml`: build and upload the demo apk too.

## Tube.kt (the only interesting part)

```kotlin
val http = HttpClient(OkHttp) {
    followRedirects = false
    install(HttpTimeout) { requestTimeoutMillis = 60_000; connectTimeoutMillis = 10_000 }
    install(ContentNegotiation) { json() }
}
val logger = object : InnerTubeLogger { /* print only */ }
val tube = InnerTube(http, logger = logger)
val cipher = YouTubeCipherService(http, logger = logger)
val config = YtConfigParserImpl(http, tube, logger = logger, cipherService = cipher)
val extractor = InnerTubeExtractor(config, cipher, tube, logger = logger)

suspend fun resolve(videoId: String): ExtractedStream =
    extractor.extract(
        videoId = videoId,
        hints = ContentHints(),          // wantVideo = false, SABR/HLS left alone
        excludedClients = emptySet(),
        audioQuality = AudioQuality.HIGH,
        clientPlaybackNonce = generateClientPlaybackNonce(),
    ) ?: error("no stream")
```

`InnerTubeLogger` is an interface in the api dump: implement `log(event)`, keep it
to `Log.d` with no cookies/URLs (the repo's own AGENTS.md forbids logging signed
URLs). If compile complains about the interface shape, read
`innertubex/src/commonMain/.../InnerTubeLogger.kt` first, do not guess.

Guard rails in `resolve` or right after it:
- reject `audioUrl` that does not start with `https://`
- strip a pasted `https://youtu.be/ID` or `watch?v=ID` down to the 11 char id
  with a regex, reject anything else before calling the library

## PlayerBox.kt

ExoPlayer, not MediaPlayer, because `ExtractedStream.headers` must be sent and
progressive URLs want Range.

```kotlin
val dataSource = DefaultHttpDataSource.Factory()
    .setDefaultRequestProperties(stream.headers)
    .setAllowCrossProtocolRedirects(true)
player = ExoPlayer.Builder(context).setMediaSourceFactory(
    DefaultMediaSourceFactory(dataSource)
).build()
player.setMediaItem(MediaItem.fromUri(stream.audioUrl))
player.prepare(); player.play()
```

Release on activity destroy. No focus handling, no audio session, no foreground
service. Background playback is explicitly out of scope for the experiment.

## UI, exactly

One screen, top to bottom:
1. `OutlinedTextField` labelled "video id or url", single line.
2. `Button("Load")` and next to it a small `Text` status:
   `idle` / `resolving...` / `error: <reason>` / `<itag> <bitrate>kbps <clientName>`.
3. `LazyColumn` area left deliberately empty (spacer), so the bottom bar is
   obviously pinned. Do not fill it with anything.
4. Bottom bar (`NavigationBar`-ish `Surface` with tonal elevation):
   `title` + `author` (from `stream.mediaMetadata`), `IconButton` play/pause,
   `LinearProgressIndicator` from `player.currentPosition / duration`.

Error text must include `StreamResolveException.reason` and the first 3
`diagnostics.attempts` as `clientName: outcome`. That is the whole diagnostic
value of this app. Do not swallow exceptions into "failed".

## Task order for the builder (each ends in a CI-green commit)

1. Gradle wiring + empty Compose screen ("demo ok"). Proves Kotlin 2.5 + compose
   + compileSdk 37 + AGP 8.13.2 coexist before any library code exists.
2. `Tube.kt` + Load button that only prints the resolved itag/bitrate/client into
   the status text. Proves the jitpack artifact and extractor wiring.
3. `PlayerBox.kt` + bottom bar playback.
4. Error surface (reason + 3 attempts) and the id-parsing guard.

Build/verify only on GitHub Actions:
`gradle --no-daemon :demo:assembleDebug`, artifact `app-demo-debug.apk`.
CI needs `platforms;android-37` added to the sdkmanager line (keep 36 for `:app`).

## Acceptance

Install the demo apk, paste a known music video id, press Load:
- status shows a client name and itag within ~10s, and audio starts;
- or the screen shows a concrete library reason, which still answers "does it work".

## Known risks, in order of likelihood

1. AGP 8.13.2 may refuse `compileSdk 37`. Mitigation: the suppress property above.
   If it still fails, bump only `:demo` to AGP 9 style or drop to compileSdk 36 and
   test — but 36 against a 37 aar is a hard error, so the suppress flag is the fix.
2. JitPack can flake. Mitigation: `gradle/actions/setup-gradle` cache, retry once.
3. No PO tokens on Android: expect failures on many popular videos. This is a
   property of the library's design, not a bug in the demo.
4. `audioUrl` may be `sabr://` or an HLS manifest. The guard text will say so
   instead of the player hanging.
