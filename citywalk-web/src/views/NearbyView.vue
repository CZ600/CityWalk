<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import {
  MapPin,
  Navigation,
  RefreshCw,
  Star,
  Plus,
  X,
  SlidersHorizontal,
  Compass,
  Sparkles
} from 'lucide-vue-next'
import { feedApi, poiApi } from '@/api/services'
import { ApiError } from '@/api/client'
import {
  POI_CATEGORIES,
  PRESET_LOCATIONS,
  type PoiEntity,
  type RankedItem
} from '@/types/api'
import { useAppStore } from '@/stores/user'
import { useToastStore } from '@/stores/toast'

const appStore = useAppStore()
const toast = useToastStore()

const radiusKm = ref(3)
const limit = ref(20)
const selectedCategory = ref('全部')
const loading = ref(false)
const locating = ref(false)
const errorMessage = ref('')
const items = ref<RankedItem[]>([])

const detailPoi = ref<PoiEntity | null>(null)
const detailLoading = ref(false)
const showCreateModal = ref(false)
const creating = ref(false)

const createForm = reactive({
  name: '',
  category: '咖啡',
  cityCode: appStore.location.cityCode,
  lng: appStore.location.lng,
  lat: appStore.location.lat,
  rating: 4.7,
  priceAvg: 48
})

const filteredItems = computed(() => {
  if (selectedCategory.value === '全部') return items.value
  return items.value.filter((item) => item.candidate.category === selectedCategory.value)
})

function formatDistance(meters: number) {
  if (meters < 1000) return `${Math.round(meters)} m`
  return `${(meters / 1000).toFixed(2)} km`
}

async function fetchNearby() {
  loading.value = true
  errorMessage.value = ''
  try {
    const res = await feedApi.nearby({
      lng: appStore.location.lng,
      lat: appStore.location.lat,
      radiusKm: radiusKm.value,
      limit: limit.value
    })
    items.value = res.data || []
    appStore.recordTraceId(res.traceId)
  } catch (err) {
    const msg = err instanceof ApiError ? err.message : '加载附近推荐失败'
    errorMessage.value = msg
    toast.error(msg, err instanceof ApiError ? err.traceId : null)
  } finally {
    loading.value = false
  }
}

function selectPreset(idx: number) {
  const loc = PRESET_LOCATIONS[idx]
  if (!loc) return
  appStore.setLocation(loc)
  createForm.cityCode = loc.cityCode
  createForm.lng = loc.lng
  createForm.lat = loc.lat
}

function useBrowserLocation() {
  if (!navigator.geolocation) {
    toast.error('当前浏览器不支持地理定位')
    return
  }
  locating.value = true
  navigator.geolocation.getCurrentPosition(
    (pos) => {
      locating.value = false
      const lng = Number(pos.coords.longitude.toFixed(6))
      const lat = Number(pos.coords.latitude.toFixed(6))
      appStore.setLocation({
        name: `当前定位 (${lng.toFixed(3)}, ${lat.toFixed(3)})`,
        city: '当前定位',
        cityCode: appStore.location.cityCode,
        lng,
        lat
      })
      toast.success('已更新为当前 GPS 坐标')
    },
    () => {
      locating.value = false
      toast.error('获取定位失败，已保留当前城市地标')
    },
    { timeout: 6000 }
  )
}

async function openDetail(poiId: number) {
  detailLoading.value = true
  detailPoi.value = null
  try {
    const res = await poiApi.get(poiId)
    detailPoi.value = res.data
    appStore.recordTraceId(res.traceId)
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '加载 POI 详情失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    detailLoading.value = false
  }
}

async function submitCreatePoi() {
  if (!createForm.name.trim()) {
    toast.error('请输入地点名称')
    return
  }
  creating.value = true
  try {
    const res = await poiApi.create({
      name: createForm.name.trim(),
      category: createForm.category,
      cityCode: createForm.cityCode,
      lng: Number(createForm.lng),
      lat: Number(createForm.lat),
      rating: Number(createForm.rating),
      priceAvg: Number(createForm.priceAvg)
    })
    appStore.recordTraceId(res.traceId)
    toast.success(`地点创建成功，POI ID: ${res.data}`, res.traceId)
    showCreateModal.value = false
    createForm.name = ''
    fetchNearby()
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '创建失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    creating.value = false
  }
}

