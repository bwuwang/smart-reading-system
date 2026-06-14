import { createRouter, createWebHistory } from 'vue-router'
import Login from '../views/Login.vue'
import Register from '../views/Register.vue'
import Bookshelf from '../views/Bookshelf.vue'
import ReadBook from '../views/ReadBook.vue'
import Summary from '../views/Summary.vue'

const routes = [
  { path: '/', redirect: '/login' },
  { path: '/login', name: 'Login', component: Login },
  { path: '/register', name: 'Register', component: Register },
  { path: '/bookshelf', name: 'Bookshelf', component: Bookshelf },
  { path: '/read/:bookId', name: 'ReadBook', component: ReadBook },
  { path: '/summary', name: 'Summary', component: Summary }
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ top: 0, behavior: 'smooth' })
})

// 路由守卫：未登录无法访问书架
router.beforeEach((to) => {
  const isLogin = localStorage.getItem('isLogin')
  if (to.name !== 'Login' && to.name !== 'Register' && !isLogin) {
    return { name: 'Login' }
  }
  return true
})

export default router
