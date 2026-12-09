<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Compass, Ticket, BookOpen, Sparkles, User, MapPin } from 'lucide-vue-next'
import { useAppStore } from '@/stores/user'
import { useToastStore } from '@/stores/toast'
import ToastContainer from '@/components/ToastContainer.vue'

const route = useRoute()
const router = useRouter()
const appStore = useAppStore()
const toast = useToastStore()

const navItems = [
  { name: 'nearby', path: '/', label: '附近探索', shortLabel: '附近', icon: Compass },
  { name: 'coupons', path: '/coupons', label: '优惠抢券', shortLabel: '领券', icon: Ticket },
  { name: 'contents', path: '/contents', label: '城市笔记', shortLabel: '笔记', icon: BookOpen },
  { name: 'ai', path: '/ai', label: 'AI 向导', shortLabel: 'AI助手', icon: Sparkles },
  { name: 'profile', path: '/profile', label: '我的账号', shortLabel: '我的', icon: User }
]

const userDisplayName = computed(() => {
  if (!appStore.isLoggedIn) return '未登录 · 点击登录'
  return appStore.currentUser?.nickname || `漫步者 #${appStore.currentUid}`
})

function handleUnauthorized() {
  if (appStore.isLoggedIn) {
    appStore.clearAuth()
  }
  toast.info('登录凭证已失效或未登录，请前往「我的账号」登录')
}

onMounted(() => {
  window.addEventListener('citywalk:unauthorized', handleUnauthorized)
})

onBeforeUnmount(() => {
  window.removeEventListener('citywalk:unauthorized', handleUnauthorized)
})
</script>

<template>
  <div class="app-shell">
    <!-- 桌面端左侧导航栏 -->
    <aside class="desktop-sidebar">
      <div class="brand" @click="router.push('/')">
        <div class="brand-mark">
          <Compass :size="20" />
        </div>
        <div>
          <div class="brand-name">CityWalk</div>
          <div class="brand-tag">附近 3 公里的真实去处</div>
        </div>
      </div>

      <div class="location-pill" @click="router.push('/')">
        <MapPin :size="15" />
        <span>{{ appStore.location.name }}</span>
      </div>

      <nav class="side-nav" aria-label="主导航">
        <RouterLink
          v-for="item in navItems"
          :key="item.name"
          :to="item.path"
          class="side-nav-item"
          :class="{ active: route.name === item.name }"
        >
          <component :is="item.icon" :size="19" />
          <span>{{ item.label }}</span>
        </RouterLink>
      </nav>

      <div class="sidebar-footer">
        <button class="user-card" @click="router.push('/profile')">
          <div class="user-avatar" :class="{ guest: !appStore.isLoggedIn }">
            {{ appStore.isLoggedIn ? userDisplayName.slice(0, 1) : '?' }}
          </div>
          <div class="user-meta">
            <div class="user-name">{{ userDisplayName }}</div>
            <div class="user-uid mono">
              <template v-if="appStore.isLoggedIn">
                UID {{ appStore.currentUid }} · {{ appStore.userRole }}
              </template>
              <template v-else>游客浏览模式 (JWT 未签发)</template>
            </div>
          </div>
        </button>
        <div v-if="appStore.lastTraceId" class="trace-pill mono" title="最近一次接口全链路 TraceId">
          trace: {{ appStore.lastTraceId.slice(0, 12) }}
        </div>
      </div>
    </aside>

    <!-- 移动端顶部栏 -->
    <header class="mobile-header">
      <div class="mobile-brand" @click="router.push('/')">
        <span class="brand-mark sm"><Compass :size="16" /></span>
        <span class="brand-name sm">CityWalk</span>
      </div>
      <div class="mobile-actions">
        <button class="mobile-loc-btn" @click="router.push('/')">
          <MapPin :size="14" />
          <span>{{ appStore.location.city }}</span>
        </button>
        <button class="mobile-uid-btn" @click="router.push('/profile')">
          <span>{{ appStore.isLoggedIn ? appStore.userRole : '登录' }}</span>
        </button>
      </div>
    </header>

    <!-- 主内容区域 -->
    <main class="main-content">
      <RouterView />
    </main>

    <!-- 移动端底部 Tab 栏 -->
    <nav class="mobile-bottom-nav" aria-label="底部导航">
      <RouterLink
        v-for="item in navItems"
        :key="item.name"
        :to="item.path"
        class="bottom-tab"
        :class="{ active: route.name === item.name }"
      >
        <component :is="item.icon" :size="20" />
        <span>{{ item.shortLabel }}</span>
      </RouterLink>
    </nav>

    <ToastContainer />
  </div>
