<script setup lang="ts">
import { reactive, ref } from 'vue'
import { Search, PenSquare, ArrowRightCircle, BookOpen, X } from 'lucide-vue-next'
import { contentApi } from '@/api/services'
import { ApiError } from '@/api/client'
import { CONTENT_STATUS_MAP, type ContentEntity } from '@/types/api'
import { useAppStore } from '@/stores/user'
import { useToastStore } from '@/stores/toast'

const appStore = useAppStore()
const toast = useToastStore()

const keyword = ref('')
const searching = ref(false)
const results = ref<ContentEntity[]>([])
const hasSearched = ref(false)

const showPublishModal = ref(false)
const publishing = ref(false)
const transitioningId = ref<number | null>(null)

const publishForm = reactive({
  type: 1,
  title: '',
  body: '',
  poiIdsText: ''
})

const typeLabel: Record<number, string> = {
  1: '漫步笔记',
  2: '门店评价',
  3: '路线攻略'
}

function getStatusMeta(status: number) {
  return (
    CONTENT_STATUS_MAP[status] || {
      label: `状态 ${status}`,
      color: 'neutral',
      nextTargets: []
    }
  )
}

async function handleSearch() {
  if (!keyword.value.trim()) {
    toast.info('请输入搜索关键词，如「咖啡」「路线」')
    return
  }
  searching.value = true
  hasSearched.value = true
  try {
    const res = await contentApi.search(keyword.value.trim(), 20)
    results.value = res.data || []
    appStore.recordTraceId(res.traceId)
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '搜索失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    searching.value = false
  }
}

async function submitPublish() {
  if (!publishForm.title.trim()) {
    toast.error('请输入笔记标题')
    return
  }
  publishing.value = true
  try {
    let poiIdsJson: string | undefined
    if (publishForm.poiIdsText.trim()) {
      const ids = publishForm.poiIdsText
        .split(/[,，\s]+/)
        .map((s) => Number(s.trim()))
        .filter((n) => Number.isFinite(n) && n > 0)
      if (ids.length > 0) {
        poiIdsJson = JSON.stringify(ids)
      }
    }

    const res = await contentApi.publish({
      type: publishForm.type,
      title: publishForm.title.trim(),
      body: publishForm.body.trim(),
      poiIds: poiIdsJson,
      lng: appStore.location.lng,
      lat: appStore.location.lat
    })
    appStore.recordTraceId(res.traceId)
    toast.success(`笔记发布成功（初始状态：待审核），ID: ${res.data}`, res.traceId)

    // 自动拉取刚发布的内容放到列表最前面，方便直接体验状态机流转
    try {
      const detail = await contentApi.get(res.data)
      if (detail.data) {
        results.value = [detail.data, ...results.value.filter((c) => c.contentId !== detail.data.contentId)]
      }
    } catch {
      // ignore
    }

    publishForm.title = ''
    publishForm.body = ''
    publishForm.poiIdsText = ''
    showPublishModal.value = false
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '发布笔记失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    publishing.value = false
  }
}

async function handleTransition(content: ContentEntity, target: number) {
  transitioningId.value = content.contentId
  try {
    const res = await contentApi.transition(content.contentId, target)
    appStore.recordTraceId(res.traceId)
    content.auditStatus = target
    toast.success(`状态已流转至「${getStatusMeta(target).label}」(Outbox 事件已写入)`, res.traceId)
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '状态迁移失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    transitioningId.value = null
  }
}
</script>

