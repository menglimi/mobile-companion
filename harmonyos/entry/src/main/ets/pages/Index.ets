import { common } from '@kit.AbilityKit';
import { router } from '@kit.ArkUI';
import { GatewayClient } from '../services/GatewayClient';
import { SecureTokenStore } from '../services/SecureTokenStore';
import { LocalStore } from '../services/LocalStore';
import { CompanionProfile } from '../services/CompanionProfile';
import { PlaceStore } from '../services/PlaceStore';
import { EndpointPolicy } from '../services/EndpointPolicy';
import { ThemeSettings } from '../common/Theme';
import { Design } from '../common/Design';
import { GatewayResult, GatewaySession, GatewayBinding, PairResult, ThemeTokens, ThemeMode,
         LocalPrefs, PlaceEntry, GameCarouselItem, RoomInfo, STYLE_KEYS, STYLE_LABELS,
         LIGHT_CAPABLE, DEFAULT_COMPANION_NAME, clamp, generateClientId, dateText, timeText } from '../services/Models';

@Entry
@Component
struct Index {
  // 导航
  @State currentTab: number = 0;
  @State appeared: boolean = false;

  // 网关
  @State gatewayUrl: string = '';
  @State pairingToken: string = '';
  @State userId: string = '';
  @State gatewayMessage: string = '尚未连接移动网关';
  @State connected: boolean = false;
  @State pairing: boolean = false;
  @State checkingHealth: boolean = false;
  @State session: GatewaySession | null = null;

  // 陪伴形象
  @State companionName: string = DEFAULT_COMPANION_NAME;
  @State syncedCompanionName: string = '';
  @State localCompanionName: string = '';
  @State editingName: boolean = false;
  @State nameInput: string = '';

  // 房间
  @State roomCreating: boolean = false;
  @State roomMessage: string = '';
  @State lastRoomUrl: string = '';
  @State lastRoomMode: string = '';

  // 游戏
  @State gameCarouselIndex: number = 0;
  @State gameMessage: string = '';

  // 位置
  @State foregroundLocation: boolean = false;
  @State continuousLocation: boolean = false;
  @State locationMessage: string = '位置共享未开启';
  @State lastLatitude: number = 0;
  @State lastLongitude: number = 0;
  @State lastAccuracy: number = 0;
  @State lastLocationTime: number = 0;
  @State locationLabel: string = '';
  @State places: PlaceEntry[] = [];
  @State currentPlace: PlaceEntry | null = null;

  // 设置
  @State themeStyle: string = 'aurora';
  @State themeMode: ThemeMode = 'dark';
  @State glassStrength: number = 52;
  @State showThemePanel: boolean = false;
  @State screenWsUrl: string = '';
  @State screenToken: string = '';
  @State activityShare: boolean = false;
  @State activityPrivacy: boolean = true;
  @State botMuted: boolean = false;

  // 通用
  @State busy: boolean = false;
  @State clientId: string = '';

  private localStore: LocalStore = new LocalStore(this.getUIContext().getHostContext() as common.Context);
  private companionProfile: CompanionProfile = new CompanionProfile(this.getUIContext().getHostContext() as common.Context);
  private placeStore: PlaceStore = new PlaceStore(this.getUIContext().getHostContext() as common.Context);
  private savedPairing: string = '';

  aboutToAppear(): void {
    this.appeared = true;
    this.bootstrap();
  }

  private async bootstrap(): Promise<void> {
    try {
      const prefs: LocalPrefs = await this.localStore.load();
      this.gatewayUrl = prefs.baseUrl;
      this.userId = prefs.userId;
      this.clientId = prefs.clientId || generateClientId();
      this.themeStyle = prefs.themeStyle;
      this.themeMode = prefs.themeMode;
      this.glassStrength = prefs.glassStrength;
      this.localCompanionName = prefs.companionName;
      this.syncedCompanionName = prefs.syncedCompanionName;
      this.companionName = this.companionProfile.name(this.localCompanionName, this.syncedCompanionName);
      this.locationLabel = prefs.locationLabel;
      this.continuousLocation = prefs.continuousLocation;
      this.foregroundLocation = prefs.foregroundLocation;
      this.activityShare = prefs.activityShare;
      this.activityPrivacy = prefs.activityPrivacy;
      this.botMuted = prefs.botMuted;
      this.screenWsUrl = prefs.screenWsUrl;
      this.places = await this.placeStore.load();

      // 恢复配对
      const token: string = await SecureTokenStore.read('binding-v1');
      if (token && token !== '{}') {
        const binding: GatewayBinding = JSON.parse(token) as GatewayBinding;
        if (binding.session?.sessionToken && binding.session?.userId && binding.pairing) {
          this.session = binding.session;
          this.savedPairing = binding.pairing;
          this.gatewayUrl = binding.session.baseUrl;
          this.userId = binding.session.userId;
          this.connected = false;
          this.gatewayMessage = '已恢复配对，正在检测连接';
          this.checkConnection();
        }
      }
    } catch (error) {
      // 首次启动
    }
  }

