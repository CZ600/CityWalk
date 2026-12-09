import { buildApiUrl, getStoredToken, request } from './client'
import type {
  AiChatResponse,
  AuthResult,
  ContentEntity,
  ContentPublishRequest,
  CouponTemplateCreateRequest,
  CouponTemplateEntity,
  PoiCreateRequest,
  PoiEntity,
  RankedItem,
  UserEntity
} from '@/types/api'

export const feedApi = {
  nearby(params: { lng: number; lat: number; radiusKm?: number; limit?: number }) {
    const q = new URLSearchParams({
      lng: String(params.lng),
      lat: String(params.lat),
      radiusKm: String(params.radiusKm ?? 3),
      limit: String(params.limit ?? 20)
    })
    return request<RankedItem[]>(`/v1/feed/nearby?${q.toString()}`)
  }
}

export const poiApi = {
  list(params: { cityCode?: string; page?: number; size?: number } = {}) {
    const q = new URLSearchParams()
    if (params.cityCode) q.set('cityCode', params.cityCode)
    q.set('page', String(params.page ?? 1))
    q.set('size', String(params.size ?? 20))
    return request<PoiEntity[]>(`/v1/pois?${q.toString()}`)
  },
  get(poiId: number) {
    return request<PoiEntity>(`/v1/pois/${poiId}`)
  },
  create(payload: PoiCreateRequest) {
    return request<number>('/v1/pois', {
      method: 'POST',
      body: JSON.stringify(payload)
    })
  }
}

export const couponApi = {
  listTemplates(page = 1, size = 20) {
    return request<CouponTemplateEntity[]>(`/v1/coupons/templates?page=${page}&size=${size}`)
  },
  createTemplate(payload: CouponTemplateCreateRequest) {
    return request<number>('/v1/coupons/templates', {
      method: 'POST',
      body: JSON.stringify(payload)
    })
  },
  claim(templateId: number) {
    return request<number>('/v1/coupons/claim', {
      method: 'POST',
      body: JSON.stringify({ templateId })
    })
  },
  verify(poiId: number, verifyCode: string) {
    return request<number>('/v1/coupons/verify', {
      method: 'POST',
      body: JSON.stringify({ poiId, verifyCode })
    })
  }
}

export const contentApi = {
  publish(payload: ContentPublishRequest) {
    return request<number>('/v1/contents', {
      method: 'POST',
      body: JSON.stringify(payload)
    })
  },
  get(contentId: number) {
    return request<ContentEntity>(`/v1/contents/${contentId}`)
  },
  search(keyword: string, limit = 20) {
    const q = new URLSearchParams({ keyword, limit: String(limit) })
    return request<ContentEntity[]>(`/v1/contents/search?${q.toString()}`)
  },
  transition(contentId: number, target: number) {
    return request<void>(`/v1/contents/${contentId}/status`, {
      method: 'POST',
      body: JSON.stringify({ target })
    })
  }
}

export const userApi = {
  register(payload: {
    phone: string
    password: string
    nickname?: string
    cityCode?: string
    role?: string
  }) {
    return request<AuthResult>('/v1/users/register', {
      method: 'POST',
      body: JSON.stringify(payload)
    })
  },
  login(payload: { phone: string; password: string }) {
    return request<AuthResult>('/v1/users/login', {
      method: 'POST',
      body: JSON.stringify(payload)
    })
  },
  me() {
    return request<UserEntity>('/v1/users/me')
  },
  get(uid: number) {
    return request<UserEntity>(`/v1/users/${uid}`)
  }
}

export interface StreamHandlers {
  onStage?: (stage: { stage?: string; agent?: string }) => void
  onToken?: (text: string) => void
  onResult?: (payload: { ok?: boolean; agent?: string; answer?: string; data?: unknown }) => void
  onFallback?: (text: string) => void
  onError?: (message: string) => void
  onDone?: () => void
}

export const aiApi = {
  chat(message: string, sessionId = 'web-session') {
    return request<AiChatResponse>(
      '/v1/ai/chat',
      {
        method: 'POST',
        body: JSON.stringify({ message, sessionId })
      },
      25000
    )
  },
  streamChat(message: string, sessionId: string, handlers: StreamHandlers): () => void {
    const q = new URLSearchParams({ message, sessionId })
    const token = getStoredToken()
    if (token) {
      q.set('token', token)
    }
    const es = new EventSource(buildApiUrl(`/v1/ai/chat/stream?${q.toString()}`))
    let finished = false

    const finish = () => {
      if (finished) return
      finished = true
      es.close()
      handlers.onDone?.()
    }

    const safeJson = (raw: string) => {
      try {
        return JSON.parse(raw)
      } catch {
        return raw
      }
    }

    es.addEventListener('stage', (e) => {
      const parsed = safeJson((e as MessageEvent).data)
      if (typeof parsed === 'object' && parsed !== null) {
        handlers.onStage?.(parsed)
        if (parsed.stage === 'done') {
          finish()
        }
      }
    })

    es.addEventListener('token', (e) => {
      const parsed = safeJson((e as MessageEvent).data)
      if (typeof parsed === 'object' && parsed !== null && typeof parsed.text === 'string') {
        handlers.onToken?.(parsed.text)
      } else if (typeof parsed === 'string') {
        handlers.onToken?.(parsed)
      }
    })

    es.addEventListener('result', (e) => {
      const parsed = safeJson((e as MessageEvent).data)
      if (typeof parsed === 'object' && parsed !== null) {
        handlers.onResult?.(parsed)
      } else {
        handlers.onToken?.(String(parsed))
      }
      finish()
    })

    es.addEventListener('fallback', (e) => {
      handlers.onFallback?.((e as MessageEvent).data || '')
      finish()
    })

    es.addEventListener('error', (e) => {
      const data = (e as MessageEvent).data
      if (data) {
        const parsed = safeJson(data)
        const msg =
          typeof parsed === 'object' && parsed !== null && parsed.answer
            ? String(parsed.answer)
            : String(data)
        handlers.onError?.(msg)
        finish()
        return
      }
      if (!finished) {
        if (es.readyState === EventSource.CLOSED) {
          finish()
        } else {
          handlers.onError?.('SSE 连接中断或未登录(401)，请确认登录后重试')
          finish()
        }
      }
    })

    es.onmessage = (e) => {
      if (e.data) {
        handlers.onToken?.(e.data)
      }
    }

    return () => {
      finished = true
      es.close()
    }
  }
}
