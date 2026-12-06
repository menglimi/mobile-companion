# 手机陪伴终端 HarmonyOS

鸿蒙原生版，使用 ArkTS + ArkUI 构建。与 Android 版共用移动网关协议，页面使用 ArkUI 原生控件。

## 构建

使用 DevEco Studio 26.0（SDK API 26、Hvigor 6.26.4）构建：

```powershell
$env:NODE_OPTIONS = ''
$env:DEVECO_SDK_HOME = 'E:\HuaweiDevEco Studio\DevEco Studio\sdk'
$env:NODE_HOME = 'E:\HuaweiDevEco Studio\DevEco Studio\tools\node'
$env:JAVA_HOME = 'E:\HuaweiDevEco Studio\DevEco Studio\jbr'
& 'E:\HuaweiDevEco Studio\DevEco Studio\tools\hvigor\bin\hvigorw.bat' assembleHap --mode module -p product=default
```

产物为 `entry/build/default/outputs/default/entry-default-unsigned.hap`。

## 功能

- 配对与移动网关连接（health/pair/status/persona/room/create/location/device/session）
- 原生视频通话（WebSocket + CameraKit + 按住说话 + TTS 播放）
- 一起看（视频同步播放 + B 站链接解析）
- 一起读（小说阅读器 + 划词提问）
- 位置共享（前台/持续共享 + 移动感知节流上报）
- 地点管理（标记/重命名/修改半径/删除）
- 7 种主题风格 × 明暗模式 + 玻璃质感强度调节
- 5 页导航（陪伴/一起/游戏/位置/设置）

## 不包含

- 屏幕共享（鸿蒙无 MediaProjection 对应 API）
- 手机活动摘要/伪窥屏（鸿蒙无 UsageStatsManager 对应 API）
- 多构建变体（统一为 LAN 版，允许 HTTP/WS 私有网络）