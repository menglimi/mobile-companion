import { fileIo } from '@kit.CoreFileKit';
import { Context } from '@kit.AbilityKit';
import { LocalPrefs } from './Models';

const PREFS_FILE: string = 'companion_prefs.json';

export class LocalStore {
  private context: Context;

  constructor(context: Context) {
    this.context = context;
  }

  async load(): Promise<LocalPrefs> {
    try {
      const path: string = `${this.context.filesDir}/${PREFS_FILE}`;
      const content: string = fileIo.readTextSync(path);
      const data: Record<string, Object> = JSON.parse(content) as Record<string, Object>;
      const prefs: LocalPrefs = new LocalPrefs();
      prefs.baseUrl = String(data['baseUrl'] || '');
      prefs.userId = String(data['userId'] || '');
      prefs.clientId = String(data['clientId'] || '');
      prefs.screenWsUrl = String(data['screenWsUrl'] || '');
      prefs.themeStyle = String(data['themeStyle'] || 'aurora');
      prefs.themeMode = (data['themeMode'] as 'light' | 'dark') || 'dark';
      prefs.glassStrength = Number(data['glassStrength'] || 52);
      prefs.companionName = String(data['companionName'] || '');
      prefs.syncedCompanionName = String(data['syncedCompanionName'] || '');
      prefs.locationLabel = String(data['locationLabel'] || '');
      prefs.continuousLocation = Boolean(data['continuousLocation'] || false);
      prefs.foregroundLocation = Boolean(data['foregroundLocation'] || false);
      prefs.activityShare = Boolean(data['activityShare'] || false);
      prefs.activityPrivacy = Boolean(data['activityPrivacy'] || true);
      prefs.botMuted = Boolean(data['botMuted'] || false);
      return prefs;
    } catch (error) {
      return new LocalPrefs();
    }
  }

  async save(prefs: LocalPrefs): Promise<void> {
    try {
      const path: string = `${this.context.filesDir}/${PREFS_FILE}`;
      const content: string = JSON.stringify({
        baseUrl: prefs.baseUrl,
        userId: prefs.userId,
        clientId: prefs.clientId,
        screenWsUrl: prefs.screenWsUrl,
        themeStyle: prefs.themeStyle,
        themeMode: prefs.themeMode,
        glassStrength: prefs.glassStrength,
        companionName: prefs.companionName,
        syncedCompanionName: prefs.syncedCompanionName,
        locationLabel: prefs.locationLabel,
        continuousLocation: prefs.continuousLocation,
        foregroundLocation: prefs.foregroundLocation,
        activityShare: prefs.activityShare,
        activityPrivacy: prefs.activityPrivacy,
        botMuted: prefs.botMuted
      });
      const file: fileIo.File = fileIo.openSync(path, fileIo.OpenMode.CREATE | fileIo.OpenMode.WRITE_ONLY);
      fileIo.writeSync(file.fd, content);
      fileIo.closeSync(file);
    } catch (error) {
      // 静默失败：偏好丢失不影响核心功能
    }
  }
}