watch(
  () => [appStore.location.lng, appStore.location.lat, radiusKm.value],
  () => fetchNearby()
)

onMounted(fetchNearby)
</script>

<template>
  <div class="page-container">
    <section class="page-header">
      <div>
        <h1 class="page-title">附近探索</h1>
        <p class="page-subtitle">
          Redis GEO 实时召回 + 距离衰减综合排序，发现身边 {{ radiusKm }} km 内的好去处
        </p>
      </div>
      <div class="header-actions">
        <button class="btn btn-secondary" @click="useBrowserLocation" :disabled="locating">
          <Navigation :size="16" />
          <span>{{ locating ? '定位中...' : '实时定位' }}</span>
        </button>
        <button
          class="btn btn-primary"
          @click="showCreateModal = true"
          title="需 MERCHANT 或 ADMIN 角色"
        >
          <Plus :size="16" />
          <span>录入地点</span>
        </button>
      </div>
    </section>

    <!-- 坐标与半径控制栏 -->
    <section class="card filter-panel">
      <div class="filter-row">
        <div class="preset-group">
          <span class="filter-caption"><MapPin :size="14" /> 坐标地标</span>
          <div class="chips-scroll">
            <button
              v-for="(loc, idx) in PRESET_LOCATIONS"
              :key="loc.name"
              class="chip"
              :class="{ active: appStore.location.name === loc.name }"
              @click="selectPreset(idx)"
            >
              {{ loc.name }}
            </button>
          </div>
        </div>

        <div class="radius-group">
          <span class="filter-caption"><SlidersHorizontal :size="14" /> 半径</span>
          <div class="radius-pills">
            <button
              v-for="r in [1, 3, 5, 10]"
              :key="r"
              class="chip"
              :class="{ active: radiusKm === r }"
              @click="radiusKm = r"
            >
              {{ r }}km
            </button>
          </div>
          <button class="btn btn-secondary btn-sm" @click="fetchNearby" :disabled="loading">
            <RefreshCw :size="14" :class="{ spin: loading }" />
            <span>刷新</span>
          </button>
        </div>
      </div>

      <div class="category-row">
        <button
          v-for="cat in POI_CATEGORIES"
          :key="cat"
          class="chip"
          :class="{ active: selectedCategory === cat }"
          @click="selectedCategory = cat"
        >
          {{ cat }}
        </button>
      </div>
    </section>

    <!-- 骨架屏 -->
    <section v-if="loading" class="poi-grid">
      <div v-for="n in 6" :key="n" class="card poi-card skeleton-card">
        <div class="skeleton" style="height: 22px; width: 62%; margin-bottom: 12px" />
        <div class="skeleton" style="height: 15px; width: 40%; margin-bottom: 18px" />
        <div class="skeleton" style="height: 36px; width: 100%" />
      </div>
    </section>

    <!-- 错误提示 -->
    <section v-else-if="errorMessage" class="card empty-state">
      <Compass :size="36" />
      <h3>暂时无法获取附近推荐</h3>
      <p>{{ errorMessage }}</p>
      <div style="margin-top: 16px">
        <button class="btn btn-primary btn-sm" @click="fetchNearby">重试连接</button>
      </div>
    </section>

    <!-- 空结果 -->
    <section v-else-if="filteredItems.length === 0" class="card empty-state">
      <Compass :size="36" />
      <h3>附近暂无匹配地点</h3>
      <p>可以扩大搜索半径、切换城市地标，或点击右上角「录入地点」新增一条 POI。</p>
    </section>

    <!-- POI 卡片网格 -->
    <section v-else class="poi-grid">
      <article
        v-for="(item, index) in filteredItems"
        :key="item.candidate.poiId"
        class="card poi-card"
        @click="openDetail(item.candidate.poiId)"
      >
        <div class="poi-card-top">
          <span class="badge badge-brand">{{ item.candidate.category }}</span>
          <span class="distance-tag mono">{{ formatDistance(item.candidate.distanceMeters) }}</span>
        </div>

        <h2 class="poi-name">{{ item.candidate.name }}</h2>

        <div class="poi-stats">
          <span class="rating-pill">
            <Star :size="14" fill="currentColor" />
            {{ item.candidate.rating.toFixed(1) }}
          </span>
          <span class="price-text">
            {{ item.candidate.priceAvg ? `人均 ¥${item.candidate.priceAvg}` : '免费 / 暂无均价' }}
          </span>
        </div>

        <div class="poi-card-footer">
          <span class="score-text mono">
            <Sparkles :size="13" /> Rank #{{ index + 1 }} · {{ item.score.toFixed(3) }}
          </span>
          <span class="detail-link">查看详情 →</span>
        </div>
      </article>
    </section>

    <!-- POI 详情抽屉/弹窗 -->
    <div v-if="detailPoi || detailLoading" class="modal-backdrop" @click.self="detailPoi = null">
      <div class="modal-sheet card">
        <div class="modal-head">
          <h3>地点详情 (布隆 + 单飞缓存)</h3>
          <button class="icon-btn" @click="detailPoi = null" aria-label="关闭">
            <X :size="18" />
          </button>
        </div>
        <div v-if="detailLoading" class="modal-body">
          <div class="skeleton" style="height: 24px; width: 55%; margin-bottom: 12px" />
          <div class="skeleton" style="height: 80px; width: 100%" />
        </div>
        <div v-else-if="detailPoi" class="modal-body">
          <div class="detail-title-row">
            <span class="badge badge-brand">{{ detailPoi.category }}</span>
            <span class="mono detail-id">POI #{{ detailPoi.poiId }}</span>
          </div>
          <h2 class="detail-name">{{ detailPoi.name }}</h2>
          <div class="detail-grid">
            <div class="detail-metric">
              <div class="metric-label">综合评分</div>
              <div class="metric-value">{{ detailPoi.rating ?? '4.0' }} ★</div>
            </div>
            <div class="detail-metric">
              <div class="metric-label">人均消费</div>
              <div class="metric-value">
                {{ detailPoi.priceAvg ? `¥${detailPoi.priceAvg}` : '—' }}
              </div>
            </div>
            <div class="detail-metric">
              <div class="metric-label">城市编码</div>
              <div class="metric-value mono">{{ detailPoi.cityCode }}</div>
            </div>
            <div class="detail-metric">
              <div class="metric-label">WGS84 坐标</div>
              <div class="metric-value mono" style="font-size: 13px">
                {{ detailPoi.lng }}, {{ detailPoi.lat }}
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 新建 POI 弹窗 -->
    <div v-if="showCreateModal" class="modal-backdrop" @click.self="showCreateModal = false">
      <div class="modal-sheet card">
        <div class="modal-head">
          <h3>录入新地点 (同步写入 Redis GEO & 布隆)</h3>
          <button class="icon-btn" @click="showCreateModal = false" aria-label="关闭">
            <X :size="18" />
          </button>
        </div>
        <form class="modal-body form-stack" @submit.prevent="submitCreatePoi">
          <div>
            <label class="field-label">地点名称 *</label>
            <input v-model="createForm.name" class="input" placeholder="例：静安寺手冲咖啡馆" />
          </div>
          <div class="two-col">
            <div>
              <label class="field-label">类目</label>
              <select v-model="createForm.category" class="select">
                <option v-for="c in POI_CATEGORIES.slice(1)" :key="c" :value="c">{{ c }}</option>
              </select>
            </div>
            <div>
              <label class="field-label">城市码</label>
              <input v-model="createForm.cityCode" class="input mono" />
            </div>
          </div>
          <div class="two-col">
            <div>
              <label class="field-label">经度 (lng)</label>
              <input v-model.number="createForm.lng" type="number" step="0.000001" class="input mono" />
            </div>
            <div>
              <label class="field-label">纬度 (lat)</label>
              <input v-model.number="createForm.lat" type="number" step="0.000001" class="input mono" />
            </div>
          </div>
          <div class="two-col">
            <div>
              <label class="field-label">评分 (1.0-5.0)</label>
              <input v-model.number="createForm.rating" type="number" step="0.1" min="1" max="5" class="input" />
            </div>
            <div>
              <label class="field-label">人均 (元)</label>
              <input v-model.number="createForm.priceAvg" type="number" min="0" class="input" />
            </div>
          </div>
          <div class="modal-actions">
            <button type="button" class="btn btn-secondary" @click="showCreateModal = false">取消</button>
            <button type="submit" class="btn btn-primary" :disabled="creating">
              {{ creating ? '提交中...' : '确认录入' }}
            </button>
          </div>
        </form>
      </div>
    </div>
  </div>
