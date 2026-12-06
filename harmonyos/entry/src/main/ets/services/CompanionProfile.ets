import { fileIo } from '@kit.CoreFileKit';
import { Context } from '@kit.AbilityKit';
import { DEFAULT_COMPANION_NAME } from './Models';

const PROFILE_FILE: string = 'companion_profile.json';

interface ProfileData {
  name: string;
  syncedName: string;
  hasAvatar: boolean;
}

export class CompanionProfile {
  private context: Context;

  constructor(context: Context) {
    this.context = context;
  }

  name(localName: string, syncedName: string): string {
    if (syncedName.trim() !== '') return syncedName.trim().slice(0, 12);
    if (localName.trim() !== '') return localName.trim().slice(0, 12);
    return DEFAULT_COMPANION_NAME;
  }

  isCustomName(localName: string, syncedName: string): boolean {
    return this.name(localName, syncedName) !== DEFAULT_COMPANION_NAME;
  }

  hasLocalOverride(localName: string): boolean {
    return localName.trim() !== '';
  }

  avatarPath(): string {
    return `${this.context.filesDir}/companion_avatar.png`;
  }

  hasAvatar(): boolean {
    try {
      return fileIo.accessSync(this.avatarPath());
    } catch (error) {
      return false;
    }
  }

  clearAvatar(): void {
    try {
      fileIo.unlinkSync(this.avatarPath());
    } catch (error) {
      // 静默
    }
  }
}