  private async checkConnection(): Promise<void> {
    if (!this.session) return;
    this.checkingHealth = true;
    try {
      const result: GatewayResult = await GatewayClient.status(this.session);
      if (result.success) {
        this.connected = true;
        this.gatewayMessage = '移动网关在线';
      } else {
        this.connected = false;
        this.gatewayMessage = result.message || '连接失败';
        // 尝试自动重配对
        if (this.savedPairing && result.statusCode === 401) {
          await this.autoRepair();
        }
      }
    } catch (error) {
      this.connected = false;
      this.gatewayMessage = '无法连接服务器';
    }
    this.checkingHealth = false;
  }

  private async autoRepair(): Promise<void> {
    if (!this.session || !this.savedPairing) return;
    try {
      const repaired: GatewaySession | null = await GatewayClient.repairSession(
        this.session.baseUrl, this.savedPairing, this.session.userId
      );
      if (repaired) {
        this.session = repaired;
        this.connected = true;
        this.gatewayMessage = '已自动重新配对';
        await this.saveBinding();
      }
    } catch (error) {
      // 静默
    }
  }

  private async saveBinding(): Promise<void> {
    if (!this.session || !this.savedPairing) return;
    const binding: GatewayBinding = { session: this.session, pairing: this.savedPairing };
    await SecureTokenStore.write(JSON.stringify(binding), 'binding-v1');
  }

  private async doPair(): Promise<void> {
    if (this.gatewayUrl.trim() === '' || this.pairingToken.trim() === '') {
      this.gatewayMessage = '请填写网关地址和配对令牌';
      return;
    }
    this.pairing = true;
    this.gatewayMessage = '正在配对...';
    try {
      const result: GatewayResult = await GatewayClient.pair(
        this.gatewayUrl, this.pairingToken, this.userId, '手机陪伴终端 HarmonyOS'
      );
      if (result.success) {
        const session: GatewaySession | undefined =
          (result as PairResult).session;
        if (session) {
          this.session = session;
          this.savedPairing = this.pairingToken;
          this.userId = session.userId;
          this.connected = true;
          this.gatewayMessage = '配对成功';
          await this.saveBinding();
          await this.savePrefs();
        }
      } else {
        this.gatewayMessage = result.message || '配对失败';
      }
    } catch (error) {
      this.gatewayMessage = '配对失败：网络错误';
    }
    this.pairing = false;
  }

  private async doDisconnect(): Promise<void> {
    if (!this.session) return;
    this.busy = true;
    try {
      await GatewayClient.closeSession(this.session);
    } catch (error) {
      // 静默
    }
    this.session = null;
    this.connected = false;
    this.savedPairing = '';
    this.gatewayMessage = '已断开连接';
    await SecureTokenStore.clear('binding-v1');
    await SecureTokenStore.clear('pairing_token');
    await SecureTokenStore.clear('session_token');
    this.pairingToken = '';
    await this.savePrefs();
    this.busy = false;
  }

  private async savePrefs(): Promise<void> {
    const prefs: LocalPrefs = new LocalPrefs();
    prefs.baseUrl = this.gatewayUrl;
    prefs.userId = this.userId;
    prefs.clientId = this.clientId;
    prefs.themeStyle = this.themeStyle;
    prefs.themeMode = this.themeMode;
    prefs.glassStrength = this.glassStrength;
    prefs.companionName = this.localCompanionName;
    prefs.syncedCompanionName = this.syncedCompanionName;
    prefs.locationLabel = this.locationLabel;
    prefs.continuousLocation = this.continuousLocation;
    prefs.foregroundLocation = this.foregroundLocation;
    prefs.activityShare = this.activityShare;
    prefs.activityPrivacy = this.activityPrivacy;
    prefs.botMuted = this.botMuted;
    prefs.screenWsUrl = this.screenWsUrl;
    await this.localStore.save(prefs);
  }

