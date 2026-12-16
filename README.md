# Happy Oyster Android SDK Demo

[中文](README.zh-CN.md) | English

`happyoyster-sdk-demo-android` is an end-to-end Android sample for the Happy Oyster product flow. It demonstrates how a host app combines:

- A third-party server gateway exposing `/server-api/*`
- The Maven Central dependency `cn.happyoyster:opensdk:0.3.2`
- World creation, play, history, artifacts, and in-travel controls

The SDK resolves from Maven Central; the Alibaba RTC dependency resolves from the Alibaba Cloud Maven repository configured in `settings.gradle.kts`.

`/server-api/*` endpoints belong to the demo's third-party server; they are not part of the Android SDK public API.

## Requirements

- Android Studio, using its bundled JDK 17 or a compatible JDK, can open this directory directly
- A local Android SDK installation; this project uses `compileSdk 36`, `targetSdk 36`, and `minSdk 24`
- Gradle wrapper included: Gradle `8.13`, Android Gradle Plugin `8.13.2`, Kotlin `2.0.21`
- An Android device or emulator that can reach your third-party server gateway
- A companion server demo (Node or Python), or any third-party server that implements the compatible `/server-api/*` contract

## Run in Android Studio

1. Start a companion server demo first (Node or Python), or start your own third-party server in any language that exposes compatible `/server-api/*` endpoints.
2. Open the `happyoyster-sdk-demo-android/` directory in Android Studio.
3. Wait for Gradle sync to finish. This directory includes `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, and the Gradle wrapper.
4. Select the `happyoyster-sdk-demo-android` run configuration, connect a device or start an emulator, and click Run.
5. On first launch, open Settings and fill in `Gateway Base URL`, `SDK API Host`, and make sure the models used by the demo are enabled for your account.

## Configuration

The app needs a companion server. Set both addresses in Settings and use an account with access to the selected models.

- Set `Gateway Base URL` to your server's `/server-api` endpoint. The server issues temporary API Keys, obtains one-time tickets and handles world management, history, artifacts and script updates.
- Set `SDK API Host` to the bare host shown on the Bailian console's API Key page. Use the same region as the server.
- In Settings or under Wander on the Create tab, set **Adventure model** to **Adventure 1.0** (default) or **Adventure 1.5**. The app saves the selection immediately. Switching versions clears the list cache. Play and History show Adventure records only for the selected version. Story and Acting keep their existing routes.

### Gateway routing

The app sends `X-Happy-Oyster-Mode` on World and Travel requests to your server. Creation also includes `mode` in the request body and world lists include it in the query. Adventure requests additionally send `X-Happy-Oyster-Model` with the exact model name below. Temporary API Key requests need neither header.

Upgrade your gateway before selecting 1.5. The app includes the selected 1.5 model in World and Travel list queries. The gateway returns the verified route in the `X-Happy-Oyster-Model` response header. If a record omits `model`, the app requires this header to identify a 1.5 record. If your account only has Adventure access, select Wander in Play and History.

| App mode | `X-Happy-Oyster-Mode` | Gateway application and `SDKConfig.model` |
| --- | --- | --- |
| Wander · Adventure 1.0 | `1` | `happyoyster-1.0-adventure` |
| Wander · Adventure 1.5 | `1` | `happyoyster-1.5-adventure` |
| Story · Directing | `2` | `happyoyster-1.0-directing` |
| Acting | `3` | `happyoyster-1.0-acting` |

Use these headers only to select the route on your server. The server and the SDK must use the same `/api/v2/apps/{model}/openapi/v1` route from creation through ticket exchange, entry and artifact retrieval. Setting `model` in the create body alone cannot switch a 1.0 route to 1.5. Each world stays bound to its original model. Create a new world to try another version.

### Addresses

Example `Gateway Base URL`:

```text
http(s)://<gateway-host>/server-api
```

Example `SDK API Host`:

```text
llm-xxxxxxxx.cn-beijing.maas.aliyuncs.com
```

Both addresses start empty. The app reinitializes the SDK only when no Travel is active. A model that is unavailable to the account may return `AccessDenied`.

The companion Node and Python demos are for local integration and reference only. For production, implement `/server-api/*` in your preferred server-side language and add authentication, authorization, and rate limiting. Do not expose either demo service directly as a production third-party server.

If the gateway runs on a machine in your LAN, use that machine's LAN IP when testing on a physical device, for example:

```text
http://LAN_IP:3000/server-api
```

`Gateway Base URL` must be a valid `http://` or `https://` URL. `SDK API Host` accepts only a bare host, not a full URL with a scheme or path. If `Gateway Base URL` is invalid, the app does not call `/server-api/*`. SDK requests fail if `SDK API Host` is invalid or does not match the token's environment.

## Build and install

```bash
cd happyoyster-sdk-demo-android
./gradlew testDebugUnitTest assembleDebug
adb install -r build/outputs/apk/debug/happyoyster-sdk-demo-android-debug.apk
```

Standalone builds still require a local Android SDK installation. Android Studio maintains the local `local.properties` file; for command-line builds, provide `sdk.dir` through the `ANDROID_HOME` environment variable or a local `local.properties` file.

## App flow

1. In Settings, configure the gateway and API Host. Select an Adventure version if you plan to use Wander.
2. Open Create to build a world or pull down on Play to refresh existing worlds.
   - **Wander** requires a prompt, a first-person or third-person perspective and a landscape first frame with a width-to-height ratio of 1.5 to 2.0. Select the resolution when creating a 1.5 world.
   - **Story** supports up to six reference images in Simple mode. ScriptList needs a separate first frame and exactly 45 `acts` with consecutive turns 1–45. Bundled script presets fill in a first-frame image URL, which you can replace.
   - **Acting** requires a prompt and a first frame matching the selected `9:16` or `16:9` canvas. The gateway must support `mode=3`.
3. Use a JPG/JPEG, PNG or WebP image. The app accepts an HTTP(S) URL, a local file, raw Base64 or a data URI. Use the clipboard button for long Base64 strings or select a file for large images.
4. Submit once. The app blocks duplicate submissions and checks build status every four seconds, up to 30 times, even after the cover appears. Pull down to check again. If a build fails, the card displays the error code and a description.
5. On a ready card, tap **Start travel**. The app obtains a temporary API Key from `/server-api/temp-api-key` and a one-time ticket from `/server-api/travel-credential`. A ticket expires in 30 minutes and is consumed on successful entry. Refreshing the temporary key does not invalidate an unused ticket.
6. The player uses the `aspectRatio` returned by `startTravel` to size the video. Adventure controls are described below. Directing supports text instructions in Simple mode and adds pause, resume and rewind in four-second increments for `storyV2`. Acting supports text instructions and adds pause and resume for `actingV2`.
7. Check History for failure details or play and download completed recordings. Retry a failed video load from the same screen.

### Adventure sessions

| Version | Resolution at creation | Duration in seconds | Text instructions |
| --- | --- | --- | --- |
| 1.0 | Omit `resolution` | 60, 90 or 120 | Unavailable |
| 1.5 | `480p` or `720p`, fixed for the session | Any integer from 60 through 600 | Available while running |

The app includes `model` and `resolution` in the creation request for 1.5 and omits both fields for 1.0. The session inherits the world’s resolution on entry.

On Play, enter a duration on a ready Adventure card. The app passes it to `startTravel` as `maxExperienceTimeSec`. Leaving it blank uses the server default, normally 60 seconds. The session screen shows the granted duration when available.

The world card shows the creation model. The session's `startTravel` result determines the controls. Tap to send a single action or hold for continuous input. Movement, camera rotation and one action can share a single `sendCommand` call over RTC. Releasing a control keeps the remaining inputs active.

- **1.0** supports jump (`SPACE`), attack (`J`), switch stance (`K`) and sprint (`L`).
- **1.5** supports attack (`ATTACK`), jump (`JUMP`), sprint (`SPRINT`), stand up (`STAND_UP`), clap (`CLAP`), sit down (`SIT_DOWN`), pick up (`PICK_UP`), wave (`WAVE`), thumbs up (`THUMBS_UP`), lights on (`LIGHTS_ON`) and honk (`HONK`). The visible effect depends on the character and scene.

In a running 1.5 session, submit up to 2,000 Unicode code points with `sendInstruct`. Acknowledgment means the server accepted the instruction for processing. Check the video separately for its effect.

### Lists and session state

Play and History each keep their own mode filter and sort order. With Newest first, the list shows the first results and loads more as you scroll to the end. With Oldest first, the demo fetches all pages for the selected modes before sorting because the API pages from newest to oldest. Worlds are ordered by creation time and travels by start time (or end time if start time is missing). Records without a valid time appear last.

SDK failures with a structured `raw` payload are mapped to localized safe messages using `errorCode`; raw diagnostic messages are not displayed. Pause, resume, and rewind remain pending until the matching paused/running SDK callback. A request failure leaves the result uncertain; retry the same operation or end the experience.

The temporary API Key is stored in the app's private storage solely for demo convenience. The app refreshes it automatically before starting a Travel when it is empty or about to expire.

For a running ScriptList Travel, the app requests `POST /server-api/travels/update-script` on the third-party server, which performs the update server-side. This is not an Android SDK API, and the client must not call the upstream OpenAPI directly. Every update must contain the complete ScriptList with exactly 45 `acts`.

## Check Adventure on a device

1. Use your production account and a gateway that supports model selection. Create a 1.5 world at `720p`. Check that the card shows `happyoyster-1.5-adventure`.
2. Check that 59 and 601 seconds are rejected. Enter 125 seconds, start a session and confirm the session model, granted duration and first video frame.
3. Move forward, turn the camera and wave together. Release each input separately. Submit a text instruction, check the server acknowledgment, then end the session and find the recording in History when available.
4. Switch to 1.0. Check that the 1.5 world and session disappear from Play and History. Start a 1.0 session at 90 seconds, verify the four actions and confirm there is no Adventure text input. Switch back to 1.5 to see its records again.

## Cleartext HTTP

To support `http://` debug gateways, this demo allows cleartext HTTP. Do not copy this configuration directly into a production app.

## Boundaries

- `gateway/` demonstrates third-party server `/server-api/*` calls.
- `sdk/` is a thin wrapper over the public `HappyOyster` entry points only.
- `happyoyster-sdk-demo-android` consumes `cn.happyoyster:opensdk:0.3.2` from Maven Central.
- The Android app does not contain a third-party server service. Production apps must use their own secured third-party server, implemented in any suitable server-side language.
