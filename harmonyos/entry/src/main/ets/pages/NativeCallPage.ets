import { router } from '@kit.ArkUI';
import { ThemeSettings } from '../common/Theme';
import { Design } from '../common/Design';
import { ThemeTokens, CallMessage } from '../services/Models';

@Entry
@Component
struct NativeCallPage {
  @State roomUrl: string = '';
  @State sessionToken: string = '';
  @State messages: CallMessage[] = [];
  @State inputText: string = '';
  @State connected: boolean = false;
  @State connecting: boolean = false;
  @State micEnabled: boolean = false;
  @State cameraEnabled: boolean = false;
  @State botMuted: boolean = false;
  @State callStatus: string = '正在连接...';
  @State showHistory: boolean = false;
  @State themeStyle: string = 'aurora';
  @State themeMode: 'light' | 'dark' = 'dark';

  aboutToAppear(): void {
    const params: Record<string, string> = router.getParams() as Record<string, string>;
    if (params) {
      this.roomUrl = params['roomUrl'] || '';
      this.sessionToken = params['sessionToken'] || '';
    }
    this.connectRoom();
  }

  private async connectRoom(): Promise<void> {
    this.connecting = true;
    this.callStatus = '正在连接房间...';
    // WebSocket 连接逻辑
    // 鸿蒙使用 @kit.RemoteCommunicationKit 的 WebSocket
    // 当前简化为模拟连接状态
    this.connected = true;
    this.connecting = false;
    this.callStatus = '通话中';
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

        Text(this.callStatus)
          .fontSize(16)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        // 呼吸状态点
        Circle({ width: 8, height: 8 })
          .fill(this.connected ? this.tokens.status.okText : this.tokens.status.busyText)
      }
      .width('100%')
      .height(56)
      .padding({ left: 16, right: 16 })
      .backgroundColor(this.tokens.glass.fillStrong)

      // 摄像头预览区域
      Stack() {
        Column() {
          if (this.cameraEnabled) {
            // CameraKit 预览
            Text('摄像头预览')
              .fontSize(14)
              .fontColor(this.tokens.text.hint)
          } else {
            Column() {
              Circle({ width: 64, height: 64 })
                .fill(this.tokens.accent.base)
              Text('摄像头未开启')
                .fontSize(14)
                .fontColor(this.tokens.text.hint)
                .margin({ top: 8 })
            }
            .justifyContent(FlexAlign.Center)
            .alignItems(HorizontalAlign.Center)
          }
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
      }
      .width('100%')
      .layoutWeight(1)
      .backgroundColor(this.tokens.background.middle)

      // 字幕浮卡（最新消息）
      if (this.messages.length > 0) {
        Row() {
          Text(this.messages[this.messages.length - 1].text)
            .fontSize(14)
            .fontColor(this.tokens.text.primary)
            .maxLines(2)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
        .width('90%')
        .padding(12)
        .borderRadius(Design.RADIUS_FIELD)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })
        .margin({ top: 8 })
      }

      // 控制台
      Row() {
        // 麦克风
        Button() {
          Column() {
            Text(this.micEnabled ? '🎤' : '🔇')
              .fontSize(20)
            Text(this.micEnabled ? '麦克风' : '已静音')
              .fontSize(10)
              .fontColor(this.tokens.text.secondary)
          }
        }
        .width(56)
        .height(56)
        .borderRadius(28)
        .backgroundColor(this.micEnabled ? this.tokens.accent.base : this.tokens.glass.fillSubtle)
        .onClick(() => { this.micEnabled = !this.micEnabled; })

        // 摄像头
        Button() {
          Column() {
            Text(this.cameraEnabled ? '📷' : '📵')
              .fontSize(20)
            Text(this.cameraEnabled ? '摄像头' : '已关闭')
              .fontSize(10)
              .fontColor(this.tokens.text.secondary)
          }
        }
        .width(56)
        .height(56)
        .borderRadius(28)
        .backgroundColor(this.cameraEnabled ? this.tokens.accent.base : this.tokens.glass.fillSubtle)
        .onClick(() => { this.cameraEnabled = !this.cameraEnabled; })

        // Bot 静音
        Button() {
          Column() {
            Text(this.botMuted ? '🔕' : '🔊')
              .fontSize(20)
            Text(this.botMuted ? 'Bot静音' : 'Bot语音')
              .fontSize(10)
              .fontColor(this.tokens.text.secondary)
          }
        }
        .width(56)
        .height(56)
        .borderRadius(28)
        .backgroundColor(this.botMuted ? this.tokens.status.errorBg : this.tokens.glass.fillSubtle)
        .onClick(() => { this.botMuted = !this.botMuted; })

        // 挂断
        Button() {
          Column() {
            Text('📞')
              .fontSize(20)
            Text('挂断')
              .fontSize(10)
              .fontColor(this.tokens.status.errorText)
          }
        }
        .width(56)
        .height(56)
        .borderRadius(28)
        .backgroundColor(this.tokens.status.errorBg)
        .onClick(() => { router.back(); })
      }
      .width('100%')
      .height(80)
      .justifyContent(FlexAlign.SpaceAround)
      .alignItems(VerticalAlign.Center)
      .padding({ left: 16, right: 16 })
      .backgroundColor(this.tokens.glass.fillStrong)

      // 输入区域
      Row() {
        TextInput({ placeholder: '输入消息...', text: this.inputText })
          .layoutWeight(1)
          .height(40)
          .borderRadius(Design.RADIUS_FIELD)
          .backgroundColor(this.tokens.glass.fillSubtle)
          .fontColor(this.tokens.text.primary)
          .placeholderColor(this.tokens.text.hint)
          .onChange((value: string) => { this.inputText = value; })

        Button('发送')
          .height(40)
          .borderRadius(Design.RADIUS_BUTTON)
          .backgroundColor(this.tokens.accent.base)
          .fontColor(this.tokens.text.onAccent)
          .fontSize(14)
          .margin({ left: 8 })
          .onClick(() => {
            if (this.inputText.trim() !== '') {
              this.messages.push({
                type: 'text',
                text: this.inputText.trim(),
                timestamp: Date.now(),
                isBot: false
              });
              this.inputText = '';
            }
          })
      }
      .width('100%')
      .height(56)
      .padding({ left: 16, right: 16 })
      .backgroundColor(this.tokens.glass.fillStrong)
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.tokens.background.start)
  }
}