  private async createRoom(mode: string): Promise<void> {
    if (!this.session) {
      this.roomMessage = '请先配对移动网关';
      return;
    }
    this.roomCreating = true;
    this.roomMessage = `正在创建${mode === 'call' ? '视频通话' : mode === 'watch' ? '一起看' :
      mode === 'read' ? '一起读' : '工作协同'}房间...`;
    try {
      const result: GatewayResult = await GatewayClient.createRoom(this.session, mode);
      if (result.success) {
        const data: Record<string, Object> = (result.body?.['data'] as Record<string, Object>) || {};
        const url: string = String(data['url'] || '');
        if (url) {
          this.lastRoomUrl = url;
          this.lastRoomMode = mode;
          this.roomMessage = '房间已创建';
          // 跳转到对应原生页面
          if (mode === 'call') {
            router.pushUrl({ url: 'pages/NativeCallPage', params: { roomUrl: url, sessionToken: this.session!.sessionToken } });
          } else if (mode === 'watch') {
            router.pushUrl({ url: 'pages/NativeWatchPage', params: { roomUrl: url, sessionToken: this.session!.sessionToken } });
          } else if (mode === 'read') {
            router.pushUrl({ url: 'pages/NativeReadPage', params: { roomUrl: url, sessionToken: this.session!.sessionToken } });
          }
        } else {
          this.roomMessage = '房间创建成功但未返回链接';
        }
      } else {
        this.roomMessage = result.message || '房间创建失败';
      }
    } catch (error) {
      this.roomMessage = '房间创建失败：网络错误';
    }
    this.roomCreating = false;
  }

  private get tokens(): ThemeTokens {
    return ThemeSettings.tokensOf(this.themeStyle, this.themeMode);
  }

  private get isLight(): boolean {
    return this.tokens.isLight;
  }

  // ===========================================================================
  // 构建
  // ===========================================================================

  build() {
    Column() {
      // 内容区域
      Stack() {
        if (this.currentTab === 0) {
          this.companionPage()
        } else if (this.currentTab === 1) {
          this.togetherPage()
        } else if (this.currentTab === 2) {
          this.gamePage()
        } else if (this.currentTab === 3) {
          this.locationPage()
        } else {
          this.settingsPage()
        }
      }
      .width('100%')
      .layoutWeight(1)

      // 底部导航岛
      this.navigationIsland()
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.tokens.background.start)
  }

  // ---------------------------------------------------------------------------
  // 导航岛
  // ---------------------------------------------------------------------------

  @Builder
  navigationIsland() {
    Row() {
      ForEach(['陪伴', '一起', '游戏', '位置', '设置'], (label: string, index: number) => {
        Column() {
          Text(label)
            .fontSize(12)
            .fontColor(this.currentTab === index ? this.tokens.accent.base : this.tokens.text.tertiary)
            .fontWeight(this.currentTab === index ? 600 : 400)
        }
        .width(48)
        .height(36)
        .justifyContent(FlexAlign.Center)
        .borderRadius(Design.RADIUS_BUTTON)
        .backgroundColor(this.currentTab === index ? this.tokens.accent.soft : Color.Transparent)
        .onClick(() => {
          this.currentTab = index;
        })
      }, (label: string, index: number) => `${label}_${index}`)
    }
    .width('90%')
    .height(52)
    .justifyContent(FlexAlign.SpaceAround)
    .alignItems(VerticalAlign.Center)
    .borderRadius(Design.RADIUS_ISLAND)
    .backgroundColor(this.tokens.glass.fillStrong)
    .border({ width: 1, color: this.tokens.glass.stroke, style: BorderStyle.Solid })
    .shadow({ radius: 12, color: '#00000030', offsetY: 4 })
    .margin({ bottom: 12 })
  }

  // ---------------------------------------------------------------------------
  // 陪伴页
  // ---------------------------------------------------------------------------

