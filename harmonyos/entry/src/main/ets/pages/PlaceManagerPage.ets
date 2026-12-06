import { router } from '@kit.ArkUI';
import { ThemeSettings } from '../common/Theme';
import { Design } from '../common/Design';
import { ThemeTokens, PlaceEntry } from '../services/Models';
import { PlaceStore } from '../services/PlaceStore';
import { common } from '@kit.AbilityKit';

@Entry
@Component
struct PlaceManagerPage {
  @State places: PlaceEntry[] = [];
  @State themeStyle: string = 'aurora';
  @State themeMode: 'light' | 'dark' = 'dark';
  @State editingId: string = '';
  @State editName: string = '';
  @State editAlias: string = '';
  @State editRadius: string = '';
  @State addingPlace: boolean = false;
  @State newName: string = '';
  @State newRadius: string = '100';

  private placeStore: PlaceStore = new PlaceStore(this.getUIContext().getHostContext() as common.Context);

  aboutToAppear(): void {
    this.loadPlaces();
  }

  private async loadPlaces(): Promise<void> {
    this.places = await this.placeStore.load();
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

        Text('地点管理')
          .fontSize(16)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        Button() {
          Text('+')
            .fontSize(20)
            .fontColor(this.tokens.accent.base)
        }
        .backgroundColor(Color.Transparent)
        .onClick(() => { this.addingPlace = !this.addingPlace; })
      }
      .width('100%')
      .height(56)
      .padding({ left: 16, right: 16 })
      .backgroundColor(this.tokens.glass.fillStrong)

      // 添加地点
      if (this.addingPlace) {
        Column() {
          TextInput({ placeholder: '地点名称', text: this.newName })
            .width('100%')
            .height(40)
            .borderRadius(Design.RADIUS_FIELD)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.primary)
            .placeholderColor(this.tokens.text.hint)
            .onChange((value: string) => { this.newName = value; })

          TextInput({ placeholder: '识别半径（米）', text: this.newRadius })
            .width('100%')
            .height(40)
            .borderRadius(Design.RADIUS_FIELD)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.primary)
            .placeholderColor(this.tokens.text.hint)
            .type(InputType.Number)
            .margin({ top: 8 })
            .onChange((value: string) => { this.newRadius = value; })

