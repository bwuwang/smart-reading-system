<template>
  <div class="app-shell">
    <header class="topbar">
      <div class="brand">智能阅读系统</div>
      <div class="top-actions">
        <span class="uname">{{ userInfo.username || '游客' }}</span>
        <el-button size="small" type="danger" plain @click="logout">退出</el-button>
      </div>
    </header>

    <div class="shell-body">
      <aside class="left-panel">
        <div class="panel-title">对话历史</div>
        <div class="session-list">
          <div
            v-for="s in chatSessions"
            :key="s.id"
            :class="['session-item', { active: s.id === activeSessionId }]"
            @click="activeSessionId = s.id"
          >
            <div class="session-title">{{ s.title }}</div>
            <div class="session-meta">{{ s.time }}</div>
          </div>
        </div>
      </aside>

      <main class="center-panel">
        <div class="toolbar">
          <el-input
            v-model="searchQuery"
            placeholder="搜索书名或作者"
            clearable
            class="search-input"
          >
            <template #prefix><el-icon><Search /></el-icon></template>
          </el-input>
          <el-select v-model="activeCategory" placeholder="选择分类" style="width:140px" clearable>
            <el-option v-for="cat in categories" :key="cat" :label="cat" :value="cat" />
          </el-select>
        <div class="toolbar-btns">
          <el-button v-if="!showTrash" type="primary" @click="showImport = true">
            <el-icon><Upload /></el-icon> 导入书籍
          </el-button>
          <el-button v-if="!showTrash" plain @click="openFavorites">
            <el-icon><Star /></el-icon> 收藏夹
          </el-button>
          <el-button v-if="!showTrash" plain @click="openTrash">
            <el-icon><Delete /></el-icon> 回收站
          </el-button>
          <el-button v-else-if="showTrash && trashSelectMode" plain @click="toggleTrashSelectMode">
            <el-icon><Checked /></el-icon> 取消选择
          </el-button>
          <el-button v-else-if="showTrash" plain @click="toggleTrashSelectMode">
            <el-icon><Checked /></el-icon> 批量删除
          </el-button>
          <el-button v-else type="primary" @click="handleTrashBtnClick()">
            <el-icon><Checked /></el-icon> {{ trashSelectMode && selectedTrashIds.size > 0 ? `批量恢复(${selectedTrashIds.size})` : '批量恢复' }}
          </el-button>
          <el-button :loading="recommending" @click="fetchRecommend">
            <el-icon><MagicStick /></el-icon> 智能推荐
          </el-button>
          <el-button v-if="showTrash || showFavorites" plain @click="(showTrash = false, showFavorites = false)">
            返回书架
          </el-button>
          <el-button v-else-if="selectMode" plain @click="toggleSelectMode">
            <el-icon><Checked /></el-icon> 取消选择
          </el-button>
          <el-button v-else plain @click="toggleSelectMode">
            <el-icon><Checked /></el-icon> 批量删除
          </el-button>
          <el-button v-if="showTrash && trashSelectMode && selectedTrashIds.size" type="danger" @click="deleteSelectedTrash">
            删除所选
          </el-button>
          <el-button v-if="!showTrash && selectMode && selectedIds.size" type="danger" @click="deleteSelected">
            删除所选
          </el-button>
        </div>
        </div>

        <div class="section-header">
          <h3>{{ showFavorites ? '收藏夹' : (showTrash ? '回收书架' : '我的书架') }}</h3>
          <span v-if="!showTrash && !showFavorites" class="count-badge">{{ filteredBooks.length }} 本</span>
          <span v-else-if="showFavorites" class="count-badge">{{ filteredFavorites.length }} 本</span>
          <span v-else class="count-badge">最多 30 本 · 7 天 · 空闲 {{ trashFreeSlots }} 本</span>
        </div>

        <div v-if="!showTrash && !showFavorites && loading" class="skeleton-wrap">
          <el-skeleton :rows="2" animated v-for="i in 4" :key="i" style="width:150px" />
        </div>
        <el-empty v-else-if="!showTrash && !showFavorites && filteredBooks.length === 0" description="书架空空如也" :image-size="120" />
        <TransitionGroup v-else-if="!showTrash && !showFavorites" name="book-list" tag="div" class="book-grid">
          <div
            v-for="book in filteredBooks"
            :key="book.id"
            class="book-card"
            draggable="true"
            @dragstart="onDragStart(book)"
            @dragend="onDragEnd"
            @click="onBookClick(book.id)"
          >
            <div v-if="selectMode" class="select-badge" @click.stop="toggleSelect(book.id)">
              <el-icon v-if="selectedIds.has(book.id)"><Check /></el-icon>
            </div>
            <div class="cover" :style="{ background: getCoverGrad(book.book_name, book.category) }">
              <span class="cover-char">{{ book.book_name.charAt(0) }}</span>
              <img v-if="book.cover_url" :src="book.cover_url" :alt="book.book_name" class="cover-img" />
            </div>
            <div class="book-info">
              <div class="book-head">
                <div class="book-name">{{ book.book_name }}</div>
                <span :class="['retrieval-state', retrievalStateClass(book)]">{{ retrievalStateText(book) }}</span>
              </div>
              <div class="book-meta">{{ book.author || '未知作者' }}</div>
              <el-tag size="small" type="info" effect="plain" round>{{ book.category || '其他' }}</el-tag>
            </div>
            <div class="action-buttons">
              <el-button size="mini" circle plain @click.stop="toggleCollect(book)">
                <el-icon :class="book.is_collect ? 'active-icon' : ''"><Star /></el-icon>
              </el-button>
              <el-button size="mini" circle :type="book.is_pinned ? 'primary' : 'info'" plain @click.stop="togglePin(book)" :title="book.is_pinned ? '点击取消置顶' : '点击置顶'">
                <svg viewBox="0 0 24 24" width="16" height="16" style="fill: currentColor">
                  <path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 9h6v2h-6v6l-4-4-4 4v-6H3v-2h6V3h2v8z"/>
                </svg>
              </el-button>
            </div>
          </div>
        </TransitionGroup>
        <div v-else-if="showFavorites" class="book-grid">
          <el-empty v-if="!filteredFavorites.length" description="收藏夹为空" :image-size="120" />
          <div v-else v-for="item in filteredFavorites" :key="'fav-' + item.id" class="book-card" @click="goRead(item.id)">
            <div class="cover" :style="{ background: getCoverGrad(item.book_name, item.category) }">
              <span class="cover-char">{{ item.book_name.charAt(0) }}</span>
              <img v-if="item.cover_url" :src="item.cover_url" :alt="item.book_name" class="cover-img" />
            </div>
            <div class="book-info">
              <div class="book-name">{{ item.book_name }}</div>
              <div class="book-meta">{{ item.author || '未知作者' }}</div>
              <el-tag size="small" type="info" effect="plain" round>{{ item.category || '其他' }}</el-tag>
            </div>
            <div class="action-buttons">
              <el-button size="mini" circle plain @click.stop="toggleCollect(item)">
                <el-icon class="active-icon"><Star /></el-icon>
              </el-button>
              <el-button size="mini" circle :type="item.is_pinned ? 'primary' : 'info'" plain @click.stop="togglePin(item)" :title="item.is_pinned ? '点击取消置顶' : '点击置顶'">
                <svg viewBox="0 0 24 24" width="16" height="16" style="fill: currentColor">
                  <path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 9h6v2h-6v6l-4-4-4 4v-6H3v-2h6V3h2v8z"/>
                </svg>
              </el-button>
            </div>
          </div>
        </div>
        <div v-else class="trash-grid">
          <el-empty v-if="trashLoading" description="回收站加载中..." :image-size="120" />
          <el-empty v-else-if="trashList.length === 0" description="回收站为空" :image-size="120" />
          <div v-else class="trash-grid-inner">
            <div v-for="item in trashList" :key="'trash-card-' + item.book_id" class="trash-card">
            <div v-if="trashSelectMode" class="select-badge" @click.stop="toggleTrashSelect(item.book_id)">
              <el-icon v-if="selectedTrashIds.has(item.book_id)"><Check /></el-icon>
              <div v-else class="checkbox-empty"></div>
            </div>
              <div class="trash-cover" :style="{ background: getCoverGrad(item.book_name, item.category) }">
                <span class="cover-char">{{ (item.book_name || 'B').charAt(0) }}</span>
                <div class="trash-hover">
                  <el-button size="small" class="trash-btn left" @click.stop="restoreTrash(item.book_id)">恢复</el-button>
                  <el-button size="small" type="danger" class="trash-btn right" @click.stop="confirmDeleteTrash(item.book_id)">删除</el-button>
                </div>
              </div>
              <div class="book-info">
                <div class="book-name">{{ item.book_name }}</div>
                <div class="book-meta">{{ item.author || '未知作者' }}</div>
                <el-tag size="small" type="info" effect="plain" round>{{ item.category || '其他' }}</el-tag>
              </div>
              <div class="trash-attr">
                <el-popover placement="top" trigger="click">
                  <template #reference>
                    <el-button size="small" plain>属性</el-button>
                  </template>
                  <div>删除时间：{{ item.deleted_at || '-' }}</div>
                  <div>剩余时间：{{ remainingDays(item.expire_at) }} 天</div>
                </el-popover>
              </div>
            </div>
          </div>
        </div>

        <div
          v-if="!showTrash"
          class="floating-trash"
          :class="{ active: isTrashHover }"
          @click="openTrash"
          @dragover.prevent="isTrashHover = true"
          @dragleave="isTrashHover = false"
          @drop.prevent="onDropTrash"
        >
          <el-icon><Delete /></el-icon>
        </div>
      </main>

      <aside class="right-panel">
        <div class="panel-title">数据面板</div>
        <div class="stat-cards">
          <div class="stat-card">
            <div class="stat-num">{{ filteredBooks.length }}</div>
            <div class="stat-label">书架藏书</div>
          </div>
          <div class="stat-card">
            <div class="stat-num">{{ recommendList.length }}</div>
            <div class="stat-label">推荐数量</div>
          </div>
        </div>

        <div class="panel-section">
          <div class="section-title">推荐书架</div>
          <div v-if="recommendList.length === 0" class="muted">暂无推荐</div>
          <div v-else class="rec-list">
            <div v-for="book in recommendList" :key="'rec-' + book.id" class="rec-item" @click="goRead(book.id)">
              <div class="rec-title">{{ book.book_name }}</div>
              <div class="rec-meta">{{ book.author || '未知作者' }}</div>
            </div>
          </div>
        </div>

        <div class="panel-section">
          <div class="section-title">证据定位</div>
          <div class="muted">问答/检索时可用</div>
          <div class="nav-actions">
            <el-button size="small" disabled>上一页</el-button>
            <el-button size="small" disabled>下一页</el-button>
          </div>
        </div>
      </aside>
    </div>

    <div class="chat-input-bar">
      <el-input
        v-model="chatInput"
        type="textarea"
        :rows="2"
        resize="none"
        placeholder="输入你的问题或需求..."
      />
      <div class="prompt-row">
        <el-button size="small" @click="usePrompt('生成这本书的摘要')">生成摘要</el-button>
        <el-button size="small" @click="usePrompt('针对这本书进行智能问答')">智能问答</el-button>
        <el-button size="small" @click="usePrompt('在这本书中检索关键词')">智能检索</el-button>
        <el-button type="primary" size="small" @click="sendChat">发送</el-button>
      </div>
    </div>

    <el-dialog v-model="showImport" title="导入本地书籍" width="520px" @closed="resetImportForm" align-center>
      <el-form :model="importForm" label-width="84px">
        <el-form-item label="书名" required>
          <el-input v-model="importForm.book_name" placeholder="必填" />
        </el-form-item>
        <el-form-item label="作者">
          <el-input v-model="importForm.author" placeholder="未知作者" />
        </el-form-item>
        <el-form-item label="分类">
          <el-select v-model="importForm.category" style="width:100%">
            <el-option v-for="c in ['文学','历史','科技','经济','哲学','其他']" :key="c" :label="c" :value="c" />
          </el-select>
        </el-form-item>
        <el-form-item label="发布时间">
          <el-date-picker v-model="importForm.publish_time" type="date" value-format="YYYY-MM-DD" style="width:100%" />
        </el-form-item>
        <el-form-item label="封面URL">
          <el-input v-model="importForm.cover_url" placeholder="可选" />
        </el-form-item>
        <el-form-item label="TXT文件" required>
          <el-upload :auto-upload="false" :limit="1" accept=".txt" :show-file-list="false"
            :on-change="handleFileChange"
            :on-remove="() => { importForm.content = ''; importForm.file = null }"
          >
            <el-button><el-icon><FolderOpened /></el-icon> 选择文件</el-button>
          </el-upload>
          <div v-if="importForm.file" class="char-count">
            <el-icon><CircleCheck /></el-icon> 已选择 {{ importForm.file.name }} ({{ Math.ceil(importForm.file.size / 1024) }} KB)
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="showImport = false">取消</el-button>
        <el-button type="primary" :loading="importing" @click="importBook">确认导入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Search, Upload, Star, Delete, Checked, MagicStick, Check, FolderOpened, CircleCheck
} from '@element-plus/icons-vue'
import request from '../utils/request'
import { useCoverGrad } from '../composables/useCoverGrad'