  @Builder
  companionPage() {
    Scroll() {
      Column() {
        // Hero 区域
        Column() {
          // 陪伴头像
          Circle({ width: 80, height: 80 })
            .fill(this.tokens.accent.base)
            .margin({ top: 40 })

          Text(this.companionName)
            .fontSize(24)
            .fontColor(this.tokens.text.primary)
            .fontWeight(600)
            .margin({ top: 16 })

          // 连接状态
          Row() {
            Circle({ width: 8, height: 8 })
              .fill(this.connected ? this.tokens.status.okText : this.tokens.status.errorText)
              .margin({ right: 6 })
            Text(this.connected ? '已连接' : '未连接')
              .fontSize(14)
              .fontColor(this.connected ? this.tokens.status.okText : this.tokens.status.errorText)
          }
          .margin({ top: 8 })

          Text(this.gatewayMessage)
            .fontSize(13)
            .fontColor(this.tokens.text.secondary)
            .margin({ top: 4 })
            .textAlign(TextAlign.Center)
        }
        .width('100%')
        .justifyContent(FlexAlign.Center)
        .alignItems(HorizontalAlign.Center)

        // 配对区域（未配对时显示）
        if (!this.connected) {
          Column() {
            Text('配对移动网关')
              .fontSize(18)
              .fontColor(this.tokens.text.primary)
              .fontWeight(600)
              .margin({ bottom: 16 })

            TextInput({ placeholder: 'http://电脑组网IP:6322', text: this.gatewayUrl })
              .width('100%')
              .height(44)
              .borderRadius(Design.RADIUS_FIELD)
              .backgroundColor(this.tokens.glass.fillSubtle)
              .fontColor(this.tokens.text.primary)
              .placeholderColor(this.tokens.text.hint)
              .onChange((value: string) => { this.gatewayUrl = value; })

            TextInput({ placeholder: '配对令牌', text: this.pairingToken })
              .width('100%')
              .height(44)
              .borderRadius(Design.RADIUS_FIELD)
              .backgroundColor(this.tokens.glass.fillSubtle)
              .fontColor(this.tokens.text.primary)
              .placeholderColor(this.tokens.text.hint)
              .type(InputType.Password)
              .margin({ top: 8 })
              .onChange((value: string) => { this.pairingToken = value; })

            TextInput({ placeholder: '用户 ID（可留空）', text: this.userId })
              .width('100%')
              .height(44)
              .borderRadius(Design.RADIUS_FIELD)
              .backgroundColor(this.tokens.glass.fillSubtle)
              .fontColor(this.tokens.text.primary)
              .placeholderColor(this.tokens.text.hint)
              .margin({ top: 8 })
              .onChange((value: string) => { this.userId = value; })

            Button(this.pairing ? '配对中...' : '配对')
              .width('100%')
              .height(44)
              .borderRadius(Design.RADIUS_BUTTON)
              .backgroundColor(this.tokens.accent.base)
              .fontColor(this.tokens.text.onAccent)
              .fontSize(16)
              .fontWeight(600)
              .margin({ top: 16 })
              .enabled(!this.pairing)
              .onClick(() => { this.doPair(); })
          }
          .width('90%')
          .padding(20)
          .borderRadius(Design.RADIUS_CARD)
          .backgroundColor(this.tokens.glass.fillStrong)
          .border({ width: 1, color: this.tokens.glass.stroke })
          .margin({ top: 24 })
        }

        // 已配对时显示操作
        if (this.connected) {
          Column() {
            // 称呼编辑
            Row() {
              Text('称呼')
                .fontSize(16)
                .fontColor(this.tokens.text.primary)
              Text(this.companionName)
                .fontSize(16)
                .fontColor(this.tokens.accent.base)
                .margin({ left: 8 })
            }
            .width('100%')
            .justifyContent(FlexAlign.SpaceBetween)

            if (this.editingName) {
              Row() {
                TextInput({ text: this.nameInput })
                  .width('60%')
                  .height(40)
                  .borderRadius(Design.RADIUS_FIELD)
                  .backgroundColor(this.tokens.glass.fillSubtle)
                  .fontColor(this.tokens.text.primary)
                  .onChange((value: string) => { this.nameInput = value; })

                Button('保存')
                  .height(40)
                  .borderRadius(Design.RADIUS_BUTTON)
                  .backgroundColor(this.tokens.accent.base)
                  .fontColor(this.tokens.text.onAccent)
                  .fontSize(14)
                  .margin({ left: 8 })
                  .onClick(() => {
                    this.localCompanionName = this.nameInput.trim().slice(0, 12);
                    this.companionName = this.companionProfile.name(this.localCompanionName, this.syncedCompanionName);
                    this.editingName = false;
                    this.savePrefs();
                  })

                Button('取消')
                  .height(40)
                  .borderRadius(Design.RADIUS_BUTTON)
                  .backgroundColor(this.tokens.glass.fillSubtle)
                  .fontColor(this.tokens.text.secondary)
                  .fontSize(14)
                  .margin({ left: 4 })
                  .onClick(() => { this.editingName = false; })
              }
              .width('100%')
              .margin({ top: 8 })
            } else {
              Button('修改称呼')
                .height(36)
                .borderRadius(Design.RADIUS_BUTTON)
                .backgroundColor(this.tokens.glass.fillSubtle)
                .fontColor(this.tokens.text.secondary)
                .fontSize(14)
                .margin({ top: 8 })
                .onClick(() => {
                  this.nameInput = this.localCompanionName;
                  this.editingName = true;
                })
            }

            // 断开按钮
            Button('断开配对并清除数据')
              .width('100%')
              .height(44)
              .borderRadius(Design.RADIUS_BUTTON)
              .backgroundColor(this.tokens.status.errorBg)
              .fontColor(this.tokens.status.errorText)
              .fontSize(14)
              .margin({ top: 16 })
              .onClick(() => { this.doDisconnect(); })
          }
          .width('90%')
          .padding(20)
          .borderRadius(Design.RADIUS_CARD)
          .backgroundColor(this.tokens.glass.fillStrong)
          .border({ width: 1, color: this.tokens.glass.stroke })
          .margin({ top: 24 })
        }
      }
      .width('100%')
    }
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Off)
  }

  // ---------------------------------------------------------------------------
  // 一起页
  // ---------------------------------------------------------------------------

  @Builder
  togetherPage() {
    Scroll() {
      Column() {
        Text('一起')
          .fontSize(24)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .margin({ top: 40, bottom: 24 })

        if (!this.connected) {
          Column() {
            Text('请先在陪伴页配对移动网关')
              .fontSize(16)
              .fontColor(this.tokens.text.secondary)
              .textAlign(TextAlign.Center)
          }
          .width('90%')
          .padding(40)
          .borderRadius(Design.RADIUS_CARD)
          .backgroundColor(this.tokens.glass.fillStrong)
          .border({ width: 1, color: this.tokens.glass.stroke })
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
        } else {
          // 创建房间按钮
          Column() {
            this.roomAction('视频通话', 'call', '与 Bot 进行原生视频通话')
            this.roomAction('一起看', 'watch', '同步观看视频，支持 B 站链接')
            this.roomAction('一起读', 'read', '共读小说，划词提问')
            this.roomAction('工作协同', 'work', 'WebView 协同工作页面')
          }
          .width('90%')
          .padding(16)
          .borderRadius(Design.RADIUS_CARD)
          .backgroundColor(this.tokens.glass.fillStrong)
          .border({ width: 1, color: this.tokens.glass.stroke })

          if (this.roomMessage) {
            Text(this.roomMessage)
              .fontSize(14)
              .fontColor(this.tokens.text.secondary)
              .margin({ top: 12 })
              .textAlign(TextAlign.Center)
          }
        }
      }
      .width('100%')
      .alignItems(HorizontalAlign.Center)
    }
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Off)
  }

  @Builder
  roomAction(label: string, mode: string, description: string) {
    Row() {
      Column() {
        Text(label)
          .fontSize(16)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
        Text(description)
          .fontSize(13)
          .fontColor(this.tokens.text.secondary)
          .margin({ top: 4 })
      }
      .layoutWeight(1)

      Button(this.roomCreating && this.lastRoomMode === mode ? '创建中...' : '进入')
        .height(36)
        .borderRadius(Design.RADIUS_BUTTON)
        .backgroundColor(this.tokens.accent.base)
        .fontColor(this.tokens.text.onAccent)
        .fontSize(14)
        .enabled(!this.roomCreating)
        .onClick(() => { this.createRoom(mode); })
    }
    .width('100%')
    .height(64)
    .padding({ left: 16, right: 16 })
    .borderRadius(Design.RADIUS_FIELD)
    .margin({ top: 8 })
  }

  // ---------------------------------------------------------------------------
  // 游戏页
  // ---------------------------------------------------------------------------

  @Builder
  gamePage() {
    Scroll() {
      Column() {
        Text('游戏')
          .fontSize(24)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .margin({ top: 40, bottom: 24 })

        if (!this.connected) {
          Column() {
            Text('请先在陪伴页配对移动网关')
              .fontSize(16)
              .fontColor(this.tokens.text.secondary)
              .textAlign(TextAlign.Center)
          }
          .width('90%')
          .padding(40)
          .borderRadius(Design.RADIUS_CARD)
          .backgroundColor(this.tokens.glass.fillStrong)
          .border({ width: 1, color: this.tokens.glass.stroke })
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
        } else {
          // 游戏卡牌轮播
          Column() {
            ForEach([
              { type: 'chess', label: '五子棋', description: '与 Bot 对弈五子棋', enabled: true },
              { type: 'gomoku', label: '围棋', description: '与 Bot 对弈围棋', enabled: false },
              { type: 'word', label: '词语接龙', description: '与 Bot 词语接龙', enabled: true }
            ] as GameCarouselItem[], (item: GameCarouselItem) => {
              Row() {
                Column() {
                  Text(item.label)
                    .fontSize(18)
                    .fontColor(this.tokens.text.primary)
                    .fontWeight(600)
                  Text(item.description)
                    .fontSize(13)
                    .fontColor(this.tokens.text.secondary)
                    .margin({ top: 4 })
                }
                .layoutWeight(1)

                Button(item.enabled ? '开始' : '即将上线')
                  .height(36)
                  .borderRadius(Design.RADIUS_BUTTON)
                  .backgroundColor(item.enabled ? this.tokens.accent.base : this.tokens.glass.disabledFill)
                  .fontColor(item.enabled ? this.tokens.text.onAccent : this.tokens.text.disabled)
                  .fontSize(14)
                  .enabled(item.enabled)
                  .onClick(() => {
                    if (item.enabled) {
                      this.createGameRoom(item.type);
                    }
                  })
              }
              .width('100%')
              .height(72)
              .padding(16)
              .borderRadius(Design.RADIUS_FIELD)
              .margin({ top: 8 })
            }, (item: GameCarouselItem) => item.type)
          }
          .width('90%')
          .padding(16)
          .borderRadius(Design.RADIUS_CARD)
          .backgroundColor(this.tokens.glass.fillStrong)
          .border({ width: 1, color: this.tokens.glass.stroke })

          if (this.gameMessage) {
            Text(this.gameMessage)
              .fontSize(14)
              .fontColor(this.tokens.text.secondary)
              .margin({ top: 12 })
              .textAlign(TextAlign.Center)
          }
        }
      }
      .width('100%')
      .alignItems(HorizontalAlign.Center)
    }
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Off)
  }

  private async createGameRoom(gameType: string): Promise<void> {
    if (!this.session) {
      this.gameMessage = '请先配对移动网关';
      return;
    }
    this.gameMessage = '正在创建游戏房间...';
    try {
      const result: GatewayResult = await GatewayClient.createGameRoom(this.session, gameType);
      if (result.success) {
        const data: Record<string, Object> = (result.body?.['data'] as Record<string, Object>) || {};
        const url: string = String(data['url'] || '');
        if (url) {
          this.gameMessage = '游戏房间已创建';
          // 游戏房间使用 WebView，通过 RoomActivity 等效页面打开
          // 当前简化为提示
        } else {
          this.gameMessage = '游戏房间创建成功但未返回链接';
        }
      } else {
        this.gameMessage = result.message || '游戏房间创建失败';
      }
    } catch (error) {
      this.gameMessage = '游戏房间创建失败：网络错误';
    }
  }

  // ---------------------------------------------------------------------------
  // 位置页
  // ---------------------------------------------------------------------------

  @Builder
  locationPage() {
    Scroll() {
      Column() {
        Text('位置')
          .fontSize(24)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .margin({ top: 40, bottom: 24 })

        // 位置共享开关
        Column() {
          Row() {
            Text('前台共享位置')
              .fontSize(16)
              .fontColor(this.tokens.text.primary)
            Toggle({ type: ToggleType.Switch, isOn: this.foregroundLocation })
              .onChange((isOn: boolean) => {
                this.foregroundLocation = isOn;
                if (!isOn && this.continuousLocation) {
                  this.continuousLocation = false;
                }
                this.savePrefs();
              })
              .selectedColor(this.tokens.accent.base)
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)

          Row() {
            Text('持续共享位置')
              .fontSize(16)
              .fontColor(this.tokens.text.primary)
            Toggle({ type: ToggleType.Switch, isOn: this.continuousLocation })
              .onChange((isOn: boolean) => {
                this.continuousLocation = isOn;
                if (isOn) {
                  this.foregroundLocation = true;
                }
                this.savePrefs();
              })
              .selectedColor(this.tokens.accent.base)
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)
          .margin({ top: 12 })

          Text(this.locationMessage)
            .fontSize(13)
            .fontColor(this.tokens.text.secondary)
            .margin({ top: 8 })
        }
        .width('90%')
        .padding(20)
        .borderRadius(Design.RADIUS_CARD)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })

        // 位置详情
        if (this.lastLatitude !== 0) {
          Column() {
            Row() {
              Text('纬度')
                .fontSize(14)
                .fontColor(this.tokens.text.secondary)
              Text(this.lastLatitude.toFixed(6))
                .fontSize(14)
                .fontColor(this.tokens.text.primary)
            }
            .width('100%')
            .justifyContent(FlexAlign.SpaceBetween)

            Row() {
              Text('经度')
                .fontSize(14)
                .fontColor(this.tokens.text.secondary)
              Text(this.lastLongitude.toFixed(6))
                .fontSize(14)
                .fontColor(this.tokens.text.primary)
            }
            .width('100%')
            .justifyContent(FlexAlign.SpaceBetween)
            .margin({ top: 4 })

            Row() {
              Text('精度')
                .fontSize(14)
                .fontColor(this.tokens.text.secondary)
              Text(`${this.lastAccuracy.toFixed(0)} m`)
                .fontSize(14)
                .fontColor(this.tokens.text.primary)
            }
            .width('100%')
            .justifyContent(FlexAlign.SpaceBetween)
            .margin({ top: 4 })

            Row() {
              Text('时间')
                .fontSize(14)
                .fontColor(this.tokens.text.secondary)
              Text(timeText(this.lastLocationTime))
                .fontSize(14)
                .fontColor(this.tokens.text.primary)
            }
            .width('100%')
            .justifyContent(FlexAlign.SpaceBetween)
            .margin({ top: 4 })

            if (this.currentPlace) {
              Row() {
                Text('地点')
                  .fontSize(14)
                  .fontColor(this.tokens.text.secondary)
                Text(this.currentPlace.name)
                  .fontSize(14)
                  .fontColor(this.tokens.accent.base)
              }
              .width('100%')
              .justifyContent(FlexAlign.SpaceBetween)
              .margin({ top: 4 })
            }
          }
          .width('90%')
          .padding(20)
          .borderRadius(Design.RADIUS_CARD)
          .backgroundColor(this.tokens.glass.fillStrong)
          .border({ width: 1, color: this.tokens.glass.stroke })
          .margin({ top: 12 })
        }

        // 地点标签
        if (this.places.length > 0) {
          Column() {
            Text('已标记地点')
              .fontSize(16)
              .fontColor(this.tokens.text.primary)
              .fontWeight(600)
              .margin({ bottom: 8 })

            ForEach(this.places, (place: PlaceEntry) => {
              Row() {
                Text(place.name)
                  .fontSize(14)
                  .fontColor(this.tokens.text.primary)
                Text(`${place.radius}m`)
                  .fontSize(12)
                  .fontColor(this.tokens.text.secondary)
                  .margin({ left: 8 })
              }
              .width('100%')
              .height(40)
              .padding({ left: 12, right: 12 })
              .borderRadius(Design.RADIUS_FIELD)
              .backgroundColor(this.tokens.glass.fillSubtle)
              .margin({ top: 4 })
            }, (place: PlaceEntry) => place.id)

            Button('管理地点')
              .height(36)
              .borderRadius(Design.RADIUS_BUTTON)
              .backgroundColor(this.tokens.glass.fillSubtle)
              .fontColor(this.tokens.text.secondary)
              .fontSize(14)
              .margin({ top: 8 })
              .onClick(() => {
                router.pushUrl({ url: 'pages/PlaceManagerPage' });
              })
          }
          .width('90%')
          .padding(20)
          .borderRadius(Design.RADIUS_CARD)
          .backgroundColor(this.tokens.glass.fillStrong)
          .border({ width: 1, color: this.tokens.glass.stroke })
          .margin({ top: 12 })
        }

        // 标记当前位置
        if (this.lastLatitude !== 0) {
          Button('标记当前位置为地点')
            .width('90%')
            .height(44)
            .borderRadius(Design.RADIUS_BUTTON)
            .backgroundColor(this.tokens.accent.base)
            .fontColor(this.tokens.text.onAccent)
            .fontSize(14)
            .margin({ top: 12 })
            .onClick(() => {
              this.places = this.placeStore.add(this.places, '新地点', this.lastLatitude, this.lastLongitude);
              this.placeStore.save(this.places);
            })
        }
      }
      .width('100%')
      .alignItems(HorizontalAlign.Center)
    }
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Off)
  }

  // ---------------------------------------------------------------------------
  // 设置页
  // ---------------------------------------------------------------------------

  @Builder
  settingsPage() {
    Scroll() {
      Column() {
        Text('设置')
          .fontSize(24)
          .fontColor(this.tokens.text.primary)
          .fontWeight(600)
          .margin({ top: 40, bottom: 24 })

        // 网关配置
        Column() {
          Text('移动网关')
            .fontSize(16)
            .fontColor(this.tokens.text.primary)
            .fontWeight(600)
            .margin({ bottom: 12 })

          TextInput({ placeholder: 'http://电脑组网IP:6322', text: this.gatewayUrl })
            .width('100%')
            .height(44)
            .borderRadius(Design.RADIUS_FIELD)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.primary)
            .placeholderColor(this.tokens.text.hint)
            .onChange((value: string) => { this.gatewayUrl = value; })

          TextInput({ placeholder: '配对令牌', text: this.pairingToken })
            .width('100%')
            .height(44)
            .borderRadius(Design.RADIUS_FIELD)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.primary)
            .placeholderColor(this.tokens.text.hint)
            .type(InputType.Password)
            .margin({ top: 8 })
            .onChange((value: string) => { this.pairingToken = value; })

          TextInput({ placeholder: '用户 ID', text: this.userId })
            .width('100%')
            .height(44)
            .borderRadius(Design.RADIUS_FIELD)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.primary)
            .placeholderColor(this.tokens.text.hint)
            .margin({ top: 8 })
            .onChange((value: string) => { this.userId = value; })
        }
        .width('90%')
        .padding(20)
        .borderRadius(Design.RADIUS_CARD)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })

        // 主题选择
        Column() {
          Text('主题')
            .fontSize(16)
            .fontColor(this.tokens.text.primary)
            .fontWeight(600)
            .margin({ bottom: 12 })

          // 风格色板
          Row() {
            ForEach(STYLE_KEYS, (style: string, index: number) => {
              Column() {
                Circle({ width: 32, height: 32 })
                  .fill(ThemeSettings.tokensOf(style, 'dark').accent.base)
                  .stroke(this.themeStyle === style ? this.tokens.text.primary : Color.Transparent)
                  .strokeWidth(2)
              }
              .onClick(() => {
                this.themeStyle = style;
                if (this.themeMode === 'light' && !LIGHT_CAPABLE.includes(style)) {
                  this.themeMode = 'dark';
                }
                this.savePrefs();
              })
            }, (style: string) => style)
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceAround)

          // 风格名称
          Text(STYLE_LABELS[STYLE_KEYS.indexOf(this.themeStyle)])
            .fontSize(14)
            .fontColor(this.tokens.text.secondary)
            .margin({ top: 8 })
            .textAlign(TextAlign.Center)

          // 明暗模式
          Row() {
            Text('深色')
              .fontSize(14)
              .fontColor(this.themeMode === 'dark' ? this.tokens.accent.base : this.tokens.text.secondary)
            Toggle({ type: ToggleType.Switch, isOn: this.themeMode === 'light' })
              .onChange((isOn: boolean) => {
                this.themeMode = isOn ? 'light' : 'dark';
                if (isOn && !LIGHT_CAPABLE.includes(this.themeStyle)) {
                  this.themeMode = 'dark';
                }
                this.savePrefs();
              })
              .selectedColor(this.tokens.accent.base)
            Text('浅色')
              .fontSize(14)
              .fontColor(this.themeMode === 'light' ? this.tokens.accent.base : this.tokens.text.secondary)
          }
          .width('100%')
          .justifyContent(FlexAlign.Center)
          .margin({ top: 12 })

          if (this.themeMode === 'light' && !LIGHT_CAPABLE.includes(this.themeStyle)) {
            Text('该主题暂只有深色')
              .fontSize(12)
              .fontColor(this.tokens.text.hint)
              .margin({ top: 4 })
          }

          // 玻璃质感强度
          Row() {
            Text('玻璃质感')
              .fontSize(14)
              .fontColor(this.tokens.text.secondary)
            Slider({ value: this.glassStrength, min: 28, max: 82, step: 1 })
              .width('60%')
              .trackColor(this.tokens.glass.fillSubtle)
              .selectedColor(this.tokens.accent.base)
              .onChange((value: number) => {
                this.glassStrength = Math.round(value);
                this.savePrefs();
              })
            Text(`${this.glassStrength}`)
              .fontSize(14)
              .fontColor(this.tokens.text.primary)
              .width(30)
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)
          .margin({ top: 12 })
        }
        .width('90%')
        .padding(20)
        .borderRadius(Design.RADIUS_CARD)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })
        .margin({ top: 12 })

        // Screen Companion
        Column() {
          Text('Screen Companion')
            .fontSize(16)
            .fontColor(this.tokens.text.primary)
            .fontWeight(600)
            .margin({ bottom: 12 })

          TextInput({ placeholder: 'ws://电脑组网地址:6315', text: this.screenWsUrl })
            .width('100%')
            .height(44)
            .borderRadius(Design.RADIUS_FIELD)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.primary)
            .placeholderColor(this.tokens.text.hint)
            .onChange((value: string) => { this.screenWsUrl = value; })

          TextInput({ placeholder: 'Screen Companion 令牌', text: this.screenToken })
            .width('100%')
            .height(44)
            .borderRadius(Design.RADIUS_FIELD)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.primary)
            .placeholderColor(this.tokens.text.hint)
            .type(InputType.Password)
            .margin({ top: 8 })
            .onChange((value: string) => { this.screenToken = value; })
        }
        .width('90%')
        .padding(20)
        .borderRadius(Design.RADIUS_CARD)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })
        .margin({ top: 12 })

        // 隐私
        Column() {
          Text('隐私')
            .fontSize(16)
            .fontColor(this.tokens.text.primary)
            .fontWeight(600)
            .margin({ bottom: 12 })

          Row() {
            Text('Bot 语音静音')
              .fontSize(14)
              .fontColor(this.tokens.text.primary)
            Toggle({ type: ToggleType.Switch, isOn: this.botMuted })
              .onChange((isOn: boolean) => {
                this.botMuted = isOn;
                this.savePrefs();
              })
              .selectedColor(this.tokens.accent.base)
          }
          .width('100%')
          .justifyContent(FlexAlign.SpaceBetween)

          Button('隐私与数据说明')
            .height(36)
            .borderRadius(Design.RADIUS_BUTTON)
            .backgroundColor(this.tokens.glass.fillSubtle)
            .fontColor(this.tokens.text.secondary)
            .fontSize(14)
            .margin({ top: 8 })
            .onClick(() => {
              router.pushUrl({ url: 'pages/PrivacyPage' });
            })
        }
        .width('90%')
        .padding(20)
        .borderRadius(Design.RADIUS_CARD)
        .backgroundColor(this.tokens.glass.fillStrong)
        .border({ width: 1, color: this.tokens.glass.stroke })
        .margin({ top: 12 })
      }
      .width('100%')
      .alignItems(HorizontalAlign.Center)
    }
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Off)
  }
}