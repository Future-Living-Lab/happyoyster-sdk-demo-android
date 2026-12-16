# Happy Oyster Android SDK Demo

中文 | [English](README.md)

`happyoyster-sdk-demo-android` 是 Happy Oyster 产品流程的端到端 Android 示例工程，用来演示宿主 App 如何组合：

- 三方服务端网关 `/server-api/*`
- Maven Central 依赖 `cn.happyoyster:opensdk:0.3.2`
- 世界创建、游玩、历史、产物与运行中控制

SDK 依赖从 Maven Central 解析；Alibaba RTC 依赖从 `settings.gradle.kts` 配置的阿里云 Maven 仓库解析。

`/server-api/*` 是 Demo 三方服务端接口，不是 Android SDK 公开 API。

## 环境要求

- Android Studio 可直接打开本目录，使用随 IDE 提供的 JDK 17 或兼容 JDK
- 本机已安装 Android SDK；本工程使用 `compileSdk 36`、`targetSdk 36` 和 `minSdk 24`
- 本目录自带 Gradle wrapper：Gradle `8.13`、Android Gradle Plugin `8.13.2`、Kotlin `2.0.21`
- Android 设备或模拟器能访问三方服务端 Gateway
- 配套服务端 Demo（Node 或 Python），或以任意服务端语言实现兼容 `/server-api/*` 协议的三方服务端

## Android Studio 运行

1. 先启动配套服务端 Demo（Node 或 Python），或启动以任意语言实现、提供兼容 `/server-api/*` 接口的自有三方服务端。
2. 使用 Android Studio 打开 `happyoyster-sdk-demo-android/` 目录。
3. 等待 Gradle sync 完成；本目录已包含 `settings.gradle.kts`、`build.gradle.kts`、`gradle.properties` 和 Gradle wrapper。
4. 选择 `happyoyster-sdk-demo-android` 运行配置，连接设备或启动模拟器，然后点击 Run。
5. 首次启动后进入「设置」页，填写 `Gateway Base URL`、`SDK API Host`，并确认账号已开通对应模式的模型。

## 配置地址

运行前先启动配套服务端，在「设置」中填写两个地址，并确认账号已开通所选模型。

- `Gateway Base URL` 填写三方服务端的 `/server-api` 地址。服务端负责签发临时 API Key、换取一次性 ticket、管理世界、查询历史与产物，以及更新剧本。
- `SDK API Host` 填写百炼控制台 API Key 页显示的裸域名，与服务端使用同一地域。
- 在「设置」中或「创建」页的「漫游」模式下，通过「探索模型」选择 **Adventure 1.0**（默认）或 **Adventure 1.5**。选择后立即保存。切换版本会清空列表缓存，「游玩」和「历史」中的漫游记录只显示当前版本。「故事」和「表演」的路由保持不变。

### 网关路由

App 向三方服务端发起 World 和 Travel 请求时携带 `X-Happy-Oyster-Mode`。创建世界时还会在请求体中传入 `mode`，查询世界列表时在查询参数中传入 `mode`。漫游请求另带 `X-Happy-Oyster-Model`，取值为下表中的完整模型名。获取临时 API Key 无需这两个请求头。

使用 1.5 前请先升级配套网关。查询 1.5 世界和历史列表时，App 会在查询参数中传入 `model`，网关在响应头 `X-Happy-Oyster-Model` 中返回已确认的路由。记录缺少 `model` 时，App 需通过该响应头确认记录属于 1.5。若账号只开通了漫游，请在「游玩」和「历史」中筛选「漫游」。

| 模式 | `X-Happy-Oyster-Mode` | 网关应用名与 `SDKConfig.model` |
| --- | --- | --- |
| 漫游 · Adventure 1.0 | `1` | `happyoyster-1.0-adventure` |
| 漫游 · Adventure 1.5 | `1` | `happyoyster-1.5-adventure` |
| 故事 · Directing | `2` | `happyoyster-1.0-directing` |
| 表演 · Acting | `3` | `happyoyster-1.0-acting` |

