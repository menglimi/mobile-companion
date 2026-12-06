import { ThemeTokens, ThemeMode, ThemeBackground, ThemeText, ThemeGlass, ThemeAccent,
         ThemeStatus, ThemeCanvas, STYLE_KEYS, STYLE_LABELS, LIGHT_CAPABLE,
         withAlpha, mixColors, lightenColor, clamp } from '../services/Models';

export class ThemeSettings {
  static supportsLightMode(style: string): boolean {
    return LIGHT_CAPABLE.includes(style);
  }

  static effectiveMode(style: string, mode: ThemeMode): ThemeMode {
    if (mode === 'light' && !ThemeSettings.supportsLightMode(style)) return 'dark';
    return mode;
  }

  static tokensOf(style: string, mode: ThemeMode): ThemeTokens {
    const resolved: ThemeMode = ThemeSettings.effectiveMode(style, mode);
    if (resolved === 'light') {
      return LIGHT_PALETTES[style] || LIGHT_PALETTES['aurora'];
    }
    return DARK_PALETTES[style] || DARK_PALETTES['aurora'];
  }

  static surfaceTint(tokens: ThemeTokens, glassStrength: number): string {
    if (tokens.isLight) {
      const alpha: number = clamp(72 + (glassStrength - 28) * 26 / 54, 72, 98);
      return withAlpha(tokens.glass.fillRgb, alpha);
    }
    return withAlpha(tokens.accent.base, glassStrength);
  }

  static strongSurfaceTint(tokens: ThemeTokens, glassStrength: number): string {
    const base: string = tokens.glass.fillStrong;
    const scale: number = 0.60 + (glassStrength - 28) * 0.40 / 54;
    const rgb: [number, number, number] = hexToRgb(base);
    const r: number = rgb[0];
    const g: number = rgb[1];
    const b: number = rgb[2];
    const alpha: number = clamp(Math.round(alphaOf(base) * scale), 0, 255);
    return withAlpha(rgbToHex(r, g, b), alpha);
  }
}

// ---------------------------------------------------------------------------
// 辅助函数
// ---------------------------------------------------------------------------

function hexToRgb(hex: string): [number, number, number] {
  const clean: string = hex.replace('#', '');
  return [
    parseInt(clean.substring(0, 2), 16),
    parseInt(clean.substring(2, 4), 16),
    parseInt(clean.substring(4, 6), 16)
  ];
}

