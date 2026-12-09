<script setup lang="ts">
import { reactive, ref } from 'vue'
import { UserPlus, LogIn, LogOut, Shield, KeyRound, RefreshCw } from 'lucide-vue-next'
import { userApi } from '@/api/services'
import { ApiError } from '@/api/client'
import { PRESET_LOCATIONS, type UserRole } from '@/types/api'
import { useAppStore } from '@/stores/user'
import { useToastStore } from '@/stores/toast'

const appStore = useAppStore()
const toast = useToastStore()

const activeTab = ref<'login' | 'register'>('login')
const loggingIn = ref(false)
const registering = ref(false)
const syncing = ref(false)

const loginForm = reactive({
  phone: '',
  password: ''
})

const registerForm = reactive({
  phone: '',
  password: '',
  nickname: '',
  cityCode: appStore.location.cityCode,
  role: 'USER' as UserRole
})

const roleDescMap: Record<UserRole, string> = {
  USER: '普通用户：附近探索、领券、发布笔记、AI 行程',
  MERCHANT: '商户角色：含建券、核销、录入 POI 权限',
  ADMIN: '管理员：含内容审核状态机流转及全量管理权限'
}

async function handleLogin() {
  if (!/^1\d{10}$/.test(loginForm.phone.trim())) {
    toast.error('请输入 11 位中国大陆手机号')
    return
  }
  if (!loginForm.password) {
    toast.error('请输入密码')
    return
  }
  loggingIn.value = true
  try {
    const res = await userApi.login({
      phone: loginForm.phone.trim(),
      password: loginForm.password
    })
    appStore.setAuth(res.data)
    appStore.recordTraceId(res.traceId)
    toast.success(`登录成功！欢迎回来，${res.data.user.nickname || res.data.user.uid}`, res.traceId)
    loginForm.password = ''
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '登录失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    loggingIn.value = false
  }
}

async function handleRegister() {
  if (!/^1\d{10}$/.test(registerForm.phone.trim())) {
    toast.error('请输入 11 位中国大陆手机号')
    return
  }
  if (registerForm.password.length < 6) {
    toast.error('密码长度至少 6 位')
    return
  }
  registering.value = true
  try {
    const res = await userApi.register({
      phone: registerForm.phone.trim(),
      password: registerForm.password,
      nickname: registerForm.nickname.trim() || '城市漫步者',
      cityCode: registerForm.cityCode,
      role: registerForm.role
    })
    appStore.setAuth(res.data)
    appStore.recordTraceId(res.traceId)
    toast.success(`注册成功并已签发 JWT (${res.data.user.role})`, res.traceId)
    registerForm.phone = ''
    registerForm.password = ''
    registerForm.nickname = ''
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '注册失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    registering.value = false
  }
}

async function syncProfile() {
  if (!appStore.isLoggedIn) return
  syncing.value = true
  try {
    const res = await userApi.me()
    appStore.setUser(res.data)
    appStore.recordTraceId(res.traceId)
    toast.success('已同步当前登录账号信息 (/v1/users/me)', res.traceId)
  } catch (err) {
    toast.error(
      err instanceof ApiError ? err.message : '同步失败',
      err instanceof ApiError ? err.traceId : null
    )
  } finally {
    syncing.value = false
  }
}

function logout() {
  appStore.clearAuth()
  toast.info('已退出登录并清除本地 JWT')
}
</script>

