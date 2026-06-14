<template>
  <div class="login-page">
    <div class="brand-panel">
      <div class="brand-inner">
        <div class="brand-icon">📚</div>
        <h1 class="brand-title">智能阅读系统</h1>
        <p class="brand-sub">Deep Learning · Smart Reading</p>
        <div class="feature-list">
          <div class="feat"><el-icon class="feat-icon"><CircleCheck /></el-icon>传统阅读管理</div>
          <div class="feat"><el-icon class="feat-icon"><CircleCheck /></el-icon>语义检索</div>
          <div class="feat"><el-icon class="feat-icon"><CircleCheck /></el-icon>检索增强的抽取式问答以及原文证据高亮</div>
          <div class="feat"><el-icon class="feat-icon"><CircleCheck /></el-icon>Pegasus 摘要生成</div>
        </div>
      </div>
    </div>
    <div class="form-panel">
      <div class="form-card">
        <h2 class="form-title">欢迎回来</h2>
        <p class="form-sub">登录账号，继续你的阅读之旅</p>
        <el-form :model="form" :rules="rules" ref="formRef" size="large" class="the-form">
          <el-form-item prop="username">
            <el-input v-model="form.username" placeholder="用户名" clearable>
              <template #prefix><el-icon><User /></el-icon></template>
            </el-input>
          </el-form-item>
          <el-form-item prop="password">
            <el-input v-model="form.password" type="password" placeholder="密码" show-password @keyup.enter="handleLogin">
              <template #prefix><el-icon><Lock /></el-icon></template>
            </el-input>
          </el-form-item>
          <el-button class="submit-btn" type="primary" :loading="loading" @click="handleLogin">
            登&nbsp;&nbsp;录
          </el-button>
        </el-form>
        <div class="form-footer">还没有账号？<router-link to="/register">立即注册 →</router-link></div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import request from '../utils/request'

const router = useRouter()
const formRef = ref(null)
const loading = ref(false)
const form = ref({ username: '', password: '' })
const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

async function handleLogin() {
  await formRef.value.validate(async valid => {
    if (!valid) return
    loading.value = true
    try {
      const res = await request.post('/login/', form.value)
      if (res.code === 200) {
        ElMessage.success('登录成功')
        localStorage.setItem('isLogin', 'true')
        localStorage.setItem('userInfo', JSON.stringify(res.data))
        await request.get('/csrf/')
        router.push('/bookshelf')
      } else {
        ElMessage.error(res.msg || '登录失败')
      }
    } catch (error) {
      if (error?.response?.data?.msg) {
        ElMessage.error(error.response.data.msg)
      } else if (error?.response?.data?.detail) {
        ElMessage.error(error.response.data.detail)
      } else {
        ElMessage.error('网络错误，请确认后端服务已启动')
      }
    } finally {
      loading.value = false
    }
  })
}
</script>

<style scoped>
.login-page { display: flex; min-height: 100vh; }
.brand-panel {
  flex: 1;
  background: linear-gradient(145deg, #1a1a2e 0%, #16213e 40%, #0f3460 70%, #1e3c72 100%);
  display: flex; align-items: center; justify-content: center;
  padding: 60px 40px;
}
.brand-inner { color: #fff; text-align: center; max-width: 380px; }
.brand-icon { font-size: 80px; margin-bottom: 24px; filter: drop-shadow(0 6px 16px rgba(0,0,0,0.4)); }
.brand-title { font-size: 34px; font-weight: 800; letter-spacing: 3px; margin-bottom: 8px; }
.brand-sub { font-size: 13px; opacity: 0.65; letter-spacing: 5px; margin-bottom: 48px; text-transform: uppercase; }
.feature-list { text-align: left; }
.feat {
  display: flex; align-items: center; gap: 12px;
  font-size: 15px; padding: 12px 18px; margin-bottom: 10px;
  background: rgba(255,255,255,0.08);
  border: 1px solid rgba(255,255,255,0.12);
  border-radius: 12px; backdrop-filter: blur(6px);
}
.feat-icon { color: #67d7a5; font-size: 16px; flex-shrink: 0; }
.form-panel {
  flex: 0 0 480px;
  display: flex; align-items: center; justify-content: center;
  background: #fff; padding: 60px 48px;
}
.form-card { width: 100%; }
.form-title { font-size: 30px; font-weight: 800; color: #1a202c; margin-bottom: 8px; }
.form-sub { font-size: 14px; color: #718096; margin-bottom: 36px; }
.the-form :deep(.el-form-item) { margin-bottom: 22px; }
.the-form :deep(.el-input__wrapper) {
  border-radius: 10px; padding: 6px 14px;
  box-shadow: 0 0 0 1px #e2e8f0; transition: box-shadow .2s;
}
.the-form :deep(.el-input__wrapper:hover) { box-shadow: 0 0 0 1px #4f7cff; }
.the-form :deep(.el-input__wrapper.is-focus) { box-shadow: 0 0 0 2px #4f7cff40; }
.submit-btn {
  width: 100%; height: 50px; font-size: 16px; font-weight: 600;
  border-radius: 12px; margin-top: 8px; letter-spacing: 6px; border: none;
  background: linear-gradient(135deg, #1e3c72, #4f7cff);
  box-shadow: 0 6px 20px rgba(79,124,255,0.35);
  transition: box-shadow .2s, opacity .2s;
}
.submit-btn:hover { opacity: 0.92; box-shadow: 0 8px 28px rgba(79,124,255,0.45); }
.form-footer { text-align: center; margin-top: 28px; font-size: 14px; color: #a0aec0; }
.form-footer a { color: #4f7cff; font-weight: 600; text-decoration: none; }
.form-footer a:hover { text-decoration: underline; }
@media (max-width: 800px) { .brand-panel { display: none; } .form-panel { flex: 1; } }
</style>
