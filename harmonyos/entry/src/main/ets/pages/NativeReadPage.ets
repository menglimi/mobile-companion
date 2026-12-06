import { router } from '@kit.ArkUI';
import { ThemeSettings } from '../common/Theme';
import { Design } from '../common/Design';
import { ThemeTokens, ReadConfig } from '../services/Models';

@Entry
@Component
struct NativeReadPage {
  @State roomUrl: string = '';
  @State sessionToken: string = '';
  @State connected: boolean = false;
  @State bookContent: string = '欢迎来到一起读。在这里你可以与陪伴共同阅读，划词提问，探索故事的世界。\n\n请输入或粘贴小说内容开始阅读。';
  @State fontSize: number = 16;
  @State lineHeight: number = 1.8;
  @State paperColor: string = '#F5F0E8';
  @State inputText: string = '';
  @State selectedText: string = '';
  @State showSettings: boolean = false;
  @State showBookshelf: boolean = false;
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

        Text('一起读')
          .fontSize(16)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        // 设置按钮
        Button() {
          Text('⚙')
            .fontSize(18)
            .fontColor(this.tokens.text.secondary)
        }
        .backgroundColor(Color.Transparent)
        .onClick(() => { this.showSettings = !this.showSettings; })

        // 书架按钮
        Button() {
          Text('📚')
            .fontSize(18)
            .fontColor(this.tokens.text.secondary)
        }
        .backgroundColor(Color.Transparent)
        .onClick(() => { this.showBookshelf = !this.showBookshelf; })
      }
      .width('100%')
      .height(56)
      .padding({ left: 16, right: 16 })
      .backgroundColor(this.tokens.glass.fillStrong)

      // 阅读区域
      Scroll() {
        Text(this.bookContent)
          .fontSize(this.fontSize)
          .lineHeight(this.fontSize * this.lineHeight)
          .fontColor('#3A3028')
          .width('100%')
          .padding(20)
          .onAreaChange((oldArea, newArea) => {})
      }
      .width('100%')
      .layoutWeight(1)
      .backgroundColor(this.paperColor)
      .scrollBar(BarState.Auto)

      // 设置面板
      if (this.showSettings) {
        Column() {
          Row() {
            Text('字号')
              .fontSize(14)
              .fontColor(this.tokens.text.primary)
            Slider({ value: this.fontSize, min: 12, max: 24, step: 1 })
              .width('60%')
              .selectedColor(this.tokens.accent.base)
              .onChange((value: number) => { this.fontSize = Math.round(value); })
            Text(`${this.fontSize}`)
              .fontSize(14)
              .fontColor(this.tokens.text.primary)
              .width(30)
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)

          Row() {
            Text('行距')
              .fontSize(14)
              .fontColor(this.tokens.text.primary)
            Slider({ value: this.lineHeight * 10, min: 12, max: 24, step: 1 })
              .width('60%')
              .selectedColor(this.tokens.accent.base)
              .onChange((value: number) => { this.lineHeight = value / 10; })
            Text(`${this.lineHeight.toFixed(1)}`)
              .fontSize(14)
              .fontColor(this.tokens.text.primary)
              .width(30)
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)
          .margin({ top: 8 })

          Row() {
            Text('纸色')
              .fontSize(14)
              .fontColor(this.tokens.text.primary)
            Row() {
              ForEach(['#F5F0E8', '#FFFFFF', '#E8E8E8', '#1A1A1A'], (color: string) => {
                Circle({ width: 24, height: 24 })
                  .fill(color)
                  .stroke(this.paperColor === color ? this.tokens.accent.base : Color.Transparent)
                  .strokeWidth(2)
                  .margin({ left: 8 })
                  .onClick(() => { this.paperColor = color; })
              }, (color: string) => color)
            }
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)
          .margin({ top: 8 })
        }
        .width('100%')
        .padding(16)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })
      }

      // 划词提问输入
      Row() {
        TextInput({ placeholder: '划词提问或输入消息...', text: this.inputText })
          .layoutWeight(1)
          .height(40)
          .borderRadius(Design.RADIUS_FIELD)
          .backgroundColor(this.tokens.glass.fillSubtle)
          .fontColor(this.tokens.text.primary)
          .placeholderColor(this.tokens.text.hint)
          .onChange((value: string) => { this.inputText = value; })

        Button('提问')
          .height(40)
          .borderRadius(Design.RADIUS_BUTTON)
          .backgroundColor(this.tokens.accent.base)
          .fontColor(this.tokens.text.onAccent)
          .fontSize(14)
          .margin({ left: 8 })
          .onClick(() => {
            if (this.inputText.trim() !== '') {
              // 发送划词提问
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