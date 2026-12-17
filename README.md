# Happy Oyster Android SDK Demo

[中文](README.zh-CN.md) | English

Use the Android SDK to create a world, enter a live session, send commands and review the recording. **Wander uses Adventure 1.5**. The demo also supports Story (Directing) and Acting.

Gradle resolves `cn.happyoyster:opensdk:0.3.3` from Maven Central and Alibaba RTC from the Alibaba Cloud Maven repository in `settings.gradle.kts`.

## Quick start

1. Confirm that your account has access to Adventure 1.5. Start the [Node.js](https://github.com/Future-Living-Lab/happyoyster-sdk-demo-node) or [Python](https://github.com/Future-Living-Lab/happyoyster-sdk-demo-python) gateway on your computer. Set `BAILIAN_API_HOST` to the bare host shown in the Bailian console. Keep the main `DASHSCOPE_API_KEY` on the server.
2. Connect an Android device over USB with debugging enabled. If the gateway uses its default port, run `adb reverse tcp:3000 tcp:3000` on your computer to reach it from the device.
3. Open `happyoyster-sdk-demo-android/` in Android Studio, wait for Gradle sync and click Run. In **Settings**, enter the gateway URL and SDK API Host, then tap **Apply configuration**. The app replaces the saved configuration only after the gateway issues a temporary API Key.

| Setting | Value |
| --- | --- |
| `Gateway Base URL` | Use `http://127.0.0.1:3000/server-api` with USB forwarding. For a hosted gateway, use a URL the device can reach, such as `https://gateway.example.com/server-api`. |
| `SDK API Host` | Use the server's `BAILIAN_API_HOST`, such as `llm-xxxxxxxx.cn-beijing.maas.aliyuncs.com`. Omit the scheme and path. |
| `Wander SDK API Host` (optional) | Leave blank to use `SDK API Host`. If your gateway routes Wander to a separate workspace, enter that workspace’s bare API host here. Story and Acting still use `SDK API Host`. |

The Node.js and Python sample gateways each use a single workspace. Leave the optional field blank for either sample. When using multiple workspaces, make sure the SDK host for each model matches the workspace your gateway uses to issue tickets and temporary API Keys.

## Verify a Wander session

1. On **Create**, choose Wander and check that the page shows Adventure 1.5. Add a prompt and a landscape first frame, select first- or third-person view, choose `480p` or `720p` and tap **Create world**. The session inherits the world's resolution.
2. On **Play**, when the world is ready, enter `125` seconds and tap **Start travel**. Check the session model (`happyoyster-1.5-adventure`), the granted duration and the first video frame. Enter **any integer from 60 through 600** or leave the field blank for the 60-second default. Try 59 and 601 to check the validation message.
3. Once the session is **running**, check the SDK call log below the video. Collapse it for more room. Scroll through the movement, camera and interaction controls. In the text field below them, send “Change the sky to sunset,” check the acknowledgment and observe the video.
4. End the session, find it in **History** and play or download the recording when ready.

Play and History default to Wander. Creating a world sets Play to the new world’s mode and sorts newest first. Wait for entry to finish before starting another session. The app asks for confirmation before deleting a world.

Use a landscape JPG/JPEG, PNG or WebP image under 30 MB with a width-to-height ratio of 1.5 to 2.0. Select a file, enter an HTTP(S) URL or paste Base64. For URL inputs, the server must be able to fetch the image directly. Pull down to refresh a pending build.

### Wander controls

Tap once or hold for continuous input. The app combines movement, camera rotation and one action in a single `sendCommand` call over RTC. Releasing one control keeps the remaining inputs active.

| Actions | `interaction` values in order |
| --- | --- |
| Attack, jump, sprint | `ATTACK`, `JUMP`, `SPRINT` |
| Stand up, clap, sit down, pick up | `STAND_UP`, `CLAP`, `SIT_DOWN`, `PICK_UP` |
| Wave, thumbs up, lights on, honk | `WAVE`, `THUMBS_UP`, `LIGHTS_ON`, `HONK` |

Visible effects depend on the character and scene. During a running Wander session, use `sendInstruct` to submit up to 2,000 Unicode code points per instruction. An acknowledgment confirms receipt only.

## Connect your own gateway

The [gateway client](src/main/kotlin/cn/happyoyster/opensdk/demo/gateway/DemoGatewayClient.kt) calls your server's `/server-api/*` endpoints. World and Travel requests include both headers below. Route requests by `X-Happy-Oyster-Model`, which matches the `SDKConfig.model` used by the [SDK session](src/main/kotlin/cn/happyoyster/opensdk/demo/sdk/DemoSdkSession.kt). `X-Happy-Oyster-Mode` keeps the app compatible with gateways that route by mode. Keep the same `/api/v2/apps/{model}/openapi/v1` route from creation through ticket exchange, entry and artifact retrieval.

| Mode | `X-Happy-Oyster-Mode` | `X-Happy-Oyster-Model` |
| --- | --- | --- |
| Wander · Adventure | `1` | `happyoyster-1.5-adventure` |
| Story · Directing | `2` | `happyoyster-1.0-directing` |
| Acting | `3` | `happyoyster-1.0-acting` |

- The Wander creation body includes `mode=1`, `model=happyoyster-1.5-adventure` and `resolution`. World and history list queries for Wander include `model`. The app verifies the returned `model`. If a Wander world or history entry omits it, the gateway must confirm the route in the `X-Happy-Oyster-Model` response header.
- The app sends `X-Happy-Oyster-Model` when requesting or refreshing a temporary API Key at `POST /server-api/temp-api-key`. This endpoint does not require `X-Happy-Oyster-Mode`. The app stores keys only in memory and reuses a key only for the same model.
- The app checks the key’s remaining lifetime before and after requesting a ticket from `/server-api/travel-credential`. For Adventure, it refreshes the key unless the remaining lifetime exceeds the selected duration by more than 30 seconds. The app verifies the ticket belongs to the selected world before calling `startTravel`. The ticket expires in 30 minutes and is consumed on successful entry.
- Story in Simple mode supports up to six reference images and text instructions. ScriptList uses a separate first frame. Send all 45 consecutively numbered `acts` through `POST /server-api/travels/update-script` for each script update. `storyV2` supports pause, resume and rewind in four-second increments.
- Acting requires a prompt and a first frame matching the selected `9:16` or `16:9` canvas. It supports text instructions, with pause and resume for `actingV2`. The player uses the `aspectRatio` returned by `startTravel`.

SDK 0.3.3 removes unused ARTC screen sharing components during manifest merging. The demo declares `POST_NOTIFICATIONS` for ARTC lint checks. It does not request notification permission at startup or during playback.

Debug builds allow a local HTTP gateway. Release builds require HTTPS and disable the demo’s system debug logs. Enter the final gateway URL because the app does not follow gateway redirects. Add authentication, authorization and rate limits to your production server.

## Command-line build

Use JDK 17. Set `sdk.dir` in `local.properties` or configure `ANDROID_HOME`. This project uses Gradle 8.13, Android Gradle Plugin 8.13.2, Kotlin 2.0.21, `compileSdk 36`, `targetSdk 36` and `minSdk 24`. RTC supports `arm64-v8a` and `armeabi-v7a`.

```bash
cd happyoyster-sdk-demo-android
./gradlew testDebugUnitTest assembleDebug
adb install -r build/outputs/apk/debug/happyoyster-sdk-demo-android-debug.apk
```

`happyoyster-sdk-demo-android` declares the Maven Central dependency `cn.happyoyster:opensdk:0.3.3` in [build.gradle.kts](build.gradle.kts).