const router = useRouter()
const userInfo = ref(JSON.parse(localStorage.getItem('userInfo') || '{}'))
const bookList = ref([])
const recommendList = ref([])
const trashList = ref([])
const favoriteList = ref([])
const showFavorites = ref(false)
const showImport = ref(false)
const importing = ref(false)
const loading = ref(false)
const recommending = ref(false)
const trashLoading = ref(false)
const searchQuery = ref('')
const debouncedQuery = ref('')
const activeCategory = ref('全部')
const categories = ['全部', '文学', '历史', '科技', '经济', '哲学', '其他']
const chatInput = ref('')
const selectMode = ref(false)
const selectedIds = ref(new Set())
const trashSelectMode = ref(false)
const selectedTrashIds = ref(new Set())
const draggingId = ref(null)
const isTrashHover = ref(false)
const showTrash = ref(false)
const chatSessions = ref([
  { id: 1, title: '摘要记录', time: '今天' },
  { id: 2, title: '智能问答', time: '昨天' },
  { id: 3, title: '阅读笔记', time: '上周' },
])
const activeSessionId = ref(1)

let _debounceTimer = null
watch(searchQuery, val => {
  clearTimeout(_debounceTimer)
  _debounceTimer = setTimeout(() => { debouncedQuery.value = val }, 300)
})

