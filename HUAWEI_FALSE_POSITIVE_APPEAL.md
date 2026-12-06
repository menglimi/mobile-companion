# 华为安全误报申诉材料

申诉时只附上正式 HTTPS 核心版 APK，不要提交 Debug APK、LAN 核心版或完整 LAN 版。

## 应用信息

- 应用名称：手机陪伴终端
- 包名：`com.menglimi.xingyuan`
- 版本：`0.1.5`（versionCode 6）
- 开发者：menglimi
- 联系方式：`https://github.com/menglimi/astrbot_plugin_private_companion/issues`
- 正式证书 SHA-256：`C86AEF7D3055E32E00414E8349BD88E6BE6512359E4A5FFD43F0ADEF387AC16E`
- 正式安全版 APK SHA-256：`01F3B5C4A56D2AB8CD7AFAC96BA936BA76A7A413F8E21BB5713AA2BC56C9E751`
- 源码/构建来源：`https://github.com/menglimi/astrbot_plugin_private_companion/tree/v6.2.0/android`
- 隐私政策：`https://github.com/menglimi/astrbot_plugin_private_companion/blob/v6.2.0/android/PRIVACY.md`

## 申诉说明

该应用是用户自行部署的 AstrBot 陪伴系统 Android 客户端。本次送审的 HTTPS 核心版最终 Manifest 仅请求 `android.permission.INTERNET`，不包含定位、摄像头、麦克风、通知、屏幕录制前台服务、短信读取、通讯录读取、无障碍控制、悬浮窗、静默安装、设备管理、后台定位、动态代码加载、命令执行、广告、支付或统计 SDK。

本次送审版本的能力边界如下：

- 配对、状态查询、一起看和工作协同只连接用户自行填写的服务地址。
- 视频通话使用原生 Android 房间界面连接用户自行部署的 Together Companion；本次送审的核心版不请求摄像头或麦克风权限，只提供文字、字幕与 Bot 音频播放。
- 摄像头、麦克风和定位只存在于位置 LAN 与完整 LAN 私有部署版，屏幕录制只存在于完整 LAN 版；这些侧载变体不作为本次申诉附件。
- 正式安全版只允许 HTTPS/WSS，令牌由 Android Keystore AES-GCM 加密保存，配对成功后删除一次性配对令牌。

应用组件仅 Launcher Activity 对外导出；核心版不包含屏幕共享 Service。请协助复核并解除“诈骗应用”误报。

## 建议附件

- 正式安全版 APK 与 SHA-256
- `apksigner verify --verbose --print-certs` 输出
- 权限用途和即时披露页面截图
- 应用内能力边界与隐私说明截图
- 隐私政策公开页面
- Manifest、依赖清单和源码仓库链接