</template>

<style scoped>
.app-shell {
  min-height: 100vh;
  display: flex;
  background: var(--bg-page);
}

.desktop-sidebar {
  position: fixed;
  inset: 0 auto 0 0;
  width: var(--sidebar-width);
  background: var(--bg-surface);
  border-right: 1px solid var(--border);
  padding: 22px 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 18px;
  z-index: 40;
}

.brand {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 4px 6px;
  cursor: pointer;
}

.brand-mark {
  width: 38px;
  height: 38px;
  border-radius: 12px;
  background: linear-gradient(135deg, #0f766e, #14b8a6);
  color: #ffffff;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 6px 16px rgba(15, 118, 110, 0.24);
}

.brand-mark.sm {
  width: 30px;
  height: 30px;
  border-radius: 9px;
}

.brand-name {
  font-size: 18px;
  font-weight: 800;
  letter-spacing: -0.02em;
}

.brand-name.sm {
  font-size: 16px;
}

.brand-tag {
  font-size: 11.5px;
  color: var(--text-muted);
}

.location-pill {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 9px 12px;
  border-radius: 12px;
  background: var(--bg-subtle);
  color: var(--text-secondary);
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background 0.15s ease;
}

.location-pill:hover {
  background: var(--bg-muted);
}

.location-pill svg {
  color: var(--brand);
  flex-shrink: 0;
}

.side-nav {
  display: flex;
  flex-direction: column;
  gap: 5px;
  flex: 1;
}

.side-nav-item {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 11px 13px;
  border-radius: 12px;
  font-size: 14.5px;
  font-weight: 600;
  color: var(--text-secondary);
  transition: all 0.15s ease;
}

.side-nav-item:hover {
  background: var(--bg-subtle);
  color: var(--text-primary);
}

.side-nav-item.active {
  background: var(--brand-soft);
  color: var(--brand);
}

.sidebar-footer {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 12px;
  border-top: 1px solid var(--border);
}

.user-card {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--bg-page);
  cursor: pointer;
  text-align: left;
  transition: border-color 0.15s ease;
}

.user-card:hover {
  border-color: var(--brand-border);
}

.user-avatar {
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: var(--brand);
  color: #ffffff;
  font-weight: 700;
  font-size: 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.user-avatar.guest {
  background: var(--bg-muted);
  color: var(--text-secondary);
}

.user-meta {
  min-width: 0;
}

.user-name {
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.user-uid {
  font-size: 11px;
  color: var(--text-muted);
}

.trace-pill {
  font-size: 11px;
  color: var(--text-muted);
  padding: 0 6px;
}

.main-content {
  flex: 1;
  min-width: 0;
  margin-left: var(--sidebar-width);
}

.mobile-header,
.mobile-bottom-nav {
  display: none;
}

@media (max-width: 899px) {
  .app-shell {
    flex-direction: column;
  }

  .desktop-sidebar {
    display: none;
  }

  .main-content {
    margin-left: 0;
    padding-top: 56px;
  }

  .mobile-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    position: fixed;
    top: 0;
    left: 0;
    right: 0;
    height: 56px;
    padding: 0 14px;
    background: rgba(255, 255, 255, 0.9);
    backdrop-filter: blur(12px);
    border-bottom: 1px solid var(--border);
    z-index: 40;
  }

  .mobile-brand {
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .mobile-actions {
    display: flex;
    align-items: center;
    gap: 8px;
  }

  .mobile-loc-btn,
  .mobile-uid-btn {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    height: 32px;
    padding: 0 10px;
    border-radius: 999px;
    border: 1px solid var(--border);
    background: var(--bg-page);
    font-size: 12px;
    font-weight: 600;
    color: var(--text-secondary);
  }

  .mobile-loc-btn svg {
    color: var(--brand);
  }

  .mobile-bottom-nav {
    display: grid;
    grid-template-columns: repeat(5, 1fr);
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    height: calc(var(--bottom-nav-height) + env(safe-area-inset-bottom));
    padding-bottom: env(safe-area-inset-bottom);
    background: rgba(255, 255, 255, 0.94);
    backdrop-filter: blur(14px);
    border-top: 1px solid var(--border);
    z-index: 45;
  }

  .bottom-tab {
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 3px;
    font-size: 11px;
    font-weight: 600;
    color: var(--text-muted);
  }

  .bottom-tab.active {
    color: var(--brand);
  }
}
</style>
