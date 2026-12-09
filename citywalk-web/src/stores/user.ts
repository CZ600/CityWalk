import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import {
  PRESET_LOCATIONS,
  type AuthResult,
  type PresetLocation,
  type UserEntity,
  type UserRole
} from '@/types/api'

const STORAGE_USER_KEY = 'citywalk_current_user'
const STORAGE_TOKEN_KEY = 'citywalk_auth_token'
const STORAGE_LOC_KEY = 'citywalk_current_location'

function loadSavedUser(): UserEntity | null {
  try {
    const raw = localStorage.getItem(STORAGE_USER_KEY)
    return raw ? (JSON.parse(raw) as UserEntity) : null
  } catch {
    return null
  }
}

function loadSavedToken(): string | null {
  try {
    return localStorage.getItem(STORAGE_TOKEN_KEY)
  } catch {
    return null
  }
}

function loadSavedLocation(): PresetLocation {
  try {
    const raw = localStorage.getItem(STORAGE_LOC_KEY)
    if (raw) return JSON.parse(raw) as PresetLocation
  } catch {
    // ignore
  }
  return PRESET_LOCATIONS[0]
}

export const useAppStore = defineStore('app', () => {
  const currentUser = ref<UserEntity | null>(loadSavedUser())
  const token = ref<string | null>(loadSavedToken())
  const location = ref<PresetLocation>(loadSavedLocation())
  const lastTraceId = ref<string | null>(null)

  const isLoggedIn = computed(() => Boolean(token.value && currentUser.value))
  const currentUid = computed(() => currentUser.value?.uid ?? null)
  const userRole = computed<UserRole>(() => {
    const r = currentUser.value?.role?.toUpperCase()
    if (r === 'MERCHANT' || r === 'ADMIN') return r
    return 'USER'
  })

  function setAuth(result: AuthResult) {
    token.value = result.token
    currentUser.value = result.user
    localStorage.setItem(STORAGE_TOKEN_KEY, result.token)
    localStorage.setItem(STORAGE_USER_KEY, JSON.stringify(result.user))
  }

  function setUser(user: UserEntity | null) {
    currentUser.value = user
    if (user) {
      localStorage.setItem(STORAGE_USER_KEY, JSON.stringify(user))
    } else {
      localStorage.removeItem(STORAGE_USER_KEY)
    }
  }

  function clearAuth() {
    token.value = null
    currentUser.value = null
    localStorage.removeItem(STORAGE_TOKEN_KEY)
    localStorage.removeItem(STORAGE_USER_KEY)
  }

  function hasRole(...roles: UserRole[]): boolean {
    return isLoggedIn.value && roles.includes(userRole.value)
  }

  function setLocation(loc: PresetLocation) {
    location.value = loc
    localStorage.setItem(STORAGE_LOC_KEY, JSON.stringify(loc))
  }

  function recordTraceId(traceId?: string | null) {
    if (traceId) {
      lastTraceId.value = traceId
    }
  }

  return {
    currentUser,
    token,
    currentUid,
    userRole,
    isLoggedIn,
    location,
    lastTraceId,
    setAuth,
    setUser,
    clearAuth,
    hasRole,
    setLocation,
    recordTraceId
  }
})
