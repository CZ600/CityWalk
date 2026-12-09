<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { Ticket, Plus, ShieldCheck, RefreshCw, X, CheckCircle2, Flame } from 'lucide-vue-next'
import { couponApi } from '@/api/services'
import { ApiError } from '@/api/client'
import type { CouponTemplateEntity } from '@/types/api'
import { useAppStore } from '@/stores/user'
import { useToastStore } from '@/stores/toast'

const appStore = useAppStore()
const toast = useToastStore()

const templates = ref<CouponTemplateEntity[]>([])
const loading = ref(false)
const claimingId = ref<number | null>(null)
const showCreateModal = ref(false)
const creating = ref(false)
const verifying = ref(false)

interface ClaimRecord {
  orderId: number
  templateId: number
  title: string
  time: string
}
const claimRecords = ref<ClaimRecord[]>([])

const createForm = reactive({
  poiId: 1,
  title: '满 100 减 20 咖啡漫步券',
  discountYuan: 20,
  thresholdYuan: 100,
  totalStock: 100,
  perUser: 1
})

const verifyForm = reactive({
  poiId: 1,
  verifyCode: ''
})

function formatYuan(fen: number | null | undefined) {
  if (!fen) return '0'
  return (fen / 100).toFixed(fen % 100 === 0 ? 0 : 2)
}

function stockPercent(t: CouponTemplateEntity) {
  if (!t.totalStock) return 0
  const remain = Math.max(0, t.totalStock - t.issuedStock)
  return Math.round((remain / t.totalStock) * 100)
}

async function fetchTemplates() {
  loading.value = true
  try {
    const res = await couponApi.listTemplates(1, 30)
    templates.value = res.data || []
    appStore.recordTraceId(res.traceId)
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '加载券模板失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    loading.value = false
  }
}

async function handleClaim(t: CouponTemplateEntity) {
  claimingId.value = t.templateId
  try {
    const res = await couponApi.claim(t.templateId)
    appStore.recordTraceId(res.traceId)
    toast.success(`抢券成功！订单号 ${res.data}`, res.traceId)
    claimRecords.value.unshift({
      orderId: res.data,
      templateId: t.templateId,
      title: t.title || `券模板 #${t.templateId}`,
      time: new Date().toLocaleTimeString()
    })
    // 异步落库场景下略微延迟刷新库存视图
    window.setTimeout(fetchTemplates, 350)
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '领券失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    claimingId.value = null
  }
}

async function submitCreateTemplate() {
  if (!createForm.title.trim()) {
    toast.error('请填写券标题')
    return
  }
  creating.value = true
  try {
    const res = await couponApi.createTemplate({
      poiId: Number(createForm.poiId),
      title: createForm.title.trim(),
      discount: Math.round(Number(createForm.discountYuan) * 100),
      threshold: Math.round(Number(createForm.thresholdYuan) * 100),
      totalStock: Number(createForm.totalStock),
      perUser: Number(createForm.perUser)
    })
    appStore.recordTraceId(res.traceId)
    toast.success(`券模板创建并预热成功，ID: ${res.data}`, res.traceId)
    showCreateModal.value = false
    fetchTemplates()
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '创建券模板失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    creating.value = false
  }
}

async function submitVerify() {
  if (!verifyForm.verifyCode.trim()) {
    toast.error('请输入 16 位核销码')
    return
  }
  verifying.value = true
  try {
    const res = await couponApi.verify(Number(verifyForm.poiId), verifyForm.verifyCode.trim())
    appStore.recordTraceId(res.traceId)
    toast.success(`核销成功！券实例 ID: ${res.data}`, res.traceId)
    verifyForm.verifyCode = ''
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '核销失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    verifying.value = false
  }
}

onMounted(fetchTemplates)
</script>

