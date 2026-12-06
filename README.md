# 手机陪伴终端

AstrBot 陪伴插件的 Android 和 HarmonyOS 原生客户端。

- **Android 0.4.2** 的工程在仓库根目录，应用源码在 `app/`。[位置 LAN 版 APK](https://github.com/menglimi/mobile-companion/releases/tag/android-v0.4.2)
- **HarmonyOS 0.3.0** 的 DevEco Studio 工程在 `harmonyos/`，真机安装要求对 HAP 签名。[构建说明](harmonyos/README.md) · [HAP 预发布](https://github.com/menglimi/mobile-companion/releases/tag/harmonyos-v0.3.0)

服务端由 AstrBot 陪伴插件提供。[陪伴插件仓库](https://github.com/menglimi/astrbot_plugin_private_companion) · [手机配对说明](docs/手机陪伴终端从零配对说明书.md)

## Android 构建变体

这是陪伴插件系列的 Android 原生终端，应用 ID 仍为 `com.menglimi.xingyuan`，以便已有正式签名版本直接覆盖升级。

应用按真实能力拆分为四个正式版本：

- `app-release.apk`（“手机陪伴终端”）：只允许 HTTPS/WSS，仅请求联网权限，适合公开分发和安全平台送审；原生通话保留文字、字幕和 Bot 音频播放，不采集相机或麦克风。
- `app-lanRelease.apk`（“手机陪伴终端”）：额外允许可信本机、局域网和组网地址使用 HTTP/WS，仍仅请求联网权限。
- `app-locationLanRelease.apk`（“手机陪伴终端”）：在 LAN 版基础上增加前台位置以及原生通话所需的摄像头、麦克风权限，是当前需要 GPS 与视频通话时的推荐版本。
- `app-fullLanRelease.apk`（“手机陪伴终端”）：位置能力的兼容发布版，不包含 MediaProjection 屏幕采集，适合需要通过设备安全检测的安装场景。

移动端职责收束成四件事：

- 通过 Private Companion V2（7.0.0 起内置 Reality）移动网关配对，并查询 Together / Screen / Reality 能力。
- 在不申请新增危险权限的前提下同步应用前后台、电量和充电状态，供 V2 Reality 状态接口使用。
- 使用 V2 Together 的一次性房间链接进入视频通话、一起看或工作协同。
- 用户可选择前台位置共享，或手动开启由前台服务和常驻通知承载的持续位置共享；位置只保留在内存中并按 TTL 过期。

## 最终用户安装与首次连接

当前手机与 AstrBot 电脑已经通过组网工具处于同一可信网络时，默认使用名称带 `LAN` 的核心正式签名 APK：

1. 在 AstrBot 插件管理中安装并启用 `astrbot_plugin_private_companion_v2` 7.0.0 或更高版本；Reality、Together、Game、Screen 已作为 V2 内置模块提供，不再需要单独安装 `astrbot_plugin_reality_companion`。如果本机还保留旧 Reality 网关，必须先停用，否则它会占用 6322 端口，V2 内置网关无法启动。
2. 在「陪伴小屋」的 Reality / 移动网关设置中打开 `mobile.enabled`，将 `mobile.host` 填为电脑的组网 IP，端口保持 `6322`；设置至少 24 位随机 `pairing_token`，并将 `allowed_user_id` 填为实际使用者的 AstrBot 用户 ID，且该用户要绑定到当前 V2 私聊目标。需要 HTTPS 反向代理时填写 `mobile.public_base_url`；`mobile.proxy_rooms` 保持开启，手机才会经网关访问一起房间与媒体。保存配置。
3. 重启 AstrBot 或重载 V2。移动网关在 V2 Reality 模块启动时绑定地址；从旧独立网关切换到 V2 后，旧内存会话不会迁移，手机会用保存的配对令牌自动重新配对。可在手机或同一组网设备访问 `http://电脑组网IP:6322/health` 检查网关是否可达，返回的 `data.service` 应为 `reality_companion_mobile`，并带有 `owner` / `execution_path`。
4. 只需配对和共同房间时安装 `app-lanRelease.apk`；需要位置时优先安装 `app-locationLanRelease.apk`；需要位置能力且希望使用完整 LAN 兼容包时安装 `app-fullLanRelease.apk`。所有构建变体均不包含屏幕采集能力。
5. 打开已安装的手机陪伴终端，在移动网关地址填写 `http://电脑组网IP:6322` 并输入配对令牌。用户 ID 由网关确认。配对令牌与会话令牌都以 Android Keystore 加密保存；服务端重启等导致会话失效时，App 会用保存的配对令牌自动重新配对并重试请求，无需重复填写；只有在服务端轮换过配对令牌后才需重新配对。

`app-release.apk` 是只允许 HTTPS/WSS 的公开分发版；当前直接使用组网 IP 的 HTTP/WS 环境应安装名称带 LAN 的版本。所有 LAN 版仍会拒绝公网明文地址，组网链路应开启端到端加密。

## 日常使用与停止

- **导航与主题**：底部悬浮玻璃导航岛分为“陪伴、一起、游戏、位置、设置”五页，页面切换带方向过渡。网关地址、配对令牌和断开操作集中在“设置”；主题选择为底部色板面板，切换时背景即时预览；玻璃表面强度滑杆调节，外观只保存在本机。
- **位置（位置 LAN / 完整 LAN）**：可打开“前台共享位置”，或手动启用“持续共享位置”。后者通过 Android 前台服务运行，持续显示可立即停止的常驻通知；同时监听可用的 GPS 与网络定位（前台共享也双通道监听），上报采用移动感知节流：移动时最快 15 秒一报（位移超 25 米），静止时保持约 55 秒一报兼顾电量；静止时用不改写原始采集时间的心跳维持服务端有效期，断网后有限退避重试。正式版不会监听设备重启或应用更新，重启后需由用户重新打开持续共享。持续共享本身覆盖前台与后台场景：运行期间“前台共享位置”开关会被禁用但保留原状态，不需要也不能再单独开启，停止持续共享后会自动恢复前台上报。位置页显示最后定位、最后成功上报、来源、精度和最近错误。
- **地点管理**：在位置页标记当前位置后，可进入独立的地点管理页选择、重命名、修改识别半径、别名、上级地点或删除“家”“公司”等地点。GPS 精度完整落在识别范围内并连续稳定命中后才确认到达；边界模糊时只显示“可能在附近”，不会生成到达/离开记忆。稳定地点会作为上下文发送给 Bot，并由陪伴插件整理成认知地图与 Memory Companion 记忆事件；原始坐标不会写入长期认知地图。
- **视频通话 / 一起看 / 工作协同**：配对后从应用底部的“一起”页创建一次性 Together 房间。视频通话使用原生页面（浮岛顶栏、呼吸状态点、字幕浮卡与控制台重设计），说话方式可在“按住说话”和“持续聆听”之间切换，选择会记住到下一次通话：按住说话松手发送；持续聆听由本地电平检测自动切分语句，Bot 播放时你开口会立刻打断播放，通话页离开前台即停止麦克风。静音键会立即停止当前播放，后续回复只显示文字且服务端不再调用 TTS。网络短暂中断时利用房间恢复令牌自动重连；所有房间链接统一指向移动网关（需 Reality Companion 开启 mobile.proxy_rooms，默认开启），页面/接口/媒体/WebSocket 均由网关中转，Together 与 Game Companion 只需在电脑本机可达；LAN 下原生通话不再依赖 HTTPS 隧道，游戏房间也不会再遇到不可达主机；当前媒体协议仍是低频图像帧与分段语音，不应描述成 WebRTC 连续音视频。一起看使用原生 Media3 全屏播放器，视频铺满整屏，玻璃顶栏与底部控制坞在播放时自动淡出、点按画面唤回，Bot 字幕以浮卡形式显示并自动收起；支持 B 站链接解析、可信视频直链、本地视频、分离音视频合并、进度同步与断线恢复，本地原文件不上传。游戏页以牌堆呈现可开的游戏，竖屏为单卡牌堆，横屏为左中右三张卡并排，点按任意卡牌开局。工作协同暂时保留应用内 WebView 页面。
- **断开与清理**：首页的“断开配对并清除本机数据”会先停止位置和屏幕共享，再关闭服务端会话并删除本机令牌、地址、用户 ID 与设备标识。也可在系统设置中清除应用数据。

## 后端配置

在 `astrbot_plugin_private_companion_v2` 的 Reality 移动网关（「陪伴小屋」）中开启：

```json
{
  "mobile": {
    "enabled": true,
    "host": "100.64.0.10",
    "port": 6322,
    "public_base_url": "",
    "proxy_rooms": true,
    "pairing_token": "请生成一段随机长令牌",
    "allowed_user_id": "你的 AstrBot 用户 ID",
    "session_ttl_hours": 168,
    "location_ttl_seconds": 900,
    "activity_enabled": false,
    "activity_ttl_seconds": 900,
    "screen_upload_enabled": true
  }
}
```

Android 的移动网关地址填写 V2 Reality 监听地址，例如 `http://100.64.0.10:6322`，不是 AstrBot Dashboard 的 `6185` 端口，也不是 Together 房间的内部端口。V2 7.0.0 网关提供：

```text
GET  /health                 POST /pair
GET  /status                 GET/POST /persona
POST /room/create            POST /game/room/create
POST /room/prepare           POST /room/invite
POST /room/join              POST /location
POST /location/heartbeat     POST /location/revoke
POST /device/status          POST /device/activity
POST /telemetry              POST /screen/heartbeat
GET  /snapshot               POST /session/close
```

手机客户端实际使用其中与配对、一起房间、游戏、位置、设备状态、活动摘要、屏幕心跳和会话关闭相关的一组接口；邀请/加入、`/snapshot` 与 `/telemetry` 是 V2 新增能力，当前 Android 版本尚未提供入口。服务端仍保留带 `/astrbot_plugin_reality_companion/mobile` 前缀的兼容别名，V2 另外支持带 V2 移动前缀的别名，新客户端使用上面的根路径。

### 与 V2 7.0.0 的协议差异

- `/room/create` 和 `/game/room/create` 现在会在请求中携带稳定的 `request_id`。同一次动作的网络重试复用原编号；成功后才生成下一次编号，避免“房间已创建但响应丢失”时重复建房。
- V2 7.x 的游戏类型形如 `native_v2:gomoku`、`native_v2:blackjack`。客户端保留前缀发送给网关，卡面、图标和类别按去掉前缀后的真实类型显示；旧版只认识裸类型，升级后不会再显示成统一的“游戏”。
- V2 7.0.0 的建房错误会返回可诊断的 `code`，未知结果标记 `uncertain: true`。客户端会保留原请求编号并提示重试，不再悄悄换号重放。
- V2 7.0.0 的游戏建房强制要求 `request_id`；旧 Android 客户端只发送 `game_type` 会被 409 拒绝，本版已修复。
- 从旧的独立 Reality 网关切换到 V2 后，旧会话不会迁移；手机保存的配对令牌会自动重新配对，只有服务端轮换了 `pairing_token` 才需要重新输入。

Android 0.4.1 (33) 已适配 Private Companion V2 7.0.0 的移动网关，并重做了通话、一起看与一起玩的页面表现。通话页新增“按住说话 / 持续聆听”切换、音量电平反馈与更清晰的对话气泡；一起看改为全屏播放器加自动收起的玻璃控制层，横屏使用单行控制坞；一起玩补齐牌堆信息层级、圆点分页与空状态，横屏显示三张卡；同时修正镜像版/大屏下被拉满的布局，收窄导航岛、弹层与页面正文宽度，并降低玻璃背景每帧新建着色器的开销。正式版仍不读取屏幕像素、通知正文、聊天内容或窗口标题；所有正式构建仍不声明开机广播或安装更新广播，设备重启后必须由用户重新打开持续位置共享。

Screen 能力已并入 V2 的 Screen 模块，不再单独安装旧 Screen Companion。正式发布构建不包含屏幕采集；只有调试构建会连接 V2 Screen 的远程入口（默认 `ws://电脑组网地址:6315`，以 V2 小屋实际配置为准），组网使用时应设置随机 `remote_auth_token`。Together 房间跨设备时要让房间服务监听组网接口，或使用 HTTPS/WSS 反向代理；原生 Android 在 `proxy_rooms` 开启时可通过局域网明文访问，公网仍应使用 HTTPS。

### 手机活动摘要（伪窥屏）

V2 Reality 模块的 `mobile.activity_enabled` 默认关闭。需要使用时，先在手机端“设置 → 隐私”打开“手机活动摘要（伪窥屏）”，再按系统提示授予“使用情况访问”。同一处可打开“活动摘要隐私模式”：开启时敏感应用匿名为“私密应用”，关闭时在用户明确同意的前提下保留完整应用名称和标识。摘要还会携带设备型号/平台、电量与充电状态、当前应用展示名、系统可见的音乐播放状态和最后上报时间；不会读取歌曲歌词、通知正文、聊天内容、窗口标题或屏幕像素。打开持续位置共享后，前台服务会每分钟更新一次摘要；未打开时，进入终端前台也会更新一次。摘要只在网关内存中保留短时间，陪伴上下文会使用“最近可能在使用……”的低确定性描述。

## 构建

需要 JDK 17 和 Android SDK 35。仓库已包含 Gradle Wrapper，不需要在系统中单独安装 Gradle。首次构建会下载 Gradle 8.11.1：

```powershell
.\gradlew.bat assembleDebug
# 或使用封装脚本
.\build.ps1 -Variant debug
```

Debug APK 仅用于本机开发，不得分发。它使用公开的 Android Debug 证书，容易被系统安全扫描判为未知高风险应用。

### 正式签名

首次发布前，在仓库外生成项目独占、长期不变的密钥。密钥一旦丢失，后续版本无法覆盖安装。示例：

```powershell
$signingDir = Join-Path $env:USERPROFILE '.android-signing'
New-Item -ItemType Directory -Force -Path $signingDir | Out-Null
keytool -genkeypair -v -keystore (Join-Path $signingDir 'xingyuan-release.jks') `
  -alias xingyuan-release -keyalg RSA -keysize 4096 -validity 10000 `
  -dname 'CN=Xingyuan Companion, O=menglimi, C=CN'
```

将 `signing.properties.example` 复制到 `%USERPROFILE%\.android-signing\xingyuan-companion\signing.properties`，填写仓库外密钥的绝对路径和密码。构建仍兼容已被 Git 忽略的 项目根目录的 `signing.properties`；也可用 `XINGYUAN_SIGNING_PROPERTIES` 指定另一份配置，或改用同名的 `XINGYUAN_STORE_FILE`、`XINGYUAN_STORE_PASSWORD`、`XINGYUAN_KEY_ALIAS`、`XINGYUAN_KEY_PASSWORD` 环境变量。

```powershell
.\build.ps1 -Variant release
.\build.ps1 -Variant lanRelease
.\build.ps1 -Variant locationLanRelease
.\build.ps1 -Variant fullLanRelease
```

- `release`：HTTPS 核心版，只允许 HTTPS/WSS，仅请求 `INTERNET`，适合公开分发和送审。
- `lanRelease`：LAN 核心版，允许本机、局域网和组网地址使用 HTTP/WS，仍仅请求 `INTERNET`；公网明文地址仍被客户端策略拒绝。
- `locationLanRelease`：位置 LAN 版，包含模糊/精确位置、持续共享所需的通知与前台定位服务，以及原生通话所需的摄像头、麦克风权限；不包含屏幕投影、开机广播或自动恢复组件。
- `fullLanRelease`：完整 LAN 兼容发布版，包含位置和通知能力；为降低误报，不包含 MediaProjection 屏幕采集、开机广播或自动恢复组件。

Release 任务缺少完整签名配置时会直接失败，不会悄悄生成未签名包。发布前应使用 Android SDK 的 `apksigner verify --verbose --print-certs` 核对 `debuggable=false`、v2/v3 签名和固定证书指纹，并记录 APK 的 SHA-256。首次从 Debug 证书切换到正式证书需要先卸载旧包，配对和本机设置会随之清除。

## 权限边界

- HTTPS 核心版与 LAN 核心版的最终 Manifest 都只包含 `INTERNET`；不包含定位、摄像头、麦克风、通知或屏幕投影前台服务权限。
- 视频通话使用原生 Android 通话页，通过 Together Companion WebSocket 房间协议连接；相机预览、按住说话或持续聆听、字幕和 Bot 音频播放均由原生控件实现，不加载房间网页。持续聆听只在通话页位于前台时录音，本地判断到完整的一句才上传音频段，离开页面立即停止并丢弃未发送的片段。
- 位置 LAN 与完整 LAN 版默认使用前台位置共享；只有用户手动打开“持续共享位置”时才会在后台继续更新，且始终保留可立即停止的常驻通知。位置心跳只刷新服务端接收时间，不伪造新坐标或新采集时间。关闭开关会调用撤销接口。
- 持续位置共享仅通过 Android 前台服务运行，并始终显示可立即停止的常驻通知。
- 前台服务能显著降低后台回收概率，但 Android 的强制停止、厂商电池策略和系统省电模式仍可终止服务；这类情形需在系统设置中按设备指引允许后台运行，应用不会绕过系统控制。
- 位置经纬度在手机端先保留到约百米粒度；模糊定位权限会自动使用网络定位，不会强行调用 GPS。
- 所有构建变体均不提供屏幕共享或屏幕采集能力，也不声明 MediaProjection 权限或服务。
- 安装时的厂商安全检测发生在应用运行前，热更新无法移除 Manifest 权限；不得通过动态代码加载规避检测。
- 配对、会话和 Screen Companion 令牌使用 Android Keystore 的 AES-GCM 加密保存；旧版本明文偏好会在首次读取时迁移并删除。
- 配对令牌只用于换取会话令牌，成功后立即从本机清除。
- 移动网关不会持久化原始 GPS 或屏幕帧；配对会话在服务端内存中维护，重启 AstrBot 后需要重新配对。

完整的数据字段、保存与撤销说明见 [`PRIVACY.md`](./PRIVACY.md)。公开发布前还需补齐开发者联系方式和实际服务端域名。