function rgbToHex(r: number, g: number, b: number): string {
  const toHex: (n: number) => string = (n: number): string => Math.round(n).toString(16).padStart(2, '0');
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`;
}

function alphaOf(hex: string): number {
  const clean: string = hex.replace('#', '');
  if (clean.length === 8) return parseInt(clean.substring(6, 8), 16);
  return 255;
}

// ---------------------------------------------------------------------------
// 深色底版
// ---------------------------------------------------------------------------

function darkTokens(bgStart: string, bgMiddle: string, bgEnd: string, accent: string): ThemeTokens {
  const muted: string = '#A3B5C1';
  return {
    isLight: false,
    background: {
      start: bgStart, middle: bgMiddle, end: bgEnd,
      sheen: withAlpha(accent, 28),
      scrim: withAlpha('#060C0E', 150)
    } as ThemeBackground,
    text: {
      primary: '#E8F4F7',
      secondary: muted,
      tertiary: withAlpha(muted, 200),
      disabled: withAlpha(muted, 110),
      hint: '#B2C7CB',
      onAccent: '#0C191D'
    } as ThemeText,
    glass: {
      fillRgb: accent,
      fillEnd: withAlpha('#B8CDDF', 36),
      fillStrong: withAlpha('#09161A', 168),
      fillSubtle: withAlpha('#DEFaf8', 34),
      stroke: withAlpha('#EAFFFC', 85),
      strokeStrong: withAlpha(accent, 210),
      strokeRgb: '#EAFFFC',
      overlayRgb: '#FFFFFF',
      highlight: withAlpha('#FFFFFF', 72),
      thumb: '#EBF8F6',
      disabledFill: withAlpha('#8BA09D', 42),
      ripple: withAlpha('#FFFFFF', 58)
    } as ThemeGlass,
    accent: {
      base: accent,
      strong: accent,
      soft: withAlpha(accent, 46),
      gradientEnd: mixColors(accent, '#FFFFFF', 0.55)
    } as ThemeAccent,
    status: {
      okBg: withAlpha(accent, 40),
      okText: lightenColor(accent, 40),
      busyBg: withAlpha('#78BEE1', 46),
      busyText: '#B2E0F5',
      errorBg: withAlpha('#EB7882', 48),
      errorText: '#FFCDD1',
      neutralBg: withAlpha('#EFC45E', 44),
      neutralText: '#FFE09E'
    } as ThemeStatus,
    canvas: {
      grid: withAlpha(muted, 38),
      ring: withAlpha(accent, 80),
      sweep: accent,
      track: withAlpha(muted, 56),
      node: accent,
      plot: accent
    } as ThemeCanvas
  } as ThemeTokens;
}

// ---------------------------------------------------------------------------
// 浅色底版
// ---------------------------------------------------------------------------

function lightTokens(bgStart: string, bgMiddle: string, bgEnd: string,
                     accent: string, accentStrong: string,
                     textPrimary: string, textSecondary: string): ThemeTokens {
  const fillRgb: string = mixColors('#FFFFFF', bgMiddle, 0.25);
  return {
    isLight: true,
    background: {
      start: bgStart, middle: bgMiddle, end: bgEnd,
      sheen: withAlpha(accent, 26),
      scrim: withAlpha('#F6F8F7', 132)
    } as ThemeBackground,
    text: {
      primary: textPrimary,
      secondary: textSecondary,
      tertiary: withAlpha(textSecondary, 210),
      disabled: withAlpha(textSecondary, 105),
      hint: withAlpha(textSecondary, 155),
      onAccent: '#FFFFFF'
    } as ThemeText,
    glass: {
      fillRgb: fillRgb,
      fillEnd: withAlpha('#F4F8F6', 176),
      fillStrong: withAlpha('#FFFFFF', 212),
      fillSubtle: withAlpha('#FFFFFF', 120),
      stroke: withAlpha(textPrimary, 24),
      strokeStrong: withAlpha(accentStrong, 130),
      strokeRgb: textPrimary,
      overlayRgb: textPrimary,
      highlight: withAlpha('#FFFFFF', 200),
      thumb: '#FFFFFF',
      disabledFill: withAlpha(textSecondary, 34),
      ripple: withAlpha(accentStrong, 40)
    } as ThemeGlass,
    accent: {
      base: accent,
      strong: accentStrong,
      soft: withAlpha(accent, 36),
      gradientEnd: mixColors(accent, '#FFFFFF', 0.28)
    } as ThemeAccent,
    status: {
      okBg: withAlpha(accent, 34),
      okText: accentStrong,
      busyBg: withAlpha('#1C6E96', 34),
      busyText: '#1B5E82',
      errorBg: withAlpha('#BE4646', 32),
      errorText: '#B0303C',
      neutralBg: withAlpha('#B48228', 38),
      neutralText: '#8A5A10'
    } as ThemeStatus,
    canvas: {
      grid: withAlpha(textSecondary, 46),
      ring: withAlpha(accentStrong, 78),
      sweep: accent,
      track: withAlpha(textSecondary, 42),
      node: accentStrong,
      plot: accent
    } as ThemeCanvas
  } as ThemeTokens;
}

// ---------------------------------------------------------------------------
// 配色定义
// ---------------------------------------------------------------------------

const DARK_PALETTES: Record<string, ThemeTokens> = {
  'aurora': darkTokens('#0B1316', '#142F2A', '#282227', '#8BE3D1'),
  'ocean': darkTokens('#08131F', '#113045', '#1E2443', '#77CAF5'),
  'rose': darkTokens('#1B0E19', '#3E1D34', '#2B233E', '#F5A6CB'),
  'sunset': darkTokens('#241316', '#5B2D2F', '#392B45', '#FFBF7E'),
  'forest': darkTokens('#0A1B16', '#143F2E', '#193138', '#9AE69F'),
  'lilac': darkTokens('#19162B', '#382A53', '#2A3A58', '#CBB7FF'),
  'silver': darkTokens('#171D23', '#38454F', '#26313C', '#C9DDE5')
};

const LIGHT_PALETTES: Record<string, ThemeTokens> = {
  'aurora': lightTokens('#F2F6F4', '#E4F0EC', '#EDEAF2', '#1E8C74', '#12705C', '#1E2A26', '#5E6E68'),
  'ocean': lightTokens('#F1F5F8', '#E2EDF4', '#E8EAF4', '#1C6A94', '#14577E', '#1C2834', '#5E6E7A'),
  'rose': lightTokens('#F8F2F5', '#F5E4EC', '#EBE6F2', '#B2567F', '#94466A', '#2E222A', '#72626C'),
  'forest': lightTokens('#F2F6F2', '#E3F0E6', '#E5EDEA', '#2E7D4F', '#1F643C', '#1C2A22', '#627066')
};