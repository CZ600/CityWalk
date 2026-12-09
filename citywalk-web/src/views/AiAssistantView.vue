<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref } from 'vue'
import { Sparkles, Send, Square, RotateCcw, Radio, Zap, AlertTriangle } from 'lucide-vue-next'
import { aiApi } from '@/api/services'
import { ApiError } from '@/api/client'
import { useAppStore } from '@/stores/user'
import { useToastStore } from '@/stores/toast'

interface ChatMessage {
  id: number
  role: 'user' | 'assistant'
  content: string
  mode?: 'stream' | 'sync'
  source?: 'agent' | 'fallback' | 'error'
  stageText?: string
  structuredData?: unknown
  streaming?: boolean
}

const appStore = useAppStore()
const toast = useToastStore()

const sessionId = ref(`web-${appStore.currentUid ?? 'guest'}-${Date.now().toString(36)}`)
const mode = ref<'stream' | 'sync'>('stream')
const input = ref('')
const sending = ref(false)
const messages = ref<ChatMessage[]>([])
const scrollBox = ref<HTMLElement | null>(null)
let stopStreamFn: (() => void) | null = null
let msgSeq = 1

const promptSuggestions = [
  '规划一条上海半日咖啡散步路线，预算 200 元',
  '周末带娃的半日行程，轻松不累',
  '帮我找附近评分高、安静适合看书的独立书店',
  '推荐附近人均 80 以内的特色餐饮'
]

function scrollToBottom() {
  nextTick(() => {
    if (scrollBox.value) {
      scrollBox.value.scrollTop = scrollBox.value.scrollHeight
    }
  })
}

function stopCurrentStream() {
  if (stopStreamFn) {
    stopStreamFn()
    stopStreamFn = null
  }
  sending.value = false
  const last = messages.value[messages.value.length - 1]
  if (last && last.streaming) {
    last.streaming = false
    last.stageText = '已手动停止'
  }
}

function resetSession() {
  stopCurrentStream()
  messages.value = []
  sessionId.value = `web-${appStore.currentUid ?? 'guest'}-${Date.now().toString(36)}`
  toast.info('已开启新对话会话')
}

async function sendMessage(preset?: string) {
  const text = (preset ?? input.value).trim()
  if (!text || sending.value) return
  input.value = ''
  sending.value = true

  messages.value.push({
    id: msgSeq++,
    role: 'user',
    content: text
  })

  const assistantMsg: ChatMessage = {
    id: msgSeq++,
    role: 'assistant',
    content: '',
    mode: mode.value,
    source: 'agent',
    stageText: mode.value === 'stream' ? '正在建立 SSE 流式连接...' : '正在等待智能体响应...',
    streaming: true
  }
  messages.value.push(assistantMsg)
  scrollToBottom()

  if (mode.value === 'sync') {
    try {
      const res = await aiApi.chat(text, sessionId.value)
      appStore.recordTraceId(res.traceId)
      assistantMsg.content = res.data.answer
      assistantMsg.source = res.data.source === 'fallback' ? 'fallback' : 'agent'
      assistantMsg.stageText =
        assistantMsg.source === 'fallback' ? '已自动触发静态模板降级' : '同步响应完成'
    } catch (err) {
      const msg = err instanceof ApiError ? err.message : 'AI 服务调用失败'
      assistantMsg.content = msg
      assistantMsg.source = 'error'
      assistantMsg.stageText = '请求异常'
      toast.error(msg, err instanceof ApiError ? err.traceId : null)
    } finally {
      assistantMsg.streaming = false
      sending.value = false
      scrollToBottom()
    }
    return
  }

  // SSE 流式模式
  stopStreamFn = aiApi.streamChat(text, sessionId.value, {
    onStage(stage) {
      if (stage.stage === 'started') {
        assistantMsg.stageText = 'Agent 已接单，正在路由意图...'
      } else if (stage.stage === 'agent') {
        assistantMsg.stageText = `正在执行 ${stage.agent || 'ReAct'} 规划...`
      } else if (stage.stage === 'done') {
        assistantMsg.stageText = '流式生成完成'
      }
      scrollToBottom()
    },
    onToken(token) {
      assistantMsg.content += token
      scrollToBottom()
    },
    onResult(payload) {
      assistantMsg.content = payload.answer || assistantMsg.content || '已为你找到以下推荐：'
      assistantMsg.structuredData = payload.data
      assistantMsg.stageText = `结构化找店完成 (${payload.agent || 'find_poi'})`
      scrollToBottom()
    },
    onFallback(fallbackText) {
      assistantMsg.source = 'fallback'
      assistantMsg.content = fallbackText || '当前 AI 助手繁忙，已切换为推荐模板路线。'
      assistantMsg.stageText = '上游不可用 · 已自动降级模板'
      scrollToBottom()
    },
    onError(errMsg) {
      assistantMsg.source = 'error'
      if (!assistantMsg.content) {
        assistantMsg.content = errMsg
      }
      assistantMsg.stageText = '流式链路异常'
      toast.error(errMsg)
      scrollToBottom()
    },
    onDone() {
      assistantMsg.streaming = false
      sending.value = false
      stopStreamFn = null
      scrollToBottom()
    }
  })
}

