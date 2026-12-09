export interface ApiResponse<T> {
  code: string
  message: string
  data: T
  traceId?: string | null
}

export interface PoiCandidate {
  poiId: number
  name: string
  category: string
  rating: number
  priceAvg: number | null
  distanceMeters: number
  lng: number
  lat: number
}

export interface RankedItem {
  candidate: PoiCandidate
  score: number
}

export interface PoiEntity {
  poiId: number
  name: string
  category: string
  cityCode: string
  lng: number
  lat: number
  rating: number | null
  priceAvg: number | null
  status: number
  createdAt?: string
}

export interface PoiCreateRequest {
  name: string
  category: string
  cityCode: string
  lng: number
  lat: number
  rating?: number
  priceAvg?: number
}

export interface CouponTemplateEntity {
  templateId: number
  poiId: number
  title: string | null
  discount: number | null
  threshold: number | null
  totalStock: number
  issuedStock: number
  perUser: number
  beginAt?: string | null
  endAt?: string | null
  status: number
}

export interface CouponTemplateCreateRequest {
  poiId: number
  title: string
  discount: number
  threshold: number
  totalStock: number
  perUser?: number
  beginAt?: string | null
  endAt?: string | null
}

export interface ContentEntity {
  contentId: number
  authorId: number
  type: number
  title: string | null
  body: string | null
  poiIds: string | null
  lng: number | null
  lat: number | null
  auditStatus: number
  createdAt?: string
}

export interface ContentPublishRequest {
  type: number
  title: string
  body?: string
  poiIds?: string
  lng?: number
  lat?: number
}

export type UserRole = 'USER' | 'MERCHANT' | 'ADMIN'

export interface UserEntity {
  uid: number
  phoneHash: string
  nickname: string | null
  cityCode: string | null
  role?: UserRole | string
  status: number
  createdAt?: string
}

export interface AuthResult {
  token: string
  expiresIn: number
  user: UserEntity
}

export interface AiChatResponse {
  source: 'agent' | 'fallback' | string
  answer: string
}

export interface PresetLocation {
  name: string
  city: string
  cityCode: string
  lng: number
  lat: number
}

export const PRESET_LOCATIONS: PresetLocation[] = [
  { name: '上海 · 人民广场', city: '上海', cityCode: '310100', lng: 121.4737, lat: 31.2304 },
  { name: '上海 · 安福路武康路', city: '上海', cityCode: '310100', lng: 121.4417, lat: 31.2134 },
  { name: '北京 · 三里屯', city: '北京', cityCode: '110100', lng: 116.4551, lat: 39.9373 },
  { name: '杭州 · 西湖湖滨', city: '杭州', cityCode: '330100', lng: 120.1614, lat: 30.2564 },
  { name: '成都 · 春熙路太古里', city: '成都', cityCode: '510100', lng: 104.0815, lat: 30.6548 }
]

export const POI_CATEGORIES = ['全部', '咖啡', '餐饮', '景点', '公园', '书店', '酒吧', '购物', '亲子']

export const CONTENT_STATUS_MAP: Record<
  number,
  { label: string; color: string; nextTargets: { code: number; label: string }[] }
> = {
  0: { label: '草稿', color: 'neutral', nextTargets: [{ code: 1, label: '提交审核' }] },
  1: { label: '待审核', color: 'amber', nextTargets: [{ code: 2, label: '进入审核中' }] },
  2: {
    label: '审核中',
    color: 'blue',
    nextTargets: [
      { code: 3, label: '审核通过上线' },
      { code: 4, label: '驳回' }
    ]
  },
  3: { label: '已上线', color: 'emerald', nextTargets: [{ code: 5, label: '下线' }] },
  4: { label: '已驳回', color: 'rose', nextTargets: [{ code: 1, label: '申诉重审' }] },
  5: { label: '已下线', color: 'neutral', nextTargets: [{ code: 3, label: '重新上线' }] }
}
