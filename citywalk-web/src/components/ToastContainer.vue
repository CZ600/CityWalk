<script setup lang="ts">
import { useToastStore } from '@/stores/toast'
import { CheckCircle2, AlertCircle, Info, X } from 'lucide-vue-next'

const toast = useToastStore()
</script>

<template>
  <div class="toast-stack" aria-live="polite">
    <TransitionGroup name="toast">
      <div
        v-for="item in toast.items"
        :key="item.id"
        class="toast-item"
        :class="`toast-${item.type}`"
      >
        <CheckCircle2 v-if="item.type === 'success'" :size="18" class="toast-icon" />
        <AlertCircle v-else-if="item.type === 'error'" :size="18" class="toast-icon" />
        <Info v-else :size="18" class="toast-icon" />
        <div class="toast-body">
          <div class="toast-msg">{{ item.message }}</div>
          <div v-if="item.traceId" class="toast-trace mono">traceId: {{ item.traceId }}</div>
        </div>
        <button class="toast-close" @click="toast.remove(item.id)" aria-label="关闭提示">
          <X :size="15" />
        </button>
      </div>
    </TransitionGroup>
  </div>
</template>

<style scoped>
.toast-stack {
  position: fixed;
  top: 18px;
  right: 18px;
  z-index: 1000;
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-width: 380px;
  width: calc(100vw - 32px);
  pointer-events: none;
}

.toast-item {
  pointer-events: auto;
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 14px;
  border-radius: 14px;
  background: #18181b;
  color: #ffffff;
  box-shadow: var(--shadow-lg);
  font-size: 13.5px;
}

.toast-success .toast-icon {
  color: #34d399;
}

.toast-error .toast-icon {
  color: #f87171;
}

.toast-info .toast-icon {
  color: #60a5fa;
}

.toast-icon {
  flex-shrink: 0;
  margin-top: 2px;
}

.toast-body {
  flex: 1;
  min-width: 0;
}

.toast-msg {
  line-height: 1.45;
  word-break: break-word;
}

.toast-trace {
  margin-top: 3px;
  font-size: 11px;
  color: #a1a1aa;
}

.toast-close {
  border: none;
  background: transparent;
  color: #a1a1aa;
  cursor: pointer;
  padding: 2px;
  display: inline-flex;
}

.toast-close:hover {
  color: #ffffff;
}

.toast-enter-active,
.toast-leave-active {
  transition: all 0.22s ease;
}

.toast-enter-from,
.toast-leave-to {
  opacity: 0;
  transform: translateY(-8px) scale(0.97);
}

@media (max-width: 899px) {
  .toast-stack {
    top: 12px;
    right: 50%;
    transform: translateX(50%);
  }
}
</style>
