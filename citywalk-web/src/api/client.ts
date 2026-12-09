import type { ApiResponse } from '@/types/api'

export const AUTH_TOKEN_KEY = 'citywalk_auth_token'

export class ApiError extends Error {
  code: string
  traceId?: string | null
  status?: number

  constructor(message: string, code = 'ERROR', traceId?: string | null, status?: number) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.traceId = traceId
    this.status = status
  }
}

export interface RequestResult<T> {
  data: T
  traceId?: string | null
}

const API_BASE = (import.meta.env.VITE_API_BASE as string | undefined) || ''

export function getStoredToken(): string | null {
  try {
    return localStorage.getItem(AUTH_TOKEN_KEY)
  } catch {
    return null
  }
}

export async function request<T>(
  path: string,
  options: RequestInit = {},
  timeoutMs = 15000
): Promise<RequestResult<T>> {
  const controller = new AbortController()
  const timer = window.setTimeout(() => controller.abort(), timeoutMs)

  try {
    const headers = new Headers(options.headers || {})
    if (options.body && !headers.has('Content-Type')) {
      headers.set('Content-Type', 'application/json')
    }
    const token = getStoredToken()
    if (token && !headers.has('Authorization')) {
      headers.set('Authorization', `Bearer ${token}`)
    }

    const resp = await fetch(`${API_BASE}${path}`, {
      ...options,
      headers,
      signal: controller.signal
    })

    const traceHeader = resp.headers.get('X-Trace-Id')
    let payload: ApiResponse<T> | null = null
    try {
      payload = (await resp.json()) as ApiResponse<T>
    } catch {
      if (resp.status === 401) {
        localStorage.removeItem(AUTH_TOKEN_KEY)
        window.dispatchEvent(new CustomEvent('citywalk:unauthorized'))
      }
      if (!resp.ok) {
        throw new ApiError(`请求失败 (HTTP ${resp.status})`, 'HTTP_ERROR', traceHeader, resp.status)
      }
      throw new ApiError('服务返回了非 JSON 响应', 'INVALID_JSON', traceHeader, resp.status)
    }

    if (resp.status === 401) {
      localStorage.removeItem(AUTH_TOKEN_KEY)
      window.dispatchEvent(new CustomEvent('citywalk:unauthorized'))
    }

    if (!resp.ok || payload.code !== 'OK') {
      throw new ApiError(
        payload.message || `业务异常 (${payload.code})`,
        payload.code || 'ERROR',
        payload.traceId || traceHeader,
        resp.status
      )
    }

    return {
      data: payload.data,
      traceId: payload.traceId || traceHeader
    }
  } catch (err) {
    if (err instanceof ApiError) {
      throw err
    }
    if (err instanceof DOMException && err.name === 'AbortError') {
      throw new ApiError('请求超时，请检查后端服务是否正常运行', 'TIMEOUT')
    }
    throw new ApiError(
      '无法连接后端服务，请确认 citywalk-server (8080) 已启动',
      'NETWORK_ERROR'
    )
  } finally {
    window.clearTimeout(timer)
  }
}

export function buildApiUrl(path: string): string {
  return `${API_BASE}${path}`
}