onBeforeUnmount(() => {
  if (stopStreamFn) stopStreamFn()
})
</script>

<template>
  <div class="page-container ai-page">
    <section class="page-header ai-header">
      <div>
        <h1 class="page-title">AI 行程向导</h1>
        <p class="page-subtitle">
          Java 21 虚拟线程 SSE 透传 + Python AgentScope ReAct 规划，链路异常自动降级
        </p>
      </div>
      <div class="ai-controls">
        <div class="mode-switch">
          <button
            class="mode-btn"
            :class="{ active: mode === 'stream' }"
            @click="mode = 'stream'"
            :disabled="sending"
          >
            <Radio :size="14" />
            <span>SSE 流式</span>
          </button>
          <button
            class="mode-btn"
            :class="{ active: mode === 'sync' }"
            @click="mode = 'sync'"
            :disabled="sending"
          >
            <Zap :size="14" />
            <span>同步模式</span>
          </button>
        </div>
        <button class="btn btn-secondary btn-sm" @click="resetSession">
          <RotateCcw :size="14" />
          <span>新对话</span>
        </button>
      </div>
    </section>

    <section class="card chat-shell">
      <div ref="scrollBox" class="chat-messages">
        <!-- 初始欢迎态 -->
        <div v-if="messages.length === 0" class="welcome-panel">
          <div class="welcome-icon">
            <Sparkles :size="26" />
          </div>
          <h2>今天想去城市哪里走走？</h2>
          <p>
            试试询问行程规划（走 ReAct 逐 Token 流式输出）或模糊找店（走工具检索）。即使未配置
            <code>MODEL_API_KEY</code>，也能看到后端的静态模板降级保护。
          </p>
          <div class="prompt-grid">
            <button
              v-for="p in promptSuggestions"
              :key="p"
              class="prompt-card"
              @click="sendMessage(p)"
            >
              <span>{{ p }}</span>
            </button>
          </div>
        </div>

        <!-- 消息流 -->
        <div
          v-for="m in messages"
          :key="m.id"
          class="msg-row"
          :class="m.role === 'user' ? 'msg-user' : 'msg-assistant'"
        >
          <div class="msg-bubble">
            <div v-if="m.role === 'assistant'" class="msg-meta">
              <span
                class="badge"
                :class="
                  m.source === 'fallback'
                    ? 'badge-amber'
                    : m.source === 'error'
                      ? 'badge-rose'
                      : 'badge-brand'
                "
              >
                <AlertTriangle v-if="m.source === 'fallback'" :size="12" />
                <Sparkles v-else :size="12" />
                {{
                  m.source === 'fallback'
                    ? '模板降级'
                    : m.source === 'error'
                      ? '调用异常'
                      : m.mode === 'stream'
                        ? 'SSE Agent'
                        : 'Sync Agent'
                }}
              </span>
              <span v-if="m.stageText" class="stage-text">{{ m.stageText }}</span>
            </div>

            <div class="msg-text">
              {{ m.content || (m.streaming ? '思考中...' : '') }}<span v-if="m.streaming" class="cursor" />
            </div>

            <pre v-if="m.structuredData" class="structured-box mono">{{
              JSON.stringify(m.structuredData, null, 2)
            }}</pre>
          </div>
        </div>
      </div>

      <!-- 输入区 -->
      <form class="chat-input-bar" @submit.prevent="sendMessage()">
        <input
          v-model="input"
          class="input chat-input"
          placeholder="输入你的漫步需求，如：规划一条半日咖啡路线..."
          :disabled="sending"
        />
        <button
          v-if="sending && mode === 'stream'"
          type="button"
          class="btn btn-secondary"
          @click="stopCurrentStream"
        >
          <Square :size="15" />
          <span>停止</span>
        </button>
        <button v-else type="submit" class="btn btn-primary" :disabled="sending || !input.trim()">
          <Send :size="15" />
          <span>发送</span>
        </button>
      </form>
    </section>
  </div>
