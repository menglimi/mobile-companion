import { Network, normalizeUrl, ApiError } from './Network';
import { EndpointPolicy } from './EndpointPolicy';
import { GatewayResult, GatewaySession, GatewayBinding, PairResult, EndpointValidation, endpointValid,
         normalizeBaseUrl, generateClientId } from './Models';

const LEGACY_PATH: string = '/astrbot_plugin_reality_companion/mobile';
const DEFAULT_READ_TIMEOUT_MS: number = 15000;
const ROOM_CREATE_READ_TIMEOUT_MS: number = 90000;
const REPAIR_MIN_INTERVAL_MS: number = 10000;

export class GatewayClient {
  private static lastRepairAt: number = 0;

  static normalizeBaseUrl(value: string): string {
    let base: string = normalizeUrl(value);
    ['/health', '/pair', '/status', '/session/close'].forEach((suffix: string): void => {
      if (base.endsWith(suffix)) {
        base = base.substring(0, base.length - suffix.length).replace(/\/+$/, '');
      }
    });
    if (base.endsWith(LEGACY_PATH)) {
      base = base.substring(0, base.length - LEGACY_PATH.length).replace(/\/+$/, '');
    }
    return base;
  }

  static async health(base: string): Promise<GatewayResult> {
    try {
      const normalized: string = GatewayClient.normalizeBaseUrl(base);
      const validation: EndpointValidation = EndpointPolicy.validateGatewayBaseUrl(normalized, true);
      if (!endpointValid(validation)) {
        return { success: false, statusCode: 0, body: null, message: validation.message } as GatewayResult;
      }
      const body: Record<string, Object> = await new Network().json(
        `${normalized}/health`, undefined, '', true
      );
      const data: Record<string, Object> = (body['data'] as Record<string, Object>) || {};
      if (String(data['service'] || '') !== 'reality_companion_mobile') {
        return { success: false, statusCode: 200, body, message: '该地址不是 Reality Companion 移动网关' } as GatewayResult;
      }
      return {
        success: true, statusCode: 200, body,
        message: `移动网关可达 · API ${String(data['api_version'] || '')}`
      } as GatewayResult;
    } catch (error) {
      return GatewayClient.errorResult(error);
    }
  }

  static async pair(base: string, pairingToken: string, requestedUserId: string,
                    deviceName: string): Promise<PairResult> {
    const normalized: string = GatewayClient.normalizeBaseUrl(base);
    if (pairingToken.trim() === '') {
      return { success: false, statusCode: 0, body: null, message: '请填写配对令牌' } as PairResult;
    }
    try {
      const payload: string = JSON.stringify({
        user_id: requestedUserId.trim(),
        device_name: deviceName
      });
      let body: Record<string, Object>;
      try {
        body = await new Network().json(`${normalized}/pair`, payload, pairingToken.trim(), true);
      } catch (error) {
        if (GatewayClient.statusCodeOf(error) !== 404) throw new Error(String(error));
        body = await new Network().json(`${normalized}${LEGACY_PATH}/pair`, payload, pairingToken.trim(), true);
      }
      const data: Record<string, Object> = (body['data'] as Record<string, Object>) || {};
      const sessionToken: string = String(data['session_token'] || '').trim();
      const pairedUserId: string = String(data['user_id'] || '').trim();
      if (sessionToken === '' || pairedUserId === '') {
        return { success: false, statusCode: 502, body, message: '配对响应缺少会话令牌或用户 ID' } as PairResult;
      }
      if (requestedUserId.trim() !== '' && requestedUserId.trim() !== pairedUserId) {
        return { success: false, statusCode: 502, body, message: '返回的绑定用户与填写的用户 ID 不一致' } as PairResult;
      }
      const result: PairResult = {
        success: true, statusCode: 200, body,
        message: '配对成功',
        session: { baseUrl: normalized, userId: pairedUserId, sessionToken } as GatewaySession
      };
      return result;
    } catch (error) {
      return GatewayClient.errorResult(error);
    }
  }

  static async status(session: GatewaySession): Promise<GatewayResult> {
    return GatewayClient.authenticated(session, '/status', undefined);
  }

  static async fetchPersona(session: GatewaySession): Promise<GatewayResult> {
    return GatewayClient.authenticated(session, '/persona', undefined);
  }

  static async savePersona(session: GatewaySession, botName: string): Promise<GatewayResult> {
    return GatewayClient.authenticated(session, '/persona', JSON.stringify({ bot_name: botName.trim().slice(0, 12) }));
  }

  static async createRoom(session: GatewaySession, mode: string): Promise<GatewayResult> {
    const payload: string = JSON.stringify({ mode, client: 'harmony_native' });
    return GatewayClient.authenticated(session, '/room/create', payload, ROOM_CREATE_READ_TIMEOUT_MS);
  }

  static async createGameRoom(session: GatewaySession, gameType: string): Promise<GatewayResult> {
    return GatewayClient.authenticated(session, '/game/room/create', JSON.stringify({ game_type: gameType }),
      ROOM_CREATE_READ_TIMEOUT_MS);
  }

