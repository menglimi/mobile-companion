// ============================================================================
// 手机陪伴终端 — 数据模型与工具函数
// ============================================================================

export const DAY: number = 86400000;

// ---------------------------------------------------------------------------
// 网关
// ---------------------------------------------------------------------------

export interface GatewayResult {
  success: boolean;
  statusCode: number;
  body: Record<string, Object> | null;
  message: string;
}

export interface GatewaySession {
  baseUrl: string;
  userId: string;
  sessionToken: string;
}

export interface GatewayBinding {
  session: GatewaySession;
  pairing: string;
}

export interface PairResult extends GatewayResult {
  session?: GatewaySession;
}

// ---------------------------------------------------------------------------
// 端点验证
// ---------------------------------------------------------------------------

export interface EndpointValidation {
  normalizedUrl: string;
  message: string;
}

export function endpointValid(v: EndpointValidation): boolean {
  return v.normalizedUrl !== '' && v.message === '';
}

// ---------------------------------------------------------------------------
// 陪伴形象
// ---------------------------------------------------------------------------

export const DEFAULT_COMPANION_NAME: string = '星愿';
export const AVATAR_PX: number = 512;

// ---------------------------------------------------------------------------
// 主题
// ---------------------------------------------------------------------------

export type ThemeMode = 'light' | 'dark';

export interface ThemeTokens {
  isLight: boolean;
  background: ThemeBackground;
  text: ThemeText;
  glass: ThemeGlass;
  accent: ThemeAccent;
  status: ThemeStatus;
  canvas: ThemeCanvas;
}

export interface ThemeBackground {
  start: string;
  middle: string;
  end: string;
  sheen: string;
  scrim: string;
}

export interface ThemeText {
  primary: string;
  secondary: string;
  tertiary: string;
  disabled: string;
  hint: string;
  onAccent: string;
}

export interface ThemeGlass {
  fillRgb: string;
  fillEnd: string;
  fillStrong: string;
  fillSubtle: string;
  strokeRgb: string;
  overlayRgb: string;
  stroke: string;
  strokeStrong: string;
  highlight: string;
  thumb: string;
  disabledFill: string;
  ripple: string;
}

export interface ThemeAccent {
  base: string;
  strong: string;
  soft: string;
  gradientEnd: string;
}

export interface ThemeStatus {
  okBg: string;
  okText: string;
  busyBg: string;
  busyText: string;
  errorBg: string;
  errorText: string;
  neutralBg: string;
  neutralText: string;
}

export interface ThemeCanvas {
  grid: string;
  ring: string;
  sweep: string;
  track: string;
  node: string;
  plot: string;
}

export const STYLE_KEYS: string[] = ['aurora', 'ocean', 'rose', 'sunset', 'forest', 'lilac', 'silver'];
export const STYLE_LABELS: string[] = ['极光薄荷', '深海蓝', '暮色玫瑰', '日落珊瑚', '森林青绿', '雾紫丁香', '月光银灰'];
export const LIGHT_CAPABLE: string[] = ['aurora', 'ocean', 'rose', 'forest'];

// ---------------------------------------------------------------------------
// 位置
// ---------------------------------------------------------------------------

export interface LocationFix {
  latitude: number;
  longitude: number;
  accuracyMeters: number;
  altitudeMeters: number | null;
  speedMetersPerSecond: number;
  bearing: number;
  capturedAtMillis: number;
  source: string;
}

export interface PlaceEntry {
  id: string;
  name: string;
  alias: string;
  latitude: number;
  longitude: number;
  radius: number;
  parentId: string;
  createdAt: number;
}

export interface LocationTimelinePoint {
  latitude: number;
  longitude: number;
  capturedAtMillis: number;
  placeName: string;
}

// ---------------------------------------------------------------------------
// 房间
// ---------------------------------------------------------------------------

export interface RoomInfo {
  mode: string;
  url: string;
  token: string;
  createdAt: number;
}