const importForm = ref({
  book_name: '', author: '未知作者', category: '其他',
  publish_time: '', cover_url: '', content: '', file: null
})

const { getCoverGrad } = useCoverGrad()

const filteredBooks = computed(() => {
  const arr = bookList.value.filter(b => {
    const q = debouncedQuery.value.toLowerCase()
    const m = !q || b.book_name.toLowerCase().includes(q) || (b.author || '').toLowerCase().includes(q)
    const c = activeCategory.value === '全部' || b.category === activeCategory.value
    return m && c
  })
  // pinned books float to top (doesn't change category filtering)
  arr.sort((a, b) => (b.is_pinned ? 1 : 0) - (a.is_pinned ? 1 : 0))
  return arr
})

const filteredFavorites = computed(() => {
  const arr = favoriteList.value.filter(item => {
    const q = debouncedQuery.value.toLowerCase()
    const m = !q || item.book_name.toLowerCase().includes(q) || (item.author || '').toLowerCase().includes(q)
    const c = activeCategory.value === '全部' || item.category === activeCategory.value
    return m && c
  })
  // pinned favorites also float to top
  arr.sort((a, b) => (b.is_pinned ? 1 : 0) - (a.is_pinned ? 1 : 0))
  return arr
})

function retrievalStateText(book) {
  const status = String(book?.retrieval_index_status || '').toUpperCase()
  if (status === 'READY') return '已构建'
  if (status === 'FAILED') return '失败'
  if (status === 'RUNNING') return '构建中'
  return '待构建'
}