<template>
  <div class="page-container">
    <section class="page-header">
      <div>
        <h1 class="page-title">优惠抢券</h1>
        <p class="page-subtitle">
          Redis Lua 原子预扣 + Kafka 异步落库 + 商户 CAS 核销。
          <template v-if="appStore.isLoggedIn">
            当前账号 <span class="mono">UID {{ appStore.currentUid }} ({{ appStore.userRole }})</span>
          </template>
          <template v-else>
            <RouterLink to="/profile" style="color: var(--brand); font-weight: 600">
              请先登录账号
            </RouterLink>
            后再领券（从 JWT 自动提取身份）
          </template>
        </p>
      </div>
      <div class="header-actions">
        <button class="btn btn-secondary" @click="fetchTemplates" :disabled="loading">
          <RefreshCw :size="15" />
          <span>刷新库存</span>
        </button>
        <button
          class="btn btn-primary"
          @click="showCreateModal = true"
          title="需 MERCHANT 或 ADMIN 角色"
        >
          <Plus :size="16" />
          <span>发布新券</span>
        </button>
      </div>
    </section>

    <div class="coupon-layout">
      <!-- 左侧：可领取券列表 -->
      <section class="coupon-main">
        <div v-if="loading" class="coupon-grid">
          <div v-for="n in 4" :key="n" class="card coupon-card">
            <div class="skeleton" style="height: 28px; width: 45%; margin-bottom: 12px" />
            <div class="skeleton" style="height: 16px; width: 75%; margin-bottom: 16px" />
            <div class="skeleton" style="height: 38px; width: 100%" />
          </div>
        </div>

        <div v-else-if="templates.length === 0" class="card empty-state">
          <Ticket :size="36" />
          <h3>暂无活动券模板</h3>
          <p>点击右上角「发布新券」创建一张优惠券模板，系统将自动预热到 Redis。</p>
        </div>

        <div v-else class="coupon-grid">
          <article v-for="t in templates" :key="t.templateId" class="card coupon-card">
            <div class="coupon-amount-box">
              <div class="amount-num">
                <span class="currency">¥</span>{{ formatYuan(t.discount) }}
              </div>
              <div class="amount-rule">
                {{ t.threshold ? `满 ¥${formatYuan(t.threshold)} 可用` : '无门槛' }}
              </div>
            </div>

            <div class="coupon-info">
              <div class="coupon-top-meta">
                <span class="badge badge-amber"><Flame :size="12" /> 限领 {{ t.perUser }} 张</span>
                <span class="mono meta-id">POI #{{ t.poiId }}</span>
              </div>
              <h3 class="coupon-title">{{ t.title || `门店专属券 #${t.templateId}` }}</h3>

              <div class="stock-bar-wrap">
                <div class="stock-label">
                  <span>剩余 {{ Math.max(0, t.totalStock - t.issuedStock) }} / {{ t.totalStock }}</span>
                  <span>{{ stockPercent(t) }}%</span>
                </div>
                <div class="stock-track">
                  <div class="stock-fill" :style="{ width: `${stockPercent(t)}%` }" />
                </div>
              </div>

              <button
                class="btn btn-accent claim-btn"
                :disabled="claimingId === t.templateId || t.totalStock - t.issuedStock <= 0"
                @click="handleClaim(t)"
              >
                <span v-if="t.totalStock - t.issuedStock <= 0">已抢完</span>
                <span v-else-if="claimingId === t.templateId">抢券中...</span>
                <span v-else>立即抢券</span>
              </button>
            </div>
          </article>
        </div>
      </section>

      <!-- 右侧：商户核销台 + 本次领取记录 -->
      <aside class="coupon-side">
        <section class="card side-panel">
          <div class="panel-title">
            <ShieldCheck :size="18" />
            <span>商户核销台 (CAS 防双花)</span>
          </div>
          <p class="panel-desc">输入门店 POI ID 与用户券码，校验门店归属与状态后原子核销。</p>
          <form class="form-stack" @submit.prevent="submitVerify">
            <div>
              <label class="field-label">门店 POI ID</label>
              <input v-model.number="verifyForm.poiId" type="number" class="input mono" />
            </div>
            <div>
              <label class="field-label">16 位核销码</label>
              <input
                v-model="verifyForm.verifyCode"
                class="input mono"
                placeholder="例如：00a1b2c3d4e5f678"
              />
            </div>
            <button type="submit" class="btn btn-primary" :disabled="verifying">
              {{ verifying ? '核销中...' : '确认核销' }}
            </button>
          </form>
        </section>

        <section class="card side-panel">
          <div class="panel-title">
            <CheckCircle2 :size="18" />
            <span>本次会话领券记录</span>
          </div>
          <div v-if="claimRecords.length === 0" class="empty-mini">
            还没有领券记录，点击左侧任意优惠券体验 Lua 原子预扣。
          </div>
          <ul v-else class="record-list">
            <li v-for="rec in claimRecords" :key="rec.orderId" class="record-item">
              <div class="record-title">{{ rec.title }}</div>
              <div class="record-sub mono">订单 #{{ rec.orderId }} · {{ rec.time }}</div>
            </li>
          </ul>
        </section>
      </aside>
    </div>

    <!-- 新建券模板弹窗 -->
    <div v-if="showCreateModal" class="modal-backdrop" @click.self="showCreateModal = false">
      <div class="modal-sheet card">
        <div class="modal-head">
          <h3>发布新券模板 (创建即预热 Redis)</h3>
          <button class="icon-btn" @click="showCreateModal = false" aria-label="关闭">
            <X :size="18" />
          </button>
        </div>
        <form class="form-stack" @submit.prevent="submitCreateTemplate">
          <div>
            <label class="field-label">优惠券标题 *</label>
            <input v-model="createForm.title" class="input" />
          </div>
          <div class="two-col">
            <div>
              <label class="field-label">关联门店 POI ID</label>
              <input v-model.number="createForm.poiId" type="number" class="input mono" />
            </div>
            <div>
              <label class="field-label">总库存</label>
              <input v-model.number="createForm.totalStock" type="number" min="1" class="input" />
            </div>
          </div>
          <div class="two-col">
            <div>
              <label class="field-label">面额 (元)</label>
              <input v-model.number="createForm.discountYuan" type="number" min="1" class="input" />
            </div>
            <div>
              <label class="field-label">使用门槛 (元)</label>
              <input v-model.number="createForm.thresholdYuan" type="number" min="0" class="input" />
            </div>
          </div>
          <div>
            <label class="field-label">每人限领张数</label>
            <input v-model.number="createForm.perUser" type="number" min="1" class="input" />
          </div>
          <div class="modal-actions">
            <button type="button" class="btn btn-secondary" @click="showCreateModal = false">取消</button>
            <button type="submit" class="btn btn-primary" :disabled="creating">
              {{ creating ? '创建中...' : '发布并预热' }}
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

