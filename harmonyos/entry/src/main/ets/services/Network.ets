import { rcp } from '@kit.RemoteCommunicationKit';
import { url } from '@kit.ArkTS';
import { BusinessError } from '@kit.BasicServicesKit';

export class ApiError extends Error {
  statusCode: number = 0;
  constructor(statusCode: number, message: string) {
    super(message);
    this.statusCode = statusCode;
  }
}

export function normalizeUrl(value: string): string {
  const parsed: url.URL = url.URL.parseURL(value.trim());
  if (!['http:', 'https:'].includes(parsed.protocol) || !parsed.hostname ||
      parsed.username || parsed.password || parsed.search || parsed.hash) {
    throw new Error('请输入完整 HTTP(S) 地址，不含账号密码、查询参数或片段');
  }
  if (['0.0.0.0', '::', '[::]'].includes(parsed.hostname)) {
    throw new Error('请填写网关实际地址');
  }
  return parsed.toString().replace(/\/+$/, '');
}

export class Network {
  private active: rcp.Session | undefined = undefined;

  cancel(): void {
    this.active?.cancel();
  }

  async json(address: string, body: string | undefined, token: string, gateway: boolean,
             slow: boolean = false): Promise<Record<string, Object>> {
    const session: rcp.Session = rcp.createSession({
      requestConfiguration: {
        transfer: {
          autoRedirect: false,
          timeout: { connectMs: 8000, transferMs: slow ? 90000 : 20000 }
        }
      }
    });
    this.active = session;
    const headers: Record<string, string> = {
      'Content-Type': 'application/json; charset=utf-8',
      'Accept': 'application/json'
    };
    if (token) {
      headers[gateway ? 'X-Companion-Mobile-Token' : 'Authorization'] = gateway ? token : `Bearer ${token}`;
    }
    let status: number = 0;
    let content: string = '';
    try {
      const response: rcp.Response = await session.fetch(
        new rcp.Request(address, body === undefined ? 'GET' : 'POST', headers, body)
      );
      status = response.statusCode;
      content = response.toString() || '';
    } catch (error) {
      const code: number = (error as BusinessError).code;
      let text: string = '无法连接服务器，请检查地址、端口、防火墙和当前网络';
      if (code === 1007900006) text = '域名无法解析';
      if (code === 1007900028) text = '连接超时，请检查端口映射或组网连接';
      if (code === 1007900060) text = 'HTTPS 证书验证失败，请检查证书、域名和设备时间';
      if (code === 1007900042 || code === 1007900992) text = '请求已取消';
      if (code === 1007900201) text = '系统禁止明文连接，请使用 HTTPS 网关';
      throw new ApiError(0, text);
    } finally {
      if (this.active === session) this.active = undefined;
      session.close();
    }
    if (status >= 300 && status < 400) {
      throw new ApiError(status, '服务器返回重定向，请填写最终接口地址');
    }
    let data: Record<string, Object> = {};
    try {
      data = JSON.parse(content) as Record<string, Object>;
    } catch (error) {
      throw new ApiError(status >= 400 ? status : 0,
        gateway ? '该地址返回了网页，请检查是否为登录页或管理端口' : '服务器未返回有效 JSON');
    }
    if (!data || Array.isArray(data) || typeof data !== 'object') {
      throw new ApiError(status, '接口响应格式不正确');
    }
    if (status < 200 || status >= 300) {
      const detail: Record<string, Object> = (data['error'] as Record<string, Object>) || {};
      throw new ApiError(status,
        `${String(data['message'] || detail['message'] || '服务器请求失败').slice(0, 240)} (HTTP ${status})`);
    }
    if (gateway && data['ok'] !== true) {
      throw new ApiError(status, String(data['message'] || '该地址不是手机陪伴移动网关'));
    }
    return data;
  }
}