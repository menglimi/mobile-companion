import { router } from '@kit.ArkUI';
import { ThemeSettings } from '../common/Theme';
import { Design } from '../common/Design';
import { ThemeTokens, WatchSyncState } from '../services/Models';

@Entry
@Component
struct NativeWatchPage {
  @State roomUrl: string = '';
  @State sessionToken: string = '';
  @State videoUrl: string = '';
  @State inputUrl: string = '';
  @State playing: boolean = false;
  @State positionMs: number = 0;
  @State durationMs: number = 0;
  @State connected: boolean = false;
  @State syncMessage: string = '';
  @State themeStyle: string = 'aurora';
  @State themeMode: 'light' | 'dark' = 'dark';

  aboutToAppear(): void {
    const params: Record<string, string> = router.getParams() as Record<string, string>;
    if (params) {
      this.roomUrl = params['roomUrl'] || '';
      this.sessionToken = params['sessionToken'] || '';
    }
  }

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

        Text('一起看')
          .fontSize(16)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        Circle({ width: 8, height: 8 })
          .fill(this.connected ? this.tokens.status.okText : this.tokens.status.busyText)
      }
      .width('100%')
      .height(56)
      .padding({ left: 16, right: 16 })
      .backgroundColor(this.tokens.glass.fillStrong)

      // 视频播放区域
      Stack() {
        if (this.videoUrl) {
          // 使用 Video 组件播放
          Video({ src: this.videoUrl })
            .width('100%')
            .height('100%')
            .autoPlay(true)
            .controls(true)
            .onStart(() => { this.playing = true; })
            .onPause(() => { this.playing = false; })
            .onUpdate((e) => { this.positionMs = e.time; })
            .onPrepared((e) => { this.durationMs = e.duration; })
        } else {
          Column() {
            Text('请输入视频链接')
              .fontSize(16)
              .fontColor(this.tokens.text.hint)
            Text('支持 B 站链接、可信视频直链、本地视频')
              .fontSize(13)
              .fontColor(this.tokens.text.tertiary)
              .margin({ top: 8 })
          }
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
        }
      }
      .width('100%')
      .layoutWeight(1)
      .backgroundColor(this.tokens.background.middle)

      // 输入视频链接
      Row() {
        TextInput({ placeholder: '输入视频链接或 B 站链接', text: this.inputUrl })
          .layoutWeight(1)
          .height(40)
          .borderRadius(Design.RADIUS_FIELD)
          .backgroundColor(this.tokens.glass.fillSubtle)
          .fontColor(this.tokens.text.primary)
          .placeholderColor(this.tokens.text.hint)
          .onChange((value: string) => { this.inputUrl = value; })

        Button('播放')
          .height(40)
          .borderRadius(Design.RADIUS_BUTTON)
          .backgroundColor(this.tokens.accent.base)
          .fontColor(this.tokens.text.onAccent)
          .fontSize(14)
          .margin({ left: 8 })
          .onClick(() => {
            if (this.inputUrl.trim() !== '') {
              // 解析 B 站链接或直接使用直链
              this.videoUrl = this.inputUrl.trim();
              this.syncMessage = '已加载视频';
            }
          })
      }
      .width('100%')
      .height(56)
      .padding({ left: 16, right: 16 })
      .backgroundColor(this.tokens.glass.fillStrong)

      // 同步状态
      if (this.syncMessage) {
        Text(this.syncMessage)
          .fontSize(13)
          .fontColor(this.tokens.text.secondary)
          .margin({ top: 4 })
          .textAlign(TextAlign.Center)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.tokens.background.start)
  }
}