function retrievalStateClass(book) {
  const status = String(book?.retrieval_index_status || '').toUpperCase()
  if (status === 'READY') return 'is-ready'
  if (status === 'FAILED') return 'is-failed'
  return 'is-pending'
}

onMounted(fetchBookshelf)
onMounted(fetchUserInfo)
onMounted(fetchTrash)
onMounted(fetchFavorites)
onMounted(() => localStorage.removeItem('offlineCollects'))

async function fetchUserInfo() {
  try {
    const res = await request.get('/user/info/')
    if (res.code === 200) {
      userInfo.value = res.data
      localStorage.setItem('userInfo', JSON.stringify(userInfo.value))
    }
  } catch {
    // handled by interceptor
  }
}

async function fetchBookshelf() {
  loading.value = true
  try {
    await request.get('/csrf/')
    const res = await request.get('/book/bookshelf/')
    console.log('fetchBookshelf response:', res)
    if (res && res.code === 200 && Array.isArray(res.data)) {
      bookList.value = res.data
      console.log(`成功加载 ${res.data.length} 本书籍`)
    } else {
      console.warn('书架响应异常:', { code: res?.code, msg: res?.msg, dataType: typeof res?.data })
      ElMessage.warning('无法加载书籍列表: ' + (res?.msg || '未知错误'))
    }
  } catch (err) {
    console.error('书架加载失败:', err)
    ElMessage.error('书架加载失败，请稍后重试')
  } finally {
    loading.value = false
  }
}

async function fetchTrash() {
  trashLoading.value = true
  try {
    const res = await request.get('/book/trash/list/')
    console.log('fetchTrash response:', res)
    if (res && res.code === 200 && Array.isArray(res.data)) {
      trashList.value = res.data
      console.log(`成功加载 ${res.data.length} 本回收书籍`)
      // 检查并自动删除过期书籍（超过7天）
      await autoDeleteExpiredTrash()
    } else {
      console.warn('回收站响应异常:', { code: res?.code, msg: res?.msg })
    }
  } catch (err) {
    console.error('回收站加载失败:', err)
  } finally {
    trashLoading.value = false
  }
}