</template>

<style scoped>
.header-actions {
  display: flex;
  gap: 10px;
}

.filter-panel {
  padding: 16px;
  margin-bottom: 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.filter-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.preset-group,
.radius-group {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.filter-caption {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12.5px;
  font-weight: 700;
  color: var(--text-muted);
}

.chips-scroll,
.radius-pills,
.category-row {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.category-row {
  padding-top: 12px;
  border-top: 1px dashed var(--border);
}

.poi-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.poi-card {
  padding: 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  cursor: pointer;
  transition: transform 0.16s ease, box-shadow 0.16s ease, border-color 0.16s ease;
}

.poi-card:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-md);
  border-color: var(--brand-border);
}

.poi-card-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.distance-tag {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-secondary);
}

.poi-name {
  margin: 0;
  font-size: 17px;
  font-weight: 700;
  line-height: 1.35;
}

.poi-stats {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 13.5px;
}

.rating-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--accent);
  font-weight: 700;
}

.price-text {
  color: var(--text-secondary);
}

.poi-card-footer {
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--bg-subtle);
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
}

.score-text {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--text-muted);
}

.detail-link {
  color: var(--brand);
  font-weight: 600;
}

.spin {
  animation: spin 0.9s linear infinite;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.modal-backdrop {
  position: fixed;
  inset: 0;
  background: rgba(24, 24, 27, 0.45);
  backdrop-filter: blur(4px);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  z-index: 90;
}

.modal-sheet {
  width: 100%;
  max-width: 500px;
  max-height: 90vh;
  overflow-y: auto;
  padding: 20px;
  box-shadow: var(--shadow-lg);
}

.modal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.modal-head h3 {
  margin: 0;
  font-size: 16px;
}

.icon-btn {
  width: 32px;
  height: 32px;
  border-radius: 999px;
  border: 1px solid var(--border);
  background: var(--bg-page);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
}

.detail-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}

.detail-id {
  font-size: 12px;
  color: var(--text-muted);
}

.detail-name {
  margin: 0 0 16px;
  font-size: 22px;
}

.detail-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
}

.detail-metric {
  padding: 12px;
  border-radius: 12px;
  background: var(--bg-page);
}

.metric-label {
  font-size: 12px;
  color: var(--text-muted);
  margin-bottom: 4px;
}

.metric-value {
  font-size: 16px;
  font-weight: 700;
}

.form-stack {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.two-col {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 12px;
}

.modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 8px;
}

@media (max-width: 1024px) {
  .poi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .poi-grid {
    grid-template-columns: 1fr;
  }

  .chips-scroll,
  .category-row {
    flex-wrap: nowrap;
    overflow-x: auto;
    padding-bottom: 4px;
    scrollbar-width: none;
  }

  .chips-scroll::-webkit-scrollbar,
  .category-row::-webkit-scrollbar {
    display: none;
  }

  .two-col {
    grid-template-columns: 1fr;
  }
}
</style>