</template>

<style scoped>
.ai-page {
  display: flex;
  flex-direction: column;
  height: 100vh;
  max-height: 100vh;
}

.ai-header {
  flex-shrink: 0;
  margin-bottom: 14px;
}

.ai-controls {
  display: flex;
  align-items: center;
  gap: 10px;
}

.mode-switch {
  display: inline-flex;
  padding: 3px;
  border-radius: 12px;
  background: var(--bg-subtle);
  border: 1px solid var(--border);
}

.mode-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: none;
  background: transparent;
  padding: 6px 11px;
  border-radius: 9px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--text-secondary);
  cursor: pointer;
}

.mode-btn.active {
  background: var(--bg-surface);
  color: var(--brand);
  box-shadow: var(--shadow-sm);
}

.chat-shell {
  flex: 1;
  min-height: 420px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.welcome-panel {
  margin: auto;
  max-width: 640px;
  text-align: center;
  padding: 12px 6px;
}

.welcome-icon {
  width: 52px;
  height: 52px;
  margin: 0 auto 14px;
  border-radius: 16px;
  background: var(--brand-soft);
  color: var(--brand);
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.welcome-panel h2 {
  margin: 0 0 8px;
  font-size: 20px;
}

.welcome-panel p {
  margin: 0 0 20px;
  font-size: 13.5px;
  color: var(--text-secondary);
}

.prompt-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  text-align: left;
}

.prompt-card {
  padding: 13px 14px;
  border-radius: 13px;
  border: 1px solid var(--border);
  background: var(--bg-page);
  font-size: 13.5px;
  line-height: 1.45;
  color: var(--text-primary);
  cursor: pointer;
  transition: border-color 0.15s ease, transform 0.15s ease;
}

.prompt-card:hover {
  border-color: var(--brand-border);
  transform: translateY(-1px);
}

.msg-row {
  display: flex;
}

.msg-user {
  justify-content: flex-end;
}

.msg-assistant {
  justify-content: flex-start;
}

.msg-bubble {
  max-width: 82%;
  padding: 13px 16px;
  border-radius: 16px;
  font-size: 14.5px;
  line-height: 1.65;
}

.msg-user .msg-bubble {
  background: var(--brand);
  color: #ffffff;
  border-bottom-right-radius: 4px;
}

.msg-assistant .msg-bubble {
  background: var(--bg-page);
  border: 1px solid var(--border);
  border-bottom-left-radius: 4px;
}

.msg-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.stage-text {
  font-size: 12px;
  color: var(--text-muted);
}

.msg-text {
  white-space: pre-wrap;
  word-break: break-word;
}

.cursor {
  display: inline-block;
  width: 7px;
  height: 15px;
  margin-left: 3px;
  vertical-align: -2px;
  background: var(--brand);
  animation: blink 1s steps(2) infinite;
}

@keyframes blink {
  50% {
    opacity: 0;
  }
}

.structured-box {
  margin: 12px 0 0;
  padding: 12px;
  border-radius: 10px;
  background: #18181b;
  color: #e4e4e7;
  font-size: 12px;
  overflow-x: auto;
}

.chat-input-bar {
  display: flex;
  gap: 10px;
  padding: 14px 16px;
  border-top: 1px solid var(--border);
  background: var(--bg-surface);
}

.chat-input {
  flex: 1;
}

@media (max-width: 899px) {
  .ai-page {
    height: calc(100dvh - 56px);
    max-height: calc(100dvh - 56px);
    padding-bottom: calc(var(--bottom-nav-height) + env(safe-area-inset-bottom) + 10px);
  }

  .prompt-grid {
    grid-template-columns: 1fr;
  }

  .msg-bubble {
    max-width: 92%;
  }
}
</style>
