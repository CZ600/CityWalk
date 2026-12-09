import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/',
      name: 'nearby',
      component: () => import('@/views/NearbyView.vue'),
      meta: { title: '附近探索' }
    },
    {
      path: '/coupons',
      name: 'coupons',
      component: () => import('@/views/CouponsView.vue'),
      meta: { title: '优惠抢券' }
    },
    {
      path: '/contents',
      name: 'contents',
      component: () => import('@/views/ContentsView.vue'),
      meta: { title: '城市笔记' }
    },
    {
      path: '/ai',
      name: 'ai',
      component: () => import('@/views/AiAssistantView.vue'),
      meta: { title: 'AI 行程向导' }
    },
    {
      path: '/profile',
      name: 'profile',
      component: () => import('@/views/ProfileView.vue'),
      meta: { title: '我的' }
    }
  ],
  scrollBehavior() {
    return { top: 0 }
  }
})

export default router
