import { router } from '@kit.ArkUI';
import { ThemeSettings } from '../common/Theme';
import { Design } from '../common/Design';
import { ThemeTokens } from '../services/Models';

@Entry
@Component
struct PrivacyPage {
  @State themeStyle: string = 'aurora';
  @State themeMode: 'light' | 'dark' = 'dark';

  private get tokens(): ThemeTokens {
    return ThemeSettings.tokensOf(this.themeStyle, this.themeMode);
  }

  build() {
    Column() {
      // 顶栏
      Row() {
        Button() {
          Text('返回')
            .fontSize(14)
            .fontColor(this.tokens.text.secondary)
        }
        .backgroundColor(Color.Transparent)
        .onClick(() => { router.back(); })

        Text('隐私与数据说明')
          .fontSize(16)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)
      }
      .width('100%')
      .height(56)
      .padding({ left: 16, right: 16 })
      .backgroundColor(this.tokens.glass.fillStrong)

      Scroll() {
        Column() {
          this.privacySection('数据采集', [
            '位置共享仅在用户主动开启时运行，关闭后立即停止上报。',
            '位置经纬度在手机端先保留到约百米粒度；模糊定位权限会自动使用网络定位。',
            '持续位置共享仅通过前台服务运行，并始终显示可立即停止的常驻通知。',
            '位置心跳只刷新服务端接收时间，不伪造新坐标或新采集时间。'
          ])

          this.privacySection('令牌与加密', [
            '配对令牌、会话令牌和 Screen Companion 令牌使用系统安全存储（AssetStoreKit）加密保存。',
            '配对令牌只用于换取会话令牌，成功后立即从本机清除。',
            '移动网关不会持久化原始 GPS 或屏幕帧；配对会话在服务端内存中维护。'
          ])

          this.privacySection('不采集的内容', [
            '不读取屏幕像素、通知正文、聊天内容或窗口标题。',
            '不声明开机广播或安装更新广播，设备重启后必须由用户重新打开持续位置共享。',
            '所有构建变体均不提供屏幕共享或屏幕采集能力。'
          ])

          this.privacySection('断开与清理', [
            '首页的"断开配对并清除本机数据"会先停止位置共享，再关闭服务端会话并删除本机令牌、地址、用户 ID 与设备标识。',
            '也可在系统设置中清除应用数据。'
          ])

          this.privacySection('网络通信', [
            'LAN 版允许本机、局域网和组网地址使用 HTTP/WS；公网明文地址仍被客户端策略拒绝。',
            'HTTPS 核心版只允许 HTTPS/WSS，仅请求联网权限。',
            '组网链路应开启端到端加密。'
          ])
        }
        .width('100%')
        .padding(16)
      }
      .width('100%')
      .layoutWeight(1)
      .scrollBar(BarState.Auto)
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.tokens.background.start)
  }

  @Builder
  privacySection(title: string, items: string[]) {
    Column() {
      Text(title)
        .fontSize(18)
        .fontColor(this.tokens.text.primary)
        .fontWeight(600)
        .margin({ bottom: 12 })

      ForEach(items, (item: string) => {
        Row() {
          Text('•')
            .fontSize(14)
            .fontColor(this.tokens.accent.base)
            .margin({ right: 8 })
          Text(item)
            .fontSize(14)
            .fontColor(this.tokens.text.secondary)
            .layoutWeight(1)
        }
        .width('100%')
        .margin({ top: 6 })
      }, (item: string, index: number) => `${title}_${index}`)
    }
    .width('100%')
    .padding(20)
    .borderRadius(Design.RADIUS_CARD)
    .backgroundColor(this.tokens.glass.fillStrong)
    .border({ width: 1, color: this.tokens.glass.stroke })
    .margin({ top: 12 })
  }
}