export interface GameCarouselItem {
  type: string;
  label: string;
  description: string;
  enabled: boolean;
}

export interface GameSlot {
  scale: number;
  translateY: number;
  rotation: number;
  alpha: number;
}

// ---------------------------------------------------------------------------
// 通话
// ---------------------------------------------------------------------------

export interface CallMessage {
  type: string;
  text: string;
  timestamp: number;
  isBot: boolean;
}

export interface CallReconnectState {
  attempt: number;
  maxAttempts: number;
  nextDelayMs: number;
}

// ---------------------------------------------------------------------------
// 一起看
// ---------------------------------------------------------------------------

export interface WatchSyncState {
  playing: boolean;
  positionMs: number;
  durationMs: number;
  lastSyncAt: number;
}

// ---------------------------------------------------------------------------
// 一起读
// ---------------------------------------------------------------------------

export interface ReadConfig {
  fontSize: number;
  lineHeight: number;
  paperColor: string;
}

// ---------------------------------------------------------------------------
// 设备状态
// ---------------------------------------------------------------------------

export interface DeviceStatusPayload {
  app_state: string;
  battery_percent: number | null;
  charging: boolean;
  device_name: string;
  platform: string;
  captured_at: number;
}

// ---------------------------------------------------------------------------
// 本地偏好
// ---------------------------------------------------------------------------

export class LocalPrefs {
  baseUrl: string = '';
  userId: string = '';
  clientId: string = '';
  screenWsUrl: string = '';
  themeStyle: string = 'aurora';
  themeMode: ThemeMode = 'dark';
  glassStrength: number = 52;
  companionName: string = '';
  syncedCompanionName: string = '';
  locationLabel: string = '';
  continuousLocation: boolean = false;
  foregroundLocation: boolean = false;
  activityShare: boolean = false;
  activityPrivacy: boolean = true;
  botMuted: boolean = false;
}

// ---------------------------------------------------------------------------
// 工具函数
// ---------------------------------------------------------------------------

export function dateText(time: number = Date.now()): string {
  const d: Date = new Date(time);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

export function timeText(time: number = Date.now()): string {
  const d: Date = new Date(time);
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
}

export function normalizeBaseUrl(value: string): string {
  return value.trim().replace(/\/+$/, '');
}

export function withAlpha(hex: string, alpha: number): string {
  const a: string = Math.round(alpha).toString(16).padStart(2, '0');
  return `${hex}${a}`;
}

export function rgbToHex(r: number, g: number, b: number): string {
  const toHex: (n: number) => string = (n: number): string => Math.round(n).toString(16).padStart(2, '0');
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`;
}

export function hexToRgb(hex: string): [number, number, number] {
  const clean: string = hex.replace('#', '');
  const r: number = parseInt(clean.substring(0, 2), 16);
  const g: number = parseInt(clean.substring(2, 4), 16);
  const b: number = parseInt(clean.substring(4, 6), 16);
  return [r, g, b];
}

export function mixColors(from: string, to: string, ratio: number): string {
  const [fr, fg, fb]: [number, number, number] = hexToRgb(from);
  const [tr, tg, tb]: [number, number, number] = hexToRgb(to);
  return rgbToHex(
    fr * (1 - ratio) + tr * ratio,
    fg * (1 - ratio) + tg * ratio,
    fb * (1 - ratio) + tb * ratio
  );
}

export function lightenColor(hex: string, amount: number): string {
  const [r, g, b]: [number, number, number] = hexToRgb(hex);
  return rgbToHex(
    Math.min(255, r + amount),
    Math.min(255, g + amount),
    Math.min(255, b + amount)
  );
}

export function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}

export function generateClientId(): string {
  const chars: string = '0123456789abcdef';
  let id: string = 'harmony-';
  for (let i: number = 0; i < 8; i++) {
    id += chars[Math.floor(Math.random() * 16)];
  }
  return id;
}