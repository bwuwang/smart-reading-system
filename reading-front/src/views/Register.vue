<template>
  <div class="login-page">
    <div class="brand-panel">
      <div class="brand-inner">
        <div class="brand-icon">📖</div>
        <h1 class="brand-title">加入我们</h1>
        <p class="brand-sub">Smart · Personalized · Efficient</p>
        <div class="steps">
          <div class="step"><span class="step-num">01</span><div><b>创建账号</b><p>注册个人账号，开始使用</p></div></div>
          <div class="step"><span class="step-num">02</span><div><b>导入书籍</b><p>上传本地 TXT 书籍到书架</p></div></div>
          <div class="step"><span class="step-num">03</span><div><b>智能阅读</b><p>BERT 摘要 + 个性化推荐</p></div></div>
        </div>
      </div>
    </div>
    <div class="form-panel">
      <div class="form-card">
        <h2 class="form-title">创建账号</h2>
        <p class="form-sub">填写信息，开启你的智能阅读之旅</p>
        <el-form :model="form" :rules="rules" ref="formRef" size="large" class="the-form">
          <el-form-item prop="username">
            <el-input v-model="form.username" placeholder="用户名（至少2位）" clearable>
              <template #prefix><el-icon><User /></el-icon></template>
            </el-input>
          </el-form-item>
          <el-form-item prop="email">
            <el-input v-model="form.email" placeholder="邮箱地址" clearable>
              <template #prefix><el-icon><Message /></el-icon></template>
            </el-input>
          </el-form-item>
          <el-form-item prop="password">
            <el-input v-model="form.password" type="password" placeholder="密码（至少6位）" show-password>
              <template #prefix><el-icon><Lock /></el-icon></template>
            </el-input>
          </el-form-item>
          <el-form-item prop="password2">
            <el-input v-model="form.password2" type="password" placeholder="确认密码" show-password @keyup.enter="handleRegister">
              <template #prefix><el-icon><Lock /></el-icon></template>
            </el-input>
          </el-form-item>
          <el-button class="submit-btn" type="primary" :loading="loading" @click="handleRegister">
            立即注册
          </el-button>
        </el-form>
        <div class="form-footer">已有账号？<router-link to="/login">← 返回登录</router-link></div>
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
const form = ref({ username: '', email: '', password: '', password2: '' })
const rules = {
  username: [{ required: true, min: 2, message: '用户名至少2位', trigger: 'blur' }],
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' },
  ],
  password: [{ required: true, min: 6, message: '密码至少6位', trigger: 'blur' }],
  password2: [
    { required: true, message: '请确认密码', trigger: 'blur' },
    {
      validator: (rule, value, cb) => {
        value !== form.value.password ? cb(new Error('两次密码不一致')) : cb()
      }, trigger: 'blur'
    },
  ],
}

async function handleRegister() {
  await formRef.value.validate(async valid => {
    if (!valid) return
    loading.value = true
    try {
      const res = await request.post('/register/', form.value)
      if (res.code === 200) {
        ElMessage.success('注册成功，请登录')
        router.push('/login')
      } else {
        ElMessage.error(res.msg || '注册失败')
      }
    } catch {
      ElMessage.error('网络错误')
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
  background: linear-gradient(145deg, #0f3460 0%, #16213e 50%, #1a1a2e 100%);
  display: flex; align-items: center; justify-content: center;
  padding: 60px 40px;
}
.brand-inner { color: #fff; text-align: center; max-width: 380px; }
.brand-icon { font-size: 80px; margin-bottom: 24px; filter: drop-shadow(0 6px 16px rgba(0,0,0,0.4)); }
.brand-title { font-size: 34px; font-weight: 800; letter-spacing: 3px; margin-bottom: 8px; }
.brand-sub { font-size: 13px; opacity: 0.65; letter-spacing: 4px; margin-bottom: 48px; }
.steps { text-align: left; }
.step {
  display: flex; align-items: flex-start; gap: 16px;
  padding: 14px 18px; margin-bottom: 12px;
  background: rgba(255,255,255,0.08);
  border: 1px solid rgba(255,255,255,0.12);
  border-radius: 12px;
}
.step-num { font-size: 28px; font-weight: 900; color: rgba(255,255,255,0.2); line-height: 1; flex-shrink: 0; }
.step b { display: block; font-size: 14px; margin-bottom: 2px; }
.step p { font-size: 12px; opacity: 0.65; margin: 0; }
.form-panel {
  flex: 0 0 480px;
  display: flex; align-items: center; justify-content: center;
  background: #fff; padding: 60px 48px;
}
.form-card { width: 100%; }
.form-title { font-size: 30px; font-weight: 800; color: #1a202c; margin-bottom: 8px; }
.form-sub { font-size: 14px; color: #718096; margin-bottom: 32px; }
.the-form :deep(.el-form-item) { margin-bottom: 18px; }
.the-form :deep(.el-input__wrapper) {
  border-radius: 10px; padding: 6px 14px;
  box-shadow: 0 0 0 1px #e2e8f0; transition: box-shadow .2s;
}
.the-form :deep(.el-input__wrapper:hover) { box-shadow: 0 0 0 1px #4f7cff; }
.the-form :deep(.el-input__wrapper.is-focus) { box-shadow: 0 0 0 2px #4f7cff40; }
.submit-btn {
  width: 100%; height: 50px; font-size: 16px; font-weight: 600;
  border-radius: 12px; margin-top: 8px; letter-spacing: 4px; border: none;
  background: linear-gradient(135deg, #0f3460, #4f7cff);
  box-shadow: 0 6px 20px rgba(79,124,255,0.35);
}
.submit-btn:hover { opacity: 0.92; }
.form-footer { text-align: center; margin-top: 24px; font-size: 14px; color: #a0aec0; }
.form-footer a { color: #4f7cff; font-weight: 600; text-decoration: none; }
.form-footer a:hover { text-decoration: underline; }
@media (max-width: 800px) { .brand-panel { display: none; } .form-panel { flex: 1; } }
</style>