这两个请求头仅供三方服务端选择路由。从创建世界、换票、入场到获取产物，服务端与 SDK 须使用一致的 `/api/v2/apps/{model}/openapi/v1` 路由。仅修改创建请求体中的 `model` 无法将 1.0 入口切换到 1.5。每个世界固定绑定创建时的模型，体验其他版本需新建世界。

### 地址示例

`Gateway Base URL` 示例：

```text
http(s)://<gateway-host>/server-api
```

`SDK API Host` 示例：

```text
llm-xxxxxxxx.cn-beijing.maas.aliyuncs.com
```

两个地址默认留空。App 只在没有进行中的 Travel 时重新初始化 SDK。若账号未开通所选模型，可能收到 `AccessDenied`。

配套 Node、Python Demo 仅用于本地联调和实现参考。生产环境可选择任意服务端语言实现 `/server-api/*`，并补充身份认证、权限校验和限流；不要直接把任一 Demo 服务作为生产三方服务端。

如果网关部署在局域网机器上，真机调试时填写该机器的局域网 IP，例如：

```text
http://LAN_IP:3000/server-api
```

`Gateway Base URL` 必须是合法 `http://` 或 `https://` 地址。`SDK API Host` 只接受裸 host，不支持带 scheme 或 path 的完整 URL。`Gateway Base URL` 非法时，App 不会请求 `/server-api/*`；`SDK API Host` 非法或与 token 所属环境不匹配时，SDK 请求会失败。

## 构建与安装

```bash
cd happyoyster-sdk-demo-android
./gradlew testDebugUnitTest assembleDebug
adb install -r build/outputs/apk/debug/happyoyster-sdk-demo-android-debug.apk
```

独立构建时仍需本机已安装 Android SDK。Android Studio 会维护本地 `local.properties`；命令行构建可通过 `ANDROID_HOME` 环境变量或本地 `local.properties` 提供 `sdk.dir`。

## App 流程

1. 在「设置」中填写网关地址和 API Host。体验漫游时可在此选择 Adventure 版本。
2. 在「创建」页新建世界，或在「游玩」页下拉刷新已有世界。
   - **漫游**需要填写提示词、选择第一或第三人称视角，并提供宽高比为 1.5 至 2.0 的横屏首帧图。创建 1.5 世界时可选择分辨率。
   - **故事**的简单模式支持最多 6 张参考图。剧本模式（ScriptList）单独填写首帧图，须有 45 个 `acts`，且 `turn` 从 1 到 45 连续编号。内置剧本预设会自动带入首帧图片 URL，也可自行替换。
   - **表演**需要提示词和首帧图，图片须与所选的 `9:16` 或 `16:9` 画幅匹配。网关须支持 `mode=3`。
3. 图片支持 JPG/JPEG、PNG 和 WebP。可以填写 HTTP(S) URL、选择本地文件，或提供原始 Base64 或 data URI。较长的 Base64 可用剪贴板按钮粘贴，大图建议直接选择文件。
4. 提交创建请求后，App 会阻止重复提交，每 4 秒查询一次构建状态，最多查询 30 次。已有封面时仍会查询，超时后可下拉刷新。若构建失败，卡片会显示错误码和提示。
5. 在已就绪的世界卡片上点击「开始 Travel」。App 通过 `/server-api/temp-api-key` 获取临时 API Key，通过 `/server-api/travel-credential` 换取一次性 ticket。ticket 有效期为 30 分钟，成功入场后核销。刷新临时 API Key 不影响尚未使用的 ticket。
6. 播放器根据 `startTravel` 返回的 `aspectRatio` 设置画幅。漫游控件见下文。故事简单模式支持文本指令，`storyV2` 还支持暂停、恢复及回溯（4 秒的整数倍）。表演支持文本指令，`actingV2` 还支持暂停和恢复。
7. 在「历史」中查看失败原因，或播放、下载已完成的录像。视频加载失败可点击重试。

### Adventure 游玩

| 版本 | 创建时的分辨率 | 体验时长（秒） | 文本指令 |
| --- | --- | --- | --- |
| 1.0 | 省略 `resolution` | 60、90 或 120 | 不支持 |
| 1.5 | `480p` 或 `720p`，入场后固定 | 60 至 600 的任意整数，含两端 | 仅运行中可用 |