async function autoDeleteExpiredTrash() {
  const now = new Date()
  const expiredIds = []
  
  trashList.value.forEach(item => {
    if (item.expire_at) {
      const expireDate = new Date(item.expire_at)
      if (now >= expireDate) {
        expiredIds.push(item.book_id)
      }
    }
  })
  
  if (expiredIds.length > 0) {
    console.log(`发现 ${expiredIds.length} 本过期书籍，自动删除中...`)
    try {
      const res = await request.post('/book/trash/auto-delete/', { book_ids: expiredIds })
      if (res.code === 200) {
        ElMessage.success(`已自动删除 ${expiredIds.length} 本过期书籍`)
        trashList.value = trashList.value.filter(t => !expiredIds.includes(t.book_id))
      }
    } catch (err) {
      console.warn('自动删除过期书籍失败:', err)
    }
  }
}

async function fetchFavorites() {
  try {
    const res = await request.get('/book/collect/list/')
    console.log('fetchFavorites response:', res)
    if (res && res.code === 200 && Array.isArray(res.data)) {
      favoriteList.value = res.data
      console.log(`成功加载 ${res.data.length} 本收藏书籍`)
    } else {
      console.warn('收藏夹响应异常:', { code: res?.code, msg: res?.msg })
    }
  } catch (err) {
    console.error('收藏夹加载失败:', err)
  }
}

function openFavorites() {
  showFavorites.value = true
  showTrash.value = false
  fetchFavorites()
}

async function toggleCollect(book) {
  const next = !Boolean(book.is_collect)

  try {
    const res = await request.post('/book/collect/', { book_id: book.id, is_collect: next })
    if (res.code === 200) {
      book.is_collect = next
      ElMessage.success(next ? '已收藏' : '已取消收藏')
      // if uncollecting from favorites, remove it immediately
      if (!next) {
        const idx = favoriteList.value.findIndex(f => f.id === book.id)
        if (idx >= 0) favoriteList.value.splice(idx, 1)
      }
      // only refresh favorites if explicitly open
      if (showFavorites.value && next) await fetchFavorites()
    } else {
      ElMessage.error(res.msg || '操作失败')
    }
  } catch {
    // handled by interceptor
  }
}

async function togglePin(book) {
  const next = !Boolean(book.is_pinned)
  try {
    const res = await request.post('/book/pin/', { book_id: book.id, is_pinned: next })
    if (res.code === 200) {
      book.is_pinned = next
      ElMessage.success(next ? '已置顶' : '已取消置顶')
      // immediately re-sort without full refresh
      const arr = bookList.value
      arr.sort((a, b) => (b.is_pinned ? 1 : 0) - (a.is_pinned ? 1 : 0))
    } else {
      ElMessage.error(res.msg || '操作失败')
    }
  } catch {
    // handled by interceptor
  }
}

const trashFreeSlots = computed(() => Math.max(0, 30 - trashList.value.length))

function goRead(bookId) {
  if (!bookId || Number.isNaN(Number(bookId))) {
    ElMessage.error('书籍ID无效')
    return
  }
  router.push(`/read/${bookId}`)
}

function onBookClick(bookId) {
  if (draggingId.value) return
  goRead(bookId)
}

function resetImportForm() {
  importForm.value = { book_name: '', author: '未知作者', category: '其他', publish_time: '', cover_url: '', content: '', file: null }
}

function handleFileChange(file) {
  importForm.value.file = file.raw
  importForm.value.content = ''
}

async function importBook() {
  if (!importForm.value.book_name) return ElMessage.warning('书名不能为空')
  if (!importForm.value.file && !importForm.value.content) return ElMessage.warning('请选择TXT文件')
  importing.value = true
  try {
    const form = new FormData()
    form.append('book_name', importForm.value.book_name)
    form.append('author', importForm.value.author || '未知作者')
    form.append('category', importForm.value.category || '其他')
    if (importForm.value.publish_time) form.append('publish_time', importForm.value.publish_time)
    if (importForm.value.cover_url) {
      const cover = String(importForm.value.cover_url || '').trim()
      if (cover.startsWith('data:') || cover.length > 500) {
        ElMessage.warning('封面URL过长或为data格式，已自动忽略')
      } else {
        form.append('cover_url', cover)
      }
    }
    if (importForm.value.file) {
      form.append('file', importForm.value.file)
    } else {
      form.append('content', importForm.value.content || '')
    }
    const res = await request.post('/book/import/', form, {
      headers: { 'Content-Type': 'multipart/form-data' }
    })
    if (res.code === 200) {
      const importData = res.data || {}
      ElMessage.success('导入成功')
      if (importData.pipeline_status === 'success') {
        ElMessage.success(`分层完成：${importData.chapter_count || 0} 章 / ${importData.chunk_count || 0} chunks`)
      } else if (importData.pipeline_status === 'failed') {
        ElMessage.warning(importData.pipeline_message || '分层未完成，可稍后重试')
      }
      showImport.value = false
      await fetchBookshelf()
    } else {
      ElMessage.error(res.msg || '导入失败')
    }
  } finally { importing.value = false }
}

