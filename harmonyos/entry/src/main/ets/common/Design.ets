// 设计与动效 Token — 玻璃拟态进化的几何与节奏集中在这里

export class Design {
  // 表面圆角
  static readonly RADIUS_CARD: number = 20;
  static readonly RADIUS_BUTTON: number = 14;
  static readonly RADIUS_FIELD: number = 12;
  static readonly RADIUS_ISLAND: number = 28;
  static readonly RADIUS_SHEET: number = 26;

  // 动效时长（毫秒）
  static readonly DURATION_TAP: number = 90;
  static readonly DURATION_FAST: number = 160;
  static readonly DURATION_NORMAL: number = 240;
  static readonly DURATION_SLOW: number = 360;
  static readonly DURATION_SHEET: number = 300;
  static readonly DURATION_STAGGER: number = 40;

  // 环境动效周期（毫秒）
  static readonly PERIOD_BREATHING: number = 3600;
  static readonly PERIOD_BACKGROUND_DRIFT: number = 24000;

  // 位移幅度
  static readonly SHIFT_STAGGER: number = 14;
  static readonly SHIFT_PAGE_FRACTION: number = 0.10;

  // 玻璃效果设备级档位
  static readonly GLASS_FULL: string = 'full';
  static readonly GLASS_BALANCED: string = 'balanced';
  static readonly GLASS_LITE: string = 'lite';
}