<template>
  <div class="page-container">
    <section class="page-header">
      <div>
        <h1 class="page-title">账号与认证中心</h1>
        <p class="page-subtitle">
          HS256 JWT 无状态认证 + PBKDF2 加盐密码哈希 + RBAC 角色权限（USER / MERCHANT / ADMIN）
        </p>
      </div>
    </section>

    <!-- 当前身份概览 -->
    <section class="card profile-banner">
      <div class="avatar-lg" :class="{ guest: !appStore.isLoggedIn }">
        {{ appStore.isLoggedIn ? (appStore.currentUser?.nickname || '漫').slice(0, 1) : '?' }}
      </div>
      <div class="profile-info">
        <div class="profile-name-row">
          <h2>
            {{
              appStore.isLoggedIn
                ? appStore.currentUser?.nickname || `漫步者 #${appStore.currentUid}`
                : '未登录（游客浏览状态）'
            }}
          </h2>
          <span
            class="badge"
            :class="
              !appStore.isLoggedIn
                ? 'badge-neutral'
                : appStore.userRole === 'ADMIN'
                  ? 'badge-rose'
                  : appStore.userRole === 'MERCHANT'
                    ? 'badge-amber'
                    : 'badge-emerald'
            "
          >
            {{ appStore.isLoggedIn ? `角色: ${appStore.userRole}` : '未认证' }}
          </span>
        </div>
        <div class="profile-meta mono">
          <template v-if="appStore.isLoggedIn">
            <span>UID: {{ appStore.currentUid }}</span>
            <span v-if="appStore.currentUser?.cityCode">· 城市码: {{ appStore.currentUser.cityCode }}</span>
          </template>
          <span v-else>只读接口可匿名访问；领券、发布笔记、AI 对话、商户核销需登录</span>
        </div>
        <div v-if="appStore.token" class="hash-line mono">
          <KeyRound :size="14" />
          <span>JWT: {{ appStore.token.slice(0, 28) }}...</span>
        </div>
      </div>

      <div v-if="appStore.isLoggedIn" class="banner-actions">
        <button class="btn btn-secondary btn-sm" @click="syncProfile" :disabled="syncing">
          <RefreshCw :size="14" />
          <span>{{ syncing ? '校验中...' : '校验 Token' }}</span>
        </button>
        <button class="btn btn-secondary btn-sm" @click="logout">
          <LogOut :size="14" />
          <span>退出登录</span>
        </button>
      </div>
    </section>

    <div class="auth-card card">
      <div class="auth-tabs">
        <button
          class="tab-btn"
          :class="{ active: activeTab === 'login' }"
          @click="activeTab = 'login'"
        >
          <LogIn :size="16" />
          <span>密码登录</span>
        </button>
        <button
          class="tab-btn"
          :class="{ active: activeTab === 'register' }"
          @click="activeTab = 'register'"
        >
          <UserPlus :size="16" />
          <span>注册新账号</span>
        </button>
      </div>

      <!-- 登录表单 -->
      <form v-if="activeTab === 'login'" class="form-stack" @submit.prevent="handleLogin">
        <div>
          <label class="field-label">手机号</label>
          <input v-model="loginForm.phone" class="input mono" placeholder="13800138000" maxlength="11" />
        </div>
        <div>
          <label class="field-label">登录密码</label>
          <input
            v-model="loginForm.password"
            type="password"
            class="input"
            placeholder="请输入注册时设置的密码"
          />
        </div>
        <button type="submit" class="btn btn-primary" :disabled="loggingIn">
          {{ loggingIn ? '验密签发中...' : '登录并获取 JWT' }}
        </button>
      </form>

      <!-- 注册表单 -->
      <form v-else class="form-stack" @submit.prevent="handleRegister">
        <div class="two-col">
          <div>
            <label class="field-label">手机号 *（服务端仅存 SHA-256 哈希）</label>
            <input
              v-model="registerForm.phone"
              class="input mono"
              placeholder="13800138000"
              maxlength="11"
            />
          </div>
          <div>
            <label class="field-label">密码 *（6-64 位）</label>
            <input
              v-model="registerForm.password"
              type="password"
              class="input"
              placeholder="至少 6 位字符"
            />
          </div>
        </div>

        <div class="two-col">
          <div>
            <label class="field-label">昵称</label>
            <input v-model="registerForm.nickname" class="input" placeholder="例：梧桐区散步员" />
          </div>
          <div>
            <label class="field-label">常驻城市</label>
            <select v-model="registerForm.cityCode" class="select">
              <option v-for="loc in PRESET_LOCATIONS" :key="loc.name" :value="loc.cityCode">
                {{ loc.city }} ({{ loc.cityCode }})
              </option>
            </select>
          </div>
        </div>

        <div>
          <label class="field-label">账号角色（演示 RBAC 权限控制）</label>
          <select v-model="registerForm.role" class="select">
            <option value="USER">USER · 普通用户</option>
            <option value="MERCHANT">MERCHANT · 商户管理员</option>
            <option value="ADMIN">ADMIN · 平台管理员</option>
          </select>
          <div class="role-hint">{{ roleDescMap[registerForm.role] }}</div>
        </div>

        <button type="submit" class="btn btn-primary" :disabled="registering">
          {{ registering ? '注册签发中...' : '注册并自动登录' }}
        </button>
      </form>

      <div class="security-note">
        <Shield :size="16" />
        <span>
          安全机制：密码使用 PBKDF2WithHmacSHA256 加盐慢哈希入库；所有写接口强制从 JWT 解析身份，不再信任客户端传入的 UID。
        </span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.profile-banner {
  padding: 22px;
  margin-bottom: 20px;
  display: flex;
  align-items: center;
  gap: 18px;
  flex-wrap: wrap;
}

.avatar-lg {
  width: 60px;
  height: 60px;
  border-radius: 18px;
  background: linear-gradient(135deg, #0f766e, #14b8a6);
  color: #ffffff;
  font-size: 24px;
  font-weight: 800;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.avatar-lg.guest {
  background: var(--bg-muted);
  color: var(--text-secondary);
}

.profile-info {
  flex: 1;
  min-width: 220px;
}

.profile-name-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}

.profile-name-row h2 {
  margin: 0;
  font-size: 20px;
}

.profile-meta {
  margin-top: 6px;
  font-size: 13px;
  color: var(--text-secondary);
}

.hash-line {
  margin-top: 6px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-muted);
}

.banner-actions {
  display: flex;
  gap: 8px;
}

.auth-card {
  padding: 22px;
  max-width: 720px;
}

.auth-tabs {
  display: inline-flex;
  gap: 6px;
  padding: 4px;
  border-radius: 12px;
  background: var(--bg-subtle);
  margin-bottom: 18px;
}

.tab-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 16px;
  border: none;
  border-radius: 9px;
  background: transparent;
  font-size: 14px;
  font-weight: 600;
  color: var(--text-secondary);
  cursor: pointer;
}

.tab-btn.active {
  background: var(--bg-surface);
  color: var(--brand);
  box-shadow: var(--shadow-sm);
}

.form-stack {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.two-col {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 12px;
}

.role-hint {
  margin-top: 6px;
  font-size: 12.5px;
  color: var(--text-muted);
}

.security-note {
  margin-top: 18px;
  padding: 12px;
  border-radius: 12px;
  background: var(--brand-soft);
  color: var(--brand);
  font-size: 12.5px;
  display: flex;
  align-items: flex-start;
  gap: 8px;
}

@media (max-width: 640px) {
  .two-col {
    grid-template-columns: 1fr;
  }
}
</style>