  static async prepareRooms(session: GatewaySession): Promise<GatewayResult> {
    return GatewayClient.authenticated(session, '/room/prepare', '{}');
  }

  static async uploadLocation(session: GatewaySession, latitude: number, longitude: number,
                               accuracyMeters: number, altitudeMeters: number | null,
                               speedMps: number, bearing: number, capturedAtMillis: number,
                               label: string): Promise<GatewayResult> {
    const payload: Record<string, Object> = {};
    payload['latitude'] = latitude;
    payload['longitude'] = longitude;
    payload['accuracy_m'] = accuracyMeters;
    payload['speed_mps'] = speedMps;
    payload['bearing'] = bearing;
    payload['captured_at'] = capturedAtMillis;
    payload['label'] = label;
    if (altitudeMeters !== null) payload['altitude_m'] = altitudeMeters;
    return GatewayClient.authenticated(session, '/location', JSON.stringify(payload));
  }

  static async revokeLocation(session: GatewaySession): Promise<GatewayResult> {
    return GatewayClient.authenticated(session, '/location/revoke', '{}');
  }

  static async heartbeatLocation(session: GatewaySession): Promise<GatewayResult> {
    return GatewayClient.authenticated(session, '/location/heartbeat', '{}');
  }

  static async reportDeviceStatus(session: GatewaySession, appState: string,
                                    batteryPercent: number | null, charging: boolean,
                                    deviceName: string, platform: string,
                                    capturedAtMillis: number): Promise<GatewayResult> {
    const payload: Record<string, Object> = {};
    payload['app_state'] = appState.trim().toLowerCase();
    payload['charging'] = charging;
    payload['device_name'] = deviceName.trim().slice(0, 120);
    payload['platform'] = platform.trim().toLowerCase().slice(0, 24);
    payload['captured_at'] = capturedAtMillis;
    if (batteryPercent !== null) payload['battery_percent'] = batteryPercent;
    return GatewayClient.authenticated(session, '/device/status', JSON.stringify(payload));
  }

  static async closeSession(session: GatewaySession): Promise<GatewayResult> {
    try {
      const body: Record<string, Object> = await new Network().json(
        `${session.baseUrl}/session/close`, '{}', session.sessionToken, true
      );
      return { success: true, statusCode: 200, body, message: '已断开连接' } as GatewayResult;
    } catch (error) {
      if (GatewayClient.statusCodeOf(error) !== 404) {
        return GatewayClient.errorResult(error);
      }
      try {
        const body: Record<string, Object> = await new Network().json(
          `${session.baseUrl}${LEGACY_PATH}/session/close`, '{}', session.sessionToken, true
        );
        return { success: true, statusCode: 200, body, message: '已断开连接' } as GatewayResult;
      } catch (error2) {
        return GatewayClient.errorResult(error2);
      }
    }
  }

  static async repairSession(baseUrl: string, pairingToken: string,
                              userId: string): Promise<GatewaySession | null> {
    const now: number = Date.now();
    if (now - GatewayClient.lastRepairAt < REPAIR_MIN_INTERVAL_MS) return null;
    GatewayClient.lastRepairAt = now;
    const result: PairResult = await GatewayClient.pair(baseUrl, pairingToken, userId, '手机陪伴终端 HarmonyOS');
    if (!result.success) return null;
    const session: GatewaySession | undefined = result.session;
    return session || null;
  }

  private static async authenticated(session: GatewaySession, path: string,
                                      body: string | undefined,
                                      timeoutMs: number = DEFAULT_READ_TIMEOUT_MS): Promise<GatewayResult> {
    try {
      const data: Record<string, Object> = await new Network().json(
        `${session.baseUrl}${path}`, body, session.sessionToken, true
      );
      return { success: true, statusCode: 200, body: data, message: String(data['message'] || '') } as GatewayResult;
    } catch (error) {
      if (GatewayClient.statusCodeOf(error) !== 404) {
        return GatewayClient.errorResult(error);
      }
      try {
        const data: Record<string, Object> = await new Network().json(
          `${session.baseUrl}${LEGACY_PATH}${path}`, body, session.sessionToken, true
        );
        return { success: true, statusCode: 200, body: data, message: String(data['message'] || '') } as GatewayResult;
      } catch (error2) {
        return GatewayClient.errorResult(error2);
      }
    }
  }

  private static statusCodeOf(error: Object): number {
    const value: Record<string, Object> = error as Record<string, Object>;
    return value['statusCode'] ? Number(value['statusCode']) : 0;
  }

  private static errorResult(error: Object): GatewayResult {
    if (error instanceof ApiError) {
      return { success: false, statusCode: error.statusCode, body: null, message: error.message } as GatewayResult;
    }
    if (error instanceof Error) {
      return { success: false, statusCode: 0, body: null, message: error.message } as GatewayResult;
    }
    const value: Record<string, Object> = error as Record<string, Object>;
    return {
      success: false, statusCode: 0, body: null,
      message: value['message'] ? String(value['message']) : '网络请求失败'
    } as GatewayResult;
  }
}