.coupon-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 330px;
  gap: 20px;
  align-items: start;
}

.coupon-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.coupon-card {
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.coupon-amount-box {
  background: linear-gradient(135deg, #0f766e, #155e75);
  color: #ffffff;
  padding: 18px 20px;
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.amount-num {
  font-size: 30px;
  font-weight: 800;
  letter-spacing: -0.02em;
}

.currency {
  font-size: 16px;
  margin-right: 2px;
}

.amount-rule {
  font-size: 13px;
  opacity: 0.9;
}

.coupon-info {
  padding: 16px 18px 18px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  flex: 1;
}

.coupon-top-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.meta-id {
  font-size: 12px;
  color: var(--text-muted);
}

.coupon-title {
  margin: 0;
  font-size: 16px;
  line-height: 1.35;
}

.stock-bar-wrap {
  margin-top: auto;
}

.stock-label {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--text-secondary);
  margin-bottom: 6px;
}

.stock-track {
  height: 7px;
  border-radius: 999px;
  background: var(--bg-subtle);
  overflow: hidden;
}

.stock-fill {
  height: 100%;
  background: linear-gradient(90deg, #f59e0b, #d97706);
  border-radius: 999px;
  transition: width 0.3s ease;
}

.claim-btn {
  width: 100%;
}

.coupon-side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.side-panel {
  padding: 18px;
}

.panel-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 700;
  margin-bottom: 8px;
  color: var(--brand);
}

.panel-desc {
  margin: 0 0 14px;
  font-size: 13px;
  color: var(--text-secondary);
}

.empty-mini {
  font-size: 13px;
  color: var(--text-muted);
  padding: 8px 0;
}

.record-list {
  list-style: none;
  padding: 0;
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.record-item {
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--bg-page);
}

.record-title {
  font-size: 13.5px;
  font-weight: 600;
}

.record-sub {
  margin-top: 3px;
  font-size: 11.5px;
  color: var(--text-muted);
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
  max-width: 480px;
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

.modal-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 6px;
}

@media (max-width: 1024px) {
  .coupon-layout {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .coupon-grid {
    grid-template-columns: 1fr;
  }

  .two-col {
    grid-template-columns: 1fr;
  }
}
</style>