<template>
  <div class="page-container">
    <section class="page-header">
      <div>
        <h1 class="page-title">城市笔记</h1>
        <p class="page-subtitle">
          CAS 审核状态机 + Transactional Outbox 同步 ES / DB 检索，支持现场演示状态流转
        </p>
      </div>
      <button class="btn btn-primary" @click="showPublishModal = true">
        <PenSquare :size="16" />
        <span>写一篇笔记</span>
      </button>
    </section>

    <!-- 搜索栏 -->
    <form class="card search-bar" @submit.prevent="handleSearch">
      <Search :size="18" class="search-icon" />
      <input
        v-model="keyword"
        class="search-input"
        placeholder="搜索已上线笔记标题或正文（例：咖啡、周末、武康路）..."
      />
      <button type="submit" class="btn btn-primary btn-sm" :disabled="searching">
        {{ searching ? '搜索中...' : '搜索' }}
      </button>
    </form>

    <!-- 快捷热词 -->
    <div class="quick-tags">
      <span class="tag-hint">试试搜索：</span>
      <button
        v-for="tag in ['咖啡', '路线', '公园', '周末', '书店']"
        :key="tag"
        class="chip"
        @click="
          keyword = tag;
          handleSearch()
        "
      >
        {{ tag }}
      </button>
    </div>

    <!-- 结果列表 -->
    <section v-if="results.length === 0" class="card empty-state">
      <BookOpen :size="36" />
      <h3>{{ hasSearched ? '没有找到匹配的已上线笔记' : '探索城市漫步笔记' }}</h3>
      <p>
        {{
          hasSearched
            ? '新发布的笔记需经过「待审核 → 审核中 → 已上线」状态流转后才会被搜索命中。'
            : '输入关键词检索，或点击右上角「写一篇笔记」体验发布与审核状态机。'
        }}
      </p>
    </section>

    <section v-else class="content-list">
      <article v-for="item in results" :key="item.contentId" class="card content-card">
        <div class="content-meta">
          <div class="meta-left">
            <span class="badge badge-brand">{{ typeLabel[item.type] || '笔记' }}</span>
            <span class="badge" :class="`badge-${getStatusMeta(item.auditStatus).color}`">
              {{ getStatusMeta(item.auditStatus).label }}
            </span>
          </div>
          <span class="mono meta-id">ID #{{ item.contentId }} · 作者 #{{ item.authorId }}</span>
        </div>

        <h2 class="content-title">{{ item.title || '无标题笔记' }}</h2>
        <p class="content-body">{{ item.body || '暂无正文内容' }}</p>

        <div class="state-machine-bar">
          <span class="sm-label">状态机演练 (CAS · 需 ADMIN 角色)：</span>
          <div class="sm-actions">
            <button
              v-for="t in getStatusMeta(item.auditStatus).nextTargets"
              :key="t.code"
              class="btn btn-secondary btn-sm"
              :disabled="transitioningId === item.contentId"
              @click="handleTransition(item, t.code)"
            >
              <ArrowRightCircle :size="14" />
              <span>{{ t.label }}</span>
            </button>
          </div>
        </div>
      </article>
    </section>

    <!-- 发布笔记弹窗 -->
    <div v-if="showPublishModal" class="modal-backdrop" @click.self="showPublishModal = false">
      <div class="modal-sheet card">
        <div class="modal-head">
          <h3>发布城市笔记</h3>
          <button class="icon-btn" @click="showPublishModal = false" aria-label="关闭">
            <X :size="18" />
          </button>
        </div>
        <form class="form-stack" @submit.prevent="submitPublish">
          <div>
            <label class="field-label">内容类型</label>
            <select v-model.number="publishForm.type" class="select">
              <option :value="1">漫步笔记</option>
              <option :value="2">门店评价</option>
              <option :value="3">路线攻略</option>
            </select>
          </div>
          <div>
            <label class="field-label">标题 *</label>
            <input
              v-model="publishForm.title"
              class="input"
              placeholder="例：安福路半日咖啡散步路线"
            />
          </div>
          <div>
            <label class="field-label">正文</label>
            <textarea
              v-model="publishForm.body"
              class="textarea"
              placeholder="分享沿途的真实体验、避坑建议或私藏小店..."
            />
          </div>
          <div>
            <label class="field-label">关联 POI ID（可选，逗号分隔）</label>
            <input v-model="publishForm.poiIdsText" class="input mono" placeholder="例如：1, 2, 3" />
          </div>
          <div class="modal-actions">
            <button type="button" class="btn btn-secondary" @click="showPublishModal = false">取消</button>
            <button type="submit" class="btn btn-primary" :disabled="publishing">
              {{ publishing ? '发布中...' : '发布笔记' }}
            </button>
          </div>
        </form>
      </div>
    </div>
  </div>
</template>

<style scoped>
.search-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px 8px 14px;
  margin-bottom: 12px;
}

.search-icon {
  color: var(--text-muted);
  flex-shrink: 0;
}

.search-input {
  flex: 1;
  border: none;
  outline: none;
  background: transparent;
  font-size: 14.5px;
  min-width: 0;
}

.quick-tags {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 20px;
}

.tag-hint {
  font-size: 12.5px;
  color: var(--text-muted);
}

.content-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.content-card {
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.content-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.meta-left {
  display: flex;
  gap: 8px;
}

.meta-id {
  font-size: 12px;
  color: var(--text-muted);
}

.content-title {
  margin: 2px 0 0;
  font-size: 18px;
  line-height: 1.35;
}

.content-body {
  margin: 0;
  font-size: 14.5px;
  color: var(--text-secondary);
  white-space: pre-wrap;
  line-height: 1.65;
}

.state-machine-bar {
  margin-top: 8px;
  padding-top: 12px;
  border-top: 1px dashed var(--border);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.sm-label {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-muted);
}

.sm-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.form-stack {
  display: flex;
  flex-direction: column;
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
  max-width: 520px;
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
</style>
