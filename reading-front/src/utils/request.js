import axios from 'axios'
import { ElMessage } from 'element-plus'

const request = axios.create({
  baseURL: '/api',   // vite proxy 代理到 http://127.0.0.1:8000/api
  timeout: 1800000,  // 摘要/问答模型最长等待 30min
  withCredentials: true
})

// 从 cookie 中读取 csrftoken
function getCsrfToken() {
  const match = document.cookie.match(/csrftoken=([^;]+)/)
  return match ? match[1] : null
}

let csrfRefreshPromise = null

async function ensureCsrfToken(force = false) {
  if (!force) {
    const exists = getCsrfToken()
    if (exists) return exists
  }

  if (!csrfRefreshPromise) {
    csrfRefreshPromise = axios.get('/api/csrf/', { withCredentials: true })
      .finally(() => { csrfRefreshPromise = null })
  }

  await csrfRefreshPromise
  return getCsrfToken()
}

// 请求拦截：POST/PUT/PATCH/DELETE 自动带 CSRF Token
request.interceptors.request.use(async config => {
  const unsafe = ['post', 'put', 'patch', 'delete']
  if (unsafe.includes((config.method || '').toLowerCase())) {
    await ensureCsrfToken()
    const token = getCsrfToken()
    if (token) config.headers['X-CSRFToken'] = token
  }
  return config
})

// 响应拦截：统一解包 data，处理登录态与鉴权异常
request.interceptors.response.use(
  response => response.data,
  async error => {
    const status = error.response?.status
    const detail = String(error.response?.data?.detail || '')
    const msg = String(error.response?.data?.msg || '')
    const original = error.config || {}
    const requestPath = String(original.url || '')
    const isAuthEndpoint = /\/login\/?$|\/register\/?$/.test(requestPath)
    const isCsrfEndpoint = /\/csrf\/?$/.test(requestPath)
    const isMultipart = !!(original.headers && String(original.headers['Content-Type'] || original.headers['content-type'] || '').includes('multipart/form-data'))
    const isSilentEndpoint = isCsrfEndpoint
      || /\/user\/info\/?$/.test(requestPath)
      || /\/book\/bookshelf\/?$/.test(requestPath)
      || /\/book\/trash\/list\/?$/.test(requestPath)

    if (!error.response && (isSilentEndpoint || !requestPath)) {
      return Promise.reject(error)
    }

    // 会话还在但 CSRF 丢失时：刷新 token 后重试一次
    if (status === 403 && /csrf/i.test(detail) && !original._csrfRetried) {
      try {
        original._csrfRetried = true
        await ensureCsrfToken(true)
        const token = getCsrfToken()
        if (token) {
          original.headers = original.headers || {}
          original.headers['X-CSRFToken'] = token
        }
        return request(original)
      } catch {
        // 失败则继续走统一错误处理
      }
    }

    const isAuth403 = status === 403 && /authentication credentials|not authenticated|请先登录/i.test(detail + msg)

    // DRF：未登录通常是 403（鉴权失败）或 401（凭证无效）
    if ((status === 401 || isAuth403) && !isAuthEndpoint) {
      localStorage.removeItem('isLogin')
      localStorage.removeItem('userInfo')
      window.location.href = '/login'
    } else if (!isCsrfEndpoint && !isSilentEndpoint) {
      // 避免 csrf 失败噪音；上传类请求仅显示后端 msg
      if (isMultipart && error.response?.data?.msg) {
        ElMessage.error(error.response.data.msg)
      } else {
        ElMessage.error(error.response?.data?.msg || error.response?.data?.detail || '请求失败')
      }
    }
    return Promise.reject(error)
  }
)

export default request