          Row() {
            Button('添加')
              .height(40)
              .borderRadius(Design.RADIUS_BUTTON)
              .backgroundColor(this.tokens.accent.base)
              .fontColor(this.tokens.text.onAccent)
              .fontSize(14)
              .onClick(() => {
                if (this.newName.trim() !== '') {
                  this.places = this.placeStore.add(
                    this.places, this.newName.trim(), 0, 0,
                    Number(this.newRadius) || 100
                  );
                  this.placeStore.save(this.places);
                  this.newName = '';
                  this.addingPlace = false;
                }
              })

            Button('取消')
              .height(40)
              .borderRadius(Design.RADIUS_BUTTON)
              .backgroundColor(this.tokens.glass.fillSubtle)
              .fontColor(this.tokens.text.secondary)
              .fontSize(14)
              .margin({ left: 8 })
              .onClick(() => { this.addingPlace = false; })
          }
          .margin({ top: 8 })
        }
        .width('90%')
        .padding(16)
        .borderRadius(Design.RADIUS_CARD)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })
        .margin({ top: 12 })
      }

      // 地点列表
      if (this.places.length === 0) {
        Column() {
          Text('还没有标记任何地点')
            .fontSize(16)
            .fontColor(this.tokens.text.secondary)
            .textAlign(TextAlign.Center)
          Text('在位置页点击"标记当前位置为地点"来添加')
            .fontSize(13)
            .fontColor(this.tokens.text.hint)
            .margin({ top: 8 })
        }
        .width('90%')
        .padding(40)
        .borderRadius(Design.RADIUS_CARD)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })
        .margin({ top: 24 })
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)
      } else {
        List() {
          ForEach(this.places, (place: PlaceEntry) => {
            ListItem() {
              if (this.editingId === place.id) {
                this.editPlaceItem(place)
              } else {
                this.placeItem(place)
              }
            }
          }, (place: PlaceEntry) => place.id)
        }
        .width('90%')
        .layoutWeight(1)
        .margin({ top: 12 })
        .divider({ strokeWidth: 1, color: this.tokens.glass.stroke })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.tokens.background.start)
  }

  @Builder
  placeItem(place: PlaceEntry) {
    Column() {
      Row() {
        Text(place.name)
          .fontSize(16)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
        if (place.alias) {
          Text(place.alias)
            .fontSize(13)
            .fontColor(this.tokens.text.secondary)
            .margin({ left: 8 })
        }
        Text(`${place.radius}m`)
          .fontSize(12)
          .fontColor(this.tokens.text.tertiary)
          .margin({ left: 8 })
      }
      .width('100%')

      Row() {
        Text(`${place.latitude.toFixed(4)}, ${place.longitude.toFixed(4)}`)
          .fontSize(12)
          .fontColor(this.tokens.text.tertiary)

        Row() {
          Button('编辑')
            .height(28)
            .borderRadius(Design.RADIUS_BUTTON)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.secondary)
            .fontSize(12)
            .onClick(() => {
              this.editingId = place.id;
              this.editName = place.name;
              this.editAlias = place.alias;
              this.editRadius = String(place.radius);
            })

          Button('删除')
            .height(28)
            .borderRadius(Design.RADIUS_BUTTON)
            .backgroundColor(this.tokens.status.errorBg)
            .fontColor(this.tokens.status.errorText)
            .fontSize(12)
            .margin({ left: 4 })
            .onClick(() => {
              this.places = this.placeStore.remove(this.places, place.id);
              this.placeStore.save(this.places);
            })
        }
      }
      .width('100%')
      .justifyContent(FlexAlign.SpaceBetween)
      .margin({ top: 4 })
    }
    .width('100%')
    .padding(12)
  }

  @Builder
  editPlaceItem(place: PlaceEntry) {
    Column() {
      TextInput({ text: this.editName })
        .width('100%')
        .height(36)
        .borderRadius(Design.RADIUS_FIELD)
        .backgroundColor(this.tokens.glass.fillSubtle)
        .fontColor(this.tokens.text.primary)
        .onChange((value: string) => { this.editName = value; })

      TextInput({ text: this.editAlias, placeholder: '别名' })
        .width('100%')
        .height(36)
        .borderRadius(Design.RADIUS_FIELD)
        .backgroundColor(this.tokens.glass.fillSubtle)
        .fontColor(this.tokens.text.primary)
        .placeholderColor(this.tokens.text.hint)
        .margin({ top: 4 })
        .onChange((value: string) => { this.editAlias = value; })

      TextInput({ text: this.editRadius, placeholder: '识别半径（米）' })
        .width('100%')
        .height(36)
        .borderRadius(Design.RADIUS_FIELD)
        .backgroundColor(this.tokens.glass.fillSubtle)
        .fontColor(this.tokens.text.primary)
        .placeholderColor(this.tokens.text.hint)
        .type(InputType.Number)
        .margin({ top: 4 })
        .onChange((value: string) => { this.editRadius = value; })

      Row() {
        Button('保存')
          .height(36)
          .borderRadius(Design.RADIUS_BUTTON)
          .backgroundColor(this.tokens.accent.base)
          .fontColor(this.tokens.text.onAccent)
          .fontSize(14)
          .onClick(() => {
            this.places = this.placeStore.rename(this.places, place.id, this.editName);
            this.places = this.placeStore.updateAlias(this.places, place.id, this.editAlias);
            this.places = this.placeStore.updateRadius(this.places, place.id, Number(this.editRadius) || 100);
            this.placeStore.save(this.places);
            this.editingId = '';
          })

        Button('取消')
          .height(36)
          .borderRadius(Design.RADIUS_BUTTON)
          .backgroundColor(this.tokens.glass.fillSubtle)
          .fontColor(this.tokens.text.secondary)
          .fontSize(14)
          .margin({ left: 4 })
          .onClick(() => { this.editingId = ''; })
      }
      .margin({ top: 4 })
    }
    .width('100%')
    .padding(12)
  }
}