创建 1.5 世界时，App 在请求体中明确传入 `model` 和 `resolution`。创建 1.0 世界时省略这两个字段。入场时沿用创建时的分辨率。

在「游玩」页已就绪的漫游世界卡片上填写时长，App 将其作为 `maxExperienceTimeSec` 传给 `startTravel`。留空使用服务端默认值，通常为 60 秒。若服务端返回本局获准时长，游玩界面会显示该值。

世界卡片显示创建模型，控件根据 `startTravel` 返回的本局模型选择。点按发送一次动作，长按持续发送。移动、转动镜头和一个动作可合并为一次 `sendCommand` 调用，经 RTC 发出。松开某个按键时，其余按住的操作仍然生效。

- **1.0** 支持跳跃（`SPACE`）、攻击（`J`）、切换姿态（`K`）和冲刺（`L`）。
- **1.5** 支持攻击（`ATTACK`）、跳跃（`JUMP`）、冲刺（`SPRINT`）、站起（`STAND_UP`）、拍手（`CLAP`）、坐下（`SIT_DOWN`）、拾取物品（`PICK_UP`）、挥手（`WAVE`）、竖起大拇指（`THUMBS_UP`）、打开车头灯（`LIGHTS_ON`）和鸣笛（`HONK`）。画面效果取决于角色与场景。

1.5 运行中可通过 `sendInstruct` 提交最多 2000 个 Unicode 码点的文本指令。受理提示仅表示服务端已接收指令，实际效果需另行观察画面。

### 列表与会话状态

「游玩」和「历史」各自保留模式筛选和时间排序。选择「最新优先」时，列表先显示首批记录，滚动到底部会继续加载。选择「最早优先」时，Demo 会读完所选模式的各页再排序，因为接口按从新到旧分页。世界按创建时间排序，体验记录按开始时间排序（缺失时使用结束时间），无有效时间的记录排在末尾。

SDK 通过结构化 `raw` 返回失败原因时，Demo 按 `errorCode` 映射安全的中英文提示，不直接展示原始诊断文案。暂停、恢复和回溯等待期间禁用重复操作，收到对应的 paused/running 回调后才结束等待；请求失败后保留待确认状态，可重试同一操作或结束体验。

临时 API Key 仅为了 Demo 便利保存在 App 私有存储中，为空或即将过期时会在开始 Travel 前自动刷新。

对于运行中的 ScriptList Travel，App 请求三方服务端的 `POST /server-api/travels/update-script`，由三方服务端在服务端完成更新。这不是 Android SDK API，客户端也不能直接调用上游 OpenAPI；每次 update 必须提交完整 ScriptList，且必须包含恰好 45 个 `acts`。

## Adventure 真机验收步骤

1. 使用正式账号和支持按模型分流的网关，创建一个 `720p` 的 1.5 世界。核对世界卡片上的模型为 `happyoyster-1.5-adventure`。
2. 确认 59 和 601 秒均被拦截。填写 125 秒并入场，核对本局模型、获准时长和视频首帧。
3. 同时前进、转动镜头和挥手，逐个松开按键。提交文本指令，确认收到服务端受理提示。结束体验后，在「历史」中查看生成的录像。
4. 切换到 1.0，确认「游玩」和「历史」不再显示 1.5 的世界和记录。以 90 秒进入一个 1.0 世界，核对四个动作并确认没有漫游文本输入框。切回 1.5 后应能再次看到对应记录。

## 本地 HTTP

为了兼容 `http://` 调试网关，本 Demo 允许明文 HTTP。生产 App 不要直接照搬该配置。

## 边界

- `gateway/` 演示三方服务端 `/server-api/*` 调用。
- `sdk/` 只薄封装 `HappyOyster` 公开入口。
- `happyoyster-sdk-demo-android` 从 Maven Central 引入 `cn.happyoyster:opensdk:0.3.2`。
- Android App 不包含三方服务端；生产 App 必须接入以合适服务端语言实现、且具备安全防护的自有三方服务端。
