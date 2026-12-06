import { asset } from '@kit.AssetStoreKit';
import { util } from '@kit.ArkTS';

export class SecureTokenStore {
  private static readonly ALIAS_PREFIX: string = 'xingyuan.companion.token';

  private static bytes(value: string): Uint8Array {
    return util.TextEncoder.create('utf-8').encodeInto(value);
  }

  private static query(key: string): asset.AssetMap {
    const query: asset.AssetMap = new Map<asset.Tag, asset.Value>();
    query.set(asset.Tag.ALIAS, SecureTokenStore.bytes(`${SecureTokenStore.ALIAS_PREFIX}.${key}`));
    return query;
  }

  static async read(key: string = 'gateway'): Promise<string> {
    try {
      const query: asset.AssetMap = SecureTokenStore.query(key);
      query.set(asset.Tag.RETURN_TYPE, asset.ReturnType.ALL);
      const rows: asset.AssetMap[] = await asset.query(query);
      if (rows.length === 0) return '';
      const secret: asset.Value | undefined = rows[0].get(asset.Tag.SECRET);
      return secret instanceof Uint8Array ? util.TextDecoder.create('utf-8').decodeToString(secret) : '';
    } catch (error) {
      return '';
    }
  }

  static async write(value: string, key: string = 'gateway'): Promise<boolean> {
    if (value.trim() === '') return false;
    const attributes: asset.AssetMap = new Map<asset.Tag, asset.Value>();
    attributes.set(asset.Tag.ALIAS, SecureTokenStore.bytes(`${SecureTokenStore.ALIAS_PREFIX}.${key}`));
    attributes.set(asset.Tag.SECRET, SecureTokenStore.bytes(value.trim()));
    attributes.set(asset.Tag.ACCESSIBILITY, asset.Accessibility.DEVICE_FIRST_UNLOCKED);
    attributes.set(asset.Tag.REQUIRE_PASSWORD_SET, true);
    attributes.set(asset.Tag.AUTH_TYPE, asset.AuthType.NONE);
    try {
      const update: asset.AssetMap = new Map<asset.Tag, asset.Value>();
      update.set(asset.Tag.SECRET, SecureTokenStore.bytes(value));
      try {
        await asset.update(SecureTokenStore.query(key), update);
      } catch (error) {
        await asset.add(attributes);
      }
      return true;
    } catch (error) {
      return false;
    }
  }

  static async clear(key: string = 'gateway'): Promise<void> {
    try {
      await asset.remove(SecureTokenStore.query(key));
    } catch (error) {
      const code: number = Number((error as Record<string, Object>)['code'] || 0);
      if (code !== 24000002) throw new Error('系统安全存储暂不可用，请解锁设备后重试');
    }
  }
}