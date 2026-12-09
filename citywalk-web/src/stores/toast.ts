import { defineStore } from 'pinia'
import { ref } from 'vue'

export interface ToastItem {
  id: number
  type: 'success' | 'error' | 'info'
  message: string
  traceId?: string | null
}

export const useToastStore = defineStore('toast', () => {
  const items = ref<ToastItem[]>([])
  let seq = 1

  function push(type: ToastItem['type'], message: string, traceId?: string | null, duration = 3600) {
    const id = seq++
    items.value.push({ id, type, message, traceId })
    window.setTimeout(() => remove(id), duration)
  }

  function remove(id: number) {
    items.value = items.value.filter((t) => t.id !== id)
  }

  return {
    items,
    success: (msg: string, traceId?: string | null) => push('success', msg, traceId),
    error: (msg: string, traceId?: string | null) => push('error', msg, traceId, 4800),
    info: (msg: string, traceId?: string | null) => push('info', msg, traceId),
    remove
  }
})