async function fetchRecommend() {
  recommending.value = true
  try {
    const res = await request.get('/book/recommend/')
    if (res.code === 200) {
      recommendList.value = res.data
      if (!res.data.length) ElMessage.info('暂无推荐')
      else ElMessage.success(`为你推荐了 ${res.data.length} 本书`)
    }
  } finally { recommending.value = false }
}

async function logout() {
  try { await request.post('/logout/') } catch {}
  localStorage.removeItem('isLogin')
  localStorage.removeItem('userInfo')
  router.push('/login')
}

function usePrompt(text) {
  chatInput.value = text
}

function sendChat() {
  if (!chatInput.value.trim()) return
  ElMessage.info('对话服务尚未接入')
}

function toggleSelectMode() {
  selectMode.value = !selectMode.value
  selectedIds.value = new Set()
}

function toggleSelect(bookId) {
  const set = new Set(selectedIds.value)
  if (set.has(bookId)) set.delete(bookId)
  else set.add(bookId)
  selectedIds.value = set
}

function onDragStart(book) {
  draggingId.value = book.id
}

function onDragEnd() {
  draggingId.value = null
  isTrashHover.value = false
}

function openTrash() {
  showTrash.value = true
  showFavorites.value = false
  fetchTrash()
}

async function onDropTrash() {
  isTrashHover.value = false
  if (!draggingId.value) return
  try {
    const res = await request.post('/book/trash/', { book_id: draggingId.value })
    if (res.code === 200) {
      ElMessage.success('已移入回收站')
      await fetchBookshelf()
      await fetchTrash()
    } else {
      ElMessage.error(res.msg || '删除失败')
    }
  } finally {
    draggingId.value = null
  }
}

async function deleteSelected() {
  const ids = Array.from(selectedIds.value)
  if (!ids.length) return
  try {
    const res = await request.post('/book/trash/batch/', { book_ids: ids })
    if (res.code === 200) {
      ElMessage.success(`已删除 ${ids.length} 本`)
      selectedIds.value = new Set()
      selectMode.value = false
      await fetchBookshelf()
      await fetchTrash()
    } else {
      ElMessage.error(res.msg || '批量删除失败')
    }
  } catch {
    // handled by interceptor
  }
}

function toggleTrashSelectMode() {
  trashSelectMode.value = !trashSelectMode.value
  selectedTrashIds.value = new Set()
}

function handleTrashBtnClick() {
  if (trashSelectMode.value) {
    // 已在选择模式，执行恢复
    if (selectedTrashIds.value.size > 0) {
      confirmRestoreSelected()
    } else {
      ElMessage.warning('请先选择要恢复的书籍')
    }
  } else {
    // 进入选择模式
    toggleTrashSelectMode()
  }
}

function toggleTrashSelect(bookId) {
  const set = new Set(selectedTrashIds.value)
  if (set.has(bookId)) set.delete(bookId)
  else set.add(bookId)
  selectedTrashIds.value = set
}

async function restoreTrash(bookId) {
  try {
    const res = await request.post('/book/trash/restore/', { book_id: bookId })
    if (res.code === 200) {
      ElMessage.success('已恢复到书架')
      // immediately remove from trash list
      const idx = trashList.value.findIndex(t => t.book_id === bookId)
      if (idx >= 0) trashList.value.splice(idx, 1)
      // refresh book shelf data
      await fetchBookshelf()
    } else {
      ElMessage.error(res.msg || '恢复失败')
    }
  } catch {
    // handled by interceptor
  }
}

async function restoreSelectedTrash() {
  const ids = Array.from(selectedTrashIds.value)
  if (!ids.length) return
  try {
    const res = await request.post('/book/trash/restore/batch/', { book_ids: ids })
    if (res.code === 200) {
      ElMessage.success(`已恢复 ${ids.length} 本`)
      // immediately remove from trash list
      trashList.value = trashList.value.filter(t => !ids.includes(t.book_id))
      selectedTrashIds.value = new Set()
      trashSelectMode.value = false
      // refresh book shelf data
      await fetchBookshelf()
    } else {
      ElMessage.error(res.msg || '批量恢复失败')
    }
  } catch {
    // handled by interceptor
  }
}
 
