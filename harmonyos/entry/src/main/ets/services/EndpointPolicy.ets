import { url } from '@kit.ArkTS';
import { EndpointValidation, endpointValid } from './Models';

const UNREACHABLE_ROOM_HOSTS: string[] = ['0.0.0.0', '127.0.0.1', 'localhost', '::1', '[::1]'];

function urlScheme(u: url.URL): string {
  // protocol 返回 "https:" 形式，去掉末尾冒号
  const p: string = u.protocol;
  return p.endsWith(':') ? p.substring(0, p.length - 1) : p;
}

function urlHostname(u: url.URL): string {
  return u.hostname;
}

function urlPort(u: url.URL): string {
  return u.port;
}

function urlPath(u: url.URL): string {
  return u.pathname;
}

function urlSearch(u: url.URL): string {
  return u.search;
}

function urlFragment(u: url.URL): string {
  return u.hash;
}

function urlUsername(u: url.URL): string {
  return u.username;
}

export class EndpointPolicy {
  static rewriteLoopbackRoomUrl(roomUrl: string, gatewayBaseUrl: string): string {
    const rawRoomUrl: string = roomUrl.trim();
    if (rawRoomUrl === '') return rawRoomUrl;
    try {
      const room: url.URL = url.URL.parseURL(rawRoomUrl);
      const roomHost: string = (urlHostname(room) || '').toLowerCase().replace(/\.+$/, '');
      if (!UNREACHABLE_ROOM_HOSTS.includes(roomHost)) return rawRoomUrl;
      const gateway: url.URL = url.URL.parseURL(gatewayBaseUrl.trim());
      const gatewayHost: string = (urlHostname(gateway) || '').toLowerCase().replace(/\.+$/, '');
      if (!['http', 'https'].includes(urlScheme(gateway)) || gatewayHost === '' ||
          UNREACHABLE_ROOM_HOSTS.includes(gatewayHost) || urlUsername(gateway)) {
        return rawRoomUrl;
      }
      return `${urlScheme(gateway)}//${urlHostname(gateway)}:${urlPort(gateway)}${urlPath(room)}${urlSearch(room)}`;
    } catch (error) {
      return rawRoomUrl;
    }
  }

  static validateGatewayBaseUrl(value: string, allowPrivateCleartext: boolean = true): EndpointValidation {
    return EndpointPolicy.validate(value, 'https', 'http', 'Reality Companion 移动网关', false, allowPrivateCleartext);
  }

  static validateScreenWebSocketUrl(value: string, allowPrivateCleartext: boolean = true): EndpointValidation {
    return EndpointPolicy.validate(value, 'wss', 'ws', 'Screen Companion', true, allowPrivateCleartext);
  }

  static validateRoomUrl(value: string, mode: string, allowPrivateCleartext: boolean): EndpointValidation {
    const raw: string = value.trim();
    if (raw === '') return { normalizedUrl: '', message: '房间链接为空' };
    let parsed: url.URL;
    try {
      parsed = url.URL.parseURL(raw);
    } catch (error) {
      return { normalizedUrl: '', message: '房间链接格式无效' };
    }
    const scheme: string = (urlScheme(parsed) || '').toLowerCase();
    if (!urlHostname(parsed) || urlUsername(parsed) || urlFragment(parsed) ||
        (scheme !== 'https' && scheme !== 'http')) {
      return { normalizedUrl: '', message: '房间链接格式无效' };
    }
    if (scheme === 'http') {
      if (mode === 'call') {
        return { normalizedUrl: '', message: '视频通话房间必须使用 HTTPS' };
      }
      if (!allowPrivateCleartext) {
        return { normalizedUrl: '', message: '正式安全版房间必须使用 HTTPS' };
      }
    }
    return { normalizedUrl: raw, message: '' };
  }

  private static validate(value: string, secureScheme: string, cleartextScheme: string,
                          label: string, allowPath: boolean, allowPrivateCleartext: boolean): EndpointValidation {
    const raw: string = value.trim().replace(/\/+$/, '');
    if (raw === '') return { normalizedUrl: '', message: `请填写 ${label} 地址` };
    let parsed: url.URL;
    try {
      parsed = url.URL.parseURL(raw);
    } catch (error) {
      return { normalizedUrl: '', message: `${label} 地址格式无效` };
    }
    const scheme: string = (urlScheme(parsed) || '').toLowerCase();
    if (scheme !== secureScheme && scheme !== cleartextScheme) {
      return { normalizedUrl: '', message: `${label} 地址仅支持 ${secureScheme}:// 或 ${cleartextScheme}://` };
    }
    const pathStr: string = urlPath(parsed);
    if (!urlHostname(parsed) || urlUsername(parsed) || urlSearch(parsed) || urlFragment(parsed) ||
        (!allowPath && pathStr !== '' && pathStr !== '/')) {
      return { normalizedUrl: '', message: `${label} 地址必须是完整服务地址，且不能包含账号、查询参数或片段` };
    }
    if (scheme === cleartextScheme && !allowPrivateCleartext) {
      return { normalizedUrl: '', message: `${label} 的正式安全版仅支持 ${secureScheme}://` };
    }
    return { normalizedUrl: raw, message: '' };
  }
}