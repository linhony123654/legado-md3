import { createWebHashHistory, createRouter } from 'vue-router'
import { isStandaloneReader } from '@/api/standalone'

export const bookRoutes = [
  {
    path: '/',
    name: 'shelf',
    component: () => import('../views/BookShelf.vue'),
  },
  {
    path: '/chapter/:id?',
    name: 'chapter',
    component: () => import('../views/BookChapter.vue'),
  },
  ...(isStandaloneReader ? [{
    path: '/book/:id',
    name: 'book',
    component: () => import('../views/StandaloneBookHome.vue'),
  }] : []),
]

const router = createRouter({
  // mode: "history",
  history: createWebHashHistory(),
  routes: bookRoutes,
})

export default router