async function confirmRestoreSelected() {
  const ids = Array.from(selectedTrashIds.value)
  if (!ids.length) return
  try {
    await ElMessageBox.confirm(`你确定要恢复 ${ids.length} 本书吗？`, '恢复确认', {
      type: 'info',
      confirmButtonText: '恢复',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await restoreSelectedTrash()
}

async function confirmDeleteTrash(bookId) {
  try {
    await ElMessageBox.confirm('确定永久删除该书籍吗？删除后不可恢复。', '永久删除确认', {
      type: 'warning',
      confirmButtonText: '永久删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await deleteTrash(bookId)
}

async function deleteTrash(bookId) {
  try {
    const res = await request.post('/book/delete/', { book_id: bookId })
    if (res.code === 200) {
      ElMessage.success('已永久删除')
      await fetchBookshelf()
      await fetchTrash()
    } else {
      ElMessage.error(res.msg || '删除失败')
    }
  } catch {
    // handled by interceptor
  }
}

async function deleteSelectedTrash() {
  const ids = Array.from(selectedTrashIds.value)
  if (!ids.length) return
  try {
    await ElMessageBox.confirm(`你确定要永久删除 ${ids.length} 本书吗？`, '永久删除确认', {
      type: 'warning',
      confirmButtonText: '永久删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    const res = await request.post('/book/delete/batch/', { book_ids: ids })
    if (res.code === 200) {
      ElMessage.success(`已永久删除 ${ids.length} 本`)
      trashList.value = trashList.value.filter(t => !ids.includes(t.book_id))
      selectedTrashIds.value = new Set()
      trashSelectMode.value = false
    } else {
      ElMessage.error(res.msg || '批量删除失败')
    }
  } catch {
    // handled by interceptor
  }
}

function remainingDays(expireAt) {
  const end = new Date(expireAt)
  const now = new Date()
  const diff = Math.ceil((end.getTime() - now.getTime()) / (24 * 3600 * 1000))
  return diff > 0 ? diff : 0
}
</script>

<style scoped>
.app-shell {
  height: 100vh;
  background: #f6f7fb;
  display: flex;
  flex-direction: column;
}

.topbar {
  height: 56px;
  background: #ffffff;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 20px;
  border-bottom: 1px solid #edf0f5;
}
.brand {
  font-size: 16px;
  font-weight: 800;
  letter-spacing: 0.5px;
}
.top-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}
.uname {
  font-size: 13px;
  color: #6b7280;
}

.shell-body {
  flex: 1;
  display: grid;
  grid-template-columns: 260px 1fr 280px;
  gap: 14px;
  padding: 14px;
  overflow: hidden;
}

.left-panel,
.right-panel,
.center-panel {
  background: #ffffff;
  border: 1px solid #eef1f6;
  border-radius: 14px;
  padding: 14px;
  overflow-y: auto;
}
.center-panel {
  padding-bottom: 110px;
  position: relative;
}

.panel-title {
  font-size: 13px;
  font-weight: 700;
  color: #111827;
  margin-bottom: 12px;
}
.session-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.session-item {
  border: 1px solid #eef1f6;
  border-radius: 10px;
  padding: 10px;
  cursor: pointer;
  transition: border-color 0.2s ease, background 0.2s ease;
}
.session-item.active {
  border-color: #4f7cff;
  background: #f5f8ff;
}
.session-title {
  font-size: 13px;
  font-weight: 600;
}
.session-meta {
  font-size: 11px;
  color: #9aa3b2;
  margin-top: 4px;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}
.search-input { width: 220px; }
.cat-tabs { display: flex; gap: 6px; flex-wrap: wrap; flex: 1; }
.cat-tab {
  padding: 4px 14px;
  border-radius: 999px;
  font-size: 12px;
  cursor: pointer;
  color: #6b7280;
  background: #f1f5f9;
}
.cat-tab.active { background: #111827; color: #fff; }
.toolbar-btns { display: flex; gap: 8px; }

.section-header {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 12px;
}
.section-header h3 { font-size: 16px; font-weight: 700; }
.count-badge { font-size: 12px; color: #9aa3b2; }

.book-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: 16px;
}
.book-card {
  border-radius: 12px;
  overflow: hidden;
  cursor: pointer;
  border: 1px solid #eef1f6;
  position: relative;
  transition: transform 0.2s ease, box-shadow 0.2s ease;
}
.book-card:hover { transform: translateY(-6px); box-shadow: 0 12px 24px rgba(0,0,0,0.08); }
.cover { position: relative; height: 160px; display: flex; align-items: center; justify-content: center; }
.book-card { position: relative; }
.action-buttons {
  position: absolute;
  right: 8px;
  bottom: 8px;
  display: flex;
  gap: 6px;
  opacity: 0;
  transition: opacity .18s ease;
}
.book-card:hover .action-buttons { opacity: 1; }
.active-icon { color: #f5c542; }
.cover-char {
  position: absolute;
  font-size: 52px;
  font-weight: 900;
  color: rgba(255,255,255,0.9);
  z-index: 1;
}
.cover-img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; z-index: 2; }
.book-info { padding: 10px 12px 14px; }
.book-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 4px;
}
.book-name { font-size: 13px; font-weight: 700; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.retrieval-state {
  flex-shrink: 0;
  font-size: 11px;
  line-height: 1;
}
.retrieval-state.is-ready {
  color: #16a34a;
  font-weight: 700;
}
.retrieval-state.is-pending {
  color: #9aa3b2;
  font-weight: 400;
}
.retrieval-state.is-failed {
  color: #dc2626;
  font-weight: 600;
}
.book-meta { font-size: 12px; color: #9aa3b2; margin-bottom: 8px; }

.stat-cards {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  margin-bottom: 16px;
}
.stat-card {
  border: 1px solid #eef1f6;
  border-radius: 10px;
  padding: 10px;
  background: #fafbff;
}
.stat-num { font-size: 18px; font-weight: 800; }
.stat-label { font-size: 12px; color: #9aa3b2; }
.panel-section { margin-top: 18px; }
.section-title { font-size: 12px; font-weight: 700; margin-bottom: 8px; color: #111827; }
.muted { font-size: 12px; color: #9aa3b2; }
.rec-list { display: flex; flex-direction: column; gap: 8px; }
.rec-item {
  border: 1px solid #eef1f6;
  border-radius: 10px;
  padding: 8px 10px;
  cursor: pointer;
}
.rec-title { font-size: 13px; font-weight: 600; }
.rec-meta { font-size: 11px; color: #9aa3b2; margin-top: 2px; }
.nav-actions { display: flex; gap: 6px; margin-top: 8px; }

.trash-grid { margin-top: 6px; }
.trash-grid-inner {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(150px, 1fr));
  gap: 16px;
}
.trash-card {
  border-radius: 12px;
  overflow: hidden;
  border: 1px dashed #e5e7eb;
  background: #fff;
}
/* ensure badge absolute positions inside card */
.trash-card { position: relative; }
.trash-cover {
  position: relative;
  height: 150px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.trash-hover {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 10px;
  background: rgba(15, 23, 42, 0.45);
  opacity: 0;
  transition: opacity 0.2s ease;
}
.trash-card:hover .trash-hover { opacity: 1; }
.trash-btn.left { align-self: center; }
.trash-btn.right { align-self: center; }
.trash-attr {
  padding: 8px 12px 12px;
  display: flex;
  justify-content: flex-end;
}
.floating-trash {
  position: absolute;
  right: 18px;
  bottom: 18px;
  width: 54px;
  height: 54px;
  border-radius: 16px;
  background: #111827;
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  box-shadow: 0 12px 24px rgba(17,24,39,0.25);
  transition: transform 0.2s ease, background 0.2s ease;
}
.floating-trash:hover { transform: translateY(-4px); background: #ef4444; }
.floating-trash.active { background: #ef4444; }

.trash-zone {
  display: flex;
  align-items: center;
  gap: 8px;
  border: 1px dashed #e5e7eb;
  border-radius: 12px;
  padding: 10px 12px;
  margin-bottom: 12px;
  color: #6b7280;
  font-size: 12px;
  transition: border-color 0.2s ease, background 0.2s ease;
}
.trash-zone.active {
  border-color: #ef4444;
  background: #fff1f2;
  color: #b91c1c;
}
.select-badge {
  position: absolute;
  top: 8px;
  right: 8px;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  background: #ffffff;
  border: 1px solid #e5e7eb;
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 5;
  cursor: pointer;
  transition: all 0.2s ease;
}
.select-badge:hover {
  background: #f0f0f0;
  border-color: #4f7cff;
}
.select-badge .el-icon {
  color: #4f7cff;
  font-size: 14px;
}
.checkbox-empty {
  width: 14px;
  height: 14px;
  border: 1px solid #e5e7eb;
  border-radius: 3px;
  box-sizing: border-box;
}

.chat-input-bar {
  border-top: 1px solid #eef1f6;
  background: #ffffff;
  padding: 10px 14px;
}
.prompt-row {
  margin-top: 8px;
  display: flex;
  gap: 8px;
  justify-content: flex-end;
}

.skeleton-wrap { display: flex; gap: 16px; flex-wrap: wrap; }
.book-list-enter-active { transition: opacity 0.28s ease, transform 0.28s ease; }
.book-list-leave-active { transition: opacity 0.15s ease; position: absolute; }
.book-list-enter-from { opacity: 0; transform: translateY(16px) scale(0.96); }
.book-list-leave-to { opacity: 0; }
.book-list-move { transition: transform 0.3s ease; }

@media (max-width: 1100px) {
  .shell-body { grid-template-columns: 1fr; }
  .left-panel, .right-panel { display: none; }
  .center-panel { padding-bottom: 140px; }
}
</style>

