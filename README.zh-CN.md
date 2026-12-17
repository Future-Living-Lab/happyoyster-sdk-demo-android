# Happy Oyster Android SDK Demo

中文 | [English](README.md)

用 Android SDK 创建世界、进入实时画面、发送指令并查看录像。**漫游固定使用 Adventure 1.5**。故事和表演分别使用 Directing 和 Acting。

Gradle 从 Maven Central 解析 `cn.happyoyster:opensdk:0.3.3`，从 `settings.gradle.kts` 配置的阿里云 Maven 仓库解析 Alibaba RTC。

## 快速开始

1. 确认账号已开通 Adventure 1.5。在电脑上按 [Node.js](https://github.com/Future-Living-Lab/happyoyster-sdk-demo-node) 或 [Python](https://github.com/Future-Living-Lab/happyoyster-sdk-demo-python) 示例启动配套网关。将百炼控制台的裸域名设为 `BAILIAN_API_HOST`，主密钥 `DASHSCOPE_API_KEY` 只保存在服务端。
2. 用 USB 连接已开启调试的 Android 真机。若网关使用默认端口，在电脑上运行 `adb reverse tcp:3000 tcp:3000`，让手机通过 USB 访问本机网关。
3. 用 Android Studio 打开 `happyoyster-sdk-demo-android/`，等待 Gradle 同步完成后点击 Run。在「设置」页填写网关地址和 SDK API Host，点击「应用配置」。网关成功签发临时 API Key 后，App 才会替换已保存的配置。

| 设置项 | 填写内容 |
| --- | --- |
| `Gateway Base URL` | 通过上述 USB 连接时填 `http://127.0.0.1:3000/server-api`。已有网关填设备可访问的地址，如 `https://gateway.example.com/server-api`。 |
| `SDK API Host` | 与服务端 `BAILIAN_API_HOST` 一致，例如 `llm-xxxxxxxx.cn-beijing.maas.aliyuncs.com`。仅填写域名，省略协议和路径。 |
| `漫游 SDK API Host`（选填） | 留空时沿用 `SDK API Host`。如果网关为漫游使用独立工作空间，请在此填写该空间的 API 域名。故事和表演仍使用 `SDK API Host`。 |

Node.js 和 Python 示例网关均使用单一工作空间，接入示例时请将此项留空。使用多个工作空间时，每个模型的 SDK 域名必须与网关为该模型签发 ticket 和临时 API Key 的工作空间一致。

## 验证一次漫游

1. 在**创建**页选择「漫游」，确认显示 Adventure 1.5。填写提示词，选择第一或第三人称视角、`480p` 或 `720p`，提供一张横屏首帧图，点击「创建世界」。分辨率随世界保存，入场时沿用。
2. 在**游玩**页待世界就绪后填入 `125` 秒，点击「进入世界」。核对本局模型 `happyoyster-1.5-adventure`、获准时长和视频首帧。可填 **60 至 600 的整数秒**，留空默认 60 秒。可用 59 和 601 检查越界提示。
3. 进入**运行中**状态后，在画面下方查看 SDK 调用日志。收起日志可为操作区留出更多空间。向下滚动操作区，依次试用移动、镜头和互动按键。在下方输入框发送「让天空变成晚霞」，查看受理提示和画面变化。
4. 结束体验后，在**历史**页查看本局记录，录像生成后可播放或下载。

「游玩」和「历史」默认筛选漫游。创建成功后，「游玩」会自动筛选新世界所属的模式，并按最新优先排序。入场时请等待连接完成。删除世界需要再次确认。

首帧图支持 JPG/JPEG、PNG、WebP，宽高比为 1.5 至 2.0，单张须小于 30 MB。可选本地文件、填写 HTTP(S) URL 或粘贴 Base64。使用 URL 时，服务端需要能直接读取图片。若构建仍在进行，可下拉刷新。

### 漫游控制

点按触发一次，长按持续输入。App 可将移动、镜头和一个动作合并为一次 `sendCommand` 调用，通过 RTC 发出。松开某个按键后，其余按住的操作继续生效。

| 动作 | `interaction` 值（按顺序） |
| --- | --- |
| 攻击、跳跃、冲刺 | `ATTACK`、`JUMP`、`SPRINT` |
| 站起、拍手、坐下、拾取物品 | `STAND_UP`、`CLAP`、`SIT_DOWN`、`PICK_UP` |
| 挥手、竖起大拇指、打开车头灯、鸣笛 | `WAVE`、`THUMBS_UP`、`LIGHTS_ON`、`HONK` |

动作效果取决于角色与场景。仅在漫游运行中可通过 `sendInstruct` 提交文本，每条最多 2000 个 Unicode 码点。受理提示只表示服务端已接收指令。

## 接入自己的网关

[网关客户端](src/main/kotlin/cn/happyoyster/opensdk/demo/gateway/DemoGatewayClient.kt) 调用三方服务端的 `/server-api/*`。World 和 Travel 请求携带下表中的两个请求头。网关按 `X-Happy-Oyster-Model` 选择应用，该值与 [SDK 会话](src/main/kotlin/cn/happyoyster/opensdk/demo/sdk/DemoSdkSession.kt) 中的 `SDKConfig.model` 一致。`X-Happy-Oyster-Mode` 用于兼容按模式分流的网关。从创建、换票、入场到查询产物，请始终使用同一条 `/api/v2/apps/{model}/openapi/v1` 路由。

| 模式 | `X-Happy-Oyster-Mode` | `X-Happy-Oyster-Model` |
| --- | --- | --- |
| 漫游 · Adventure | `1` | `happyoyster-1.5-adventure` |
| 故事 · Directing | `2` | `happyoyster-1.0-directing` |
| 表演 · Acting | `3` | `happyoyster-1.0-acting` |

- 创建漫游世界时，请求体显式传入 `mode=1`、`model=happyoyster-1.5-adventure` 和 `resolution`。查询漫游世界和历史列表时，查询参数带有 `model`。App 会核对返回的 `model`。如果漫游世界或历史记录缺少该字段，网关需通过 `X-Happy-Oyster-Model` 响应头确认实际路由。
- App 通过 `POST /server-api/temp-api-key` 申请或刷新临时 API Key 时携带 `X-Happy-Oyster-Model`，该接口无需 `X-Happy-Oyster-Mode`。临时密钥仅保存在内存中，只能在同一模型下复用。
- App 通过 `/server-api/travel-credential` 取票前后都会校验临时密钥的有效期。漫游要求剩余时间超过所选时长加 30 秒，不足时自动刷新。确认 ticket 属于所选世界后调用 `startTravel`。ticket 有效期 30 分钟，成功入场后核销。
- 故事简单模式支持最多 6 张参考图和文本指令。剧本模式（ScriptList）使用独立首帧图，更新时通过服务端 `POST /server-api/travels/update-script` 提交 45 个连续编号的 `acts`。`storyV2` 支持暂停、恢复及按 4 秒的整数倍回溯。
- 表演需要提示词和匹配 `9:16` 或 `16:9` 画幅的首帧图，支持文本指令。`actingV2` 支持暂停和恢复。播放器按 `startTravel` 返回的 `aspectRatio` 布局。

SDK 0.3.3 会在清单合并时移除未使用的 ARTC 录屏组件。Demo 为兼容 ARTC 的 Lint 检查保留 `POST_NOTIFICATIONS` 声明，启动和播放均无需申请通知授权。

Debug 构建允许使用本地 HTTP 网关。Release 构建只接受 HTTPS 网关，并关闭 Demo 的系统调试日志。网关请直接填写最终地址，客户端不跟随重定向。正式应用请为自有服务端配置身份认证、授权和限流。

## 命令行构建

使用 JDK 17，在 `local.properties` 中设置 `sdk.dir` 或配置 `ANDROID_HOME`。工程使用 Gradle 8.13、Android Gradle Plugin 8.13.2、Kotlin 2.0.21、`compileSdk 36`、`targetSdk 36` 和 `minSdk 24`。RTC 支持 `arm64-v8a` 和 `armeabi-v7a`。

```bash
cd happyoyster-sdk-demo-android
./gradlew testDebugUnitTest assembleDebug
adb install -r build/outputs/apk/debug/happyoyster-sdk-demo-android-debug.apk
```

`happyoyster-sdk-demo-android` 在 [build.gradle.kts](build.gradle.kts) 中声明 Maven Central 依赖 `cn.happyoyster:opensdk:0.3.3`。
