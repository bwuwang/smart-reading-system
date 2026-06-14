<template>
  <div class="app-shell">
    <div class="read-progressbar" :style="{ width: readProgress + '%' }"></div>

    <header class="topbar">
      <div class="left-actions">
        <el-button circle size="small" @click="router.push('/bookshelf')">
          <el-icon><ArrowLeft /></el-icon>
        </el-button>
        <div class="title">{{ book.book_name || '加载中...' }}</div>
      </div>

      <div class="top-actions">
        <el-select
          v-model="currentChapterIndex"
          class="chapter-select"
          size="small"
          :disabled="!chapters.length"
          @change="handleChapterChange"
        >
          <el-option
            v-for="(chapter, index) in chapters"
            :key="chapter.key"
            :label="chapter.title"
            :value="index"
          />
        </el-select>

        <div class="font-ctrl">
          <el-button size="small" @click="changeFontSize(-1)" :disabled="fontSize <= 12">A-</el-button>
          <span class="font-num">{{ fontSize }}</span>
          <el-button size="small" @click="changeFontSize(1)" :disabled="fontSize >= 26">A+</el-button>
        </div>

        <el-button
          :type="isCollected ? 'warning' : 'default'"
          size="small"
          @click="toggleCollect"
          :loading="collectLoading"
        >
          {{ isCollected ? '已收藏' : '收藏' }}
        </el-button>
        <el-button type="primary" size="small" @click="generateSummary" :loading="chapterSummaryLoading">
          生成摘要
        </el-button>
      </div>
    </header>

    <div class="shell-body">
      <aside class="left-panel">
        <div class="panel-title">目录</div>
        <div class="catalog-list">
          <button
            v-for="(chapter, index) in chapters"
            :key="chapter.key"
            type="button"
            :class="['catalog-item', { active: index === currentChapterIndex }]"
            @click="goToChapter(index)"
          >
            <span class="catalog-no">{{ index + 1 }}</span>
            <span class="catalog-title">{{ chapter.title }}</span>
          </button>
        </div>
      </aside>

      <main class="center-panel" ref="centerRef">
        <div class="book-hero">
          <div class="hero-cover" :style="{ background: getCoverGrad(book.book_name, book.category) }">
            <span class="hero-char">{{ (book.book_name || 'B').charAt(0) }}</span>
            <img v-if="book.cover_url" :src="book.cover_url" class="hero-img" />
          </div>
          <div class="hero-detail">
            <h1 class="hero-title">{{ book.book_name }}</h1>
            <div class="hero-meta">
              <span><el-icon><User /></el-icon> {{ book.author || '未知作者' }}</span>
              <span v-if="book.publish_time"><el-icon><Calendar /></el-icon> {{ book.publish_time }}</span>
              <el-tag v-if="book.category" size="small" type="info" round>{{ book.category }}</el-tag>
            </div>
            <div class="hero-stats">
              <div class="stat">
                <div class="stat-n">{{ wordCount.toLocaleString() }}</div>
                <div class="stat-l">字数</div>
              </div>
              <div class="stat">
                <div class="stat-n">{{ readTime }}</div>
                <div class="stat-l">预计阅读</div>
              </div>
              <div class="stat">
                <div class="stat-n">{{ readProgress }}%</div>
                <div class="stat-l">进度</div>
              </div>
            </div>
          </div>
        </div>

        <div class="summary-card book-summary-card">
          <div class="summary-hd">
            <div class="summary-hd-left">
              <span>全书摘要</span>
              <el-tag size="small" type="success" effect="plain">Book</el-tag>
            </div>
            <el-button
              text
              size="small"
              class="summary-refresh-btn"
              :loading="bookSummaryLoading"
              @click="regenerateBookSummary"
              title="重新生成全书摘要"
            >
              <el-icon><RefreshRight /></el-icon>
            </el-button>
          </div>
          <div v-if="bookSummaryLoading" class="summary-loading">正在生成全书摘要，请稍等...</div>
          <p v-else-if="bookSummary" class="summary-text">{{ bookSummary }}</p>
          <p v-else class="summary-placeholder">点击“生成摘要”或输入“生成这本书的摘要”</p>
        </div>

        <div class="content-card" ref="contentRef">
          <div class="content-hd">
            <div>
              <div class="chapter-kicker">第 {{ currentChapterIndex + 1 }} / {{ chapters.length || 1 }} 章</div>
              <h2 class="chapter-title">{{ currentChapter.title }}</h2>
            </div>
            <span class="progress-label">已读 {{ readProgress }}%</span>
          </div>

          <div class="summary-card chapter-summary-card">
            <div class="summary-hd">
              <div class="summary-hd-left">
                <span>章节摘要</span>
                <el-tag size="small" type="primary" effect="plain">Chapter</el-tag>
              </div>
              <el-button
                text
                size="small"
                class="summary-refresh-btn"
                :loading="chapterSummaryLoading"
                @click="regenerateChapterSummary"
                title="重新生成章节摘要"
              >
                <el-icon><RefreshRight /></el-icon>
              </el-button>
            </div>
            <div v-if="chapterSummaryLoading" class="summary-loading">正在生成章节摘要，请稍等...</div>
            <p v-else-if="chapterSummary" class="summary-text">{{ chapterSummary }}</p>
            <p v-else class="summary-placeholder">默认由右上角“生成摘要”生成当前章节摘要</p>
          </div>

          <div v-if="currentChapter.content" class="book-content" :style="{ fontSize: fontSize + 'px', lineHeight }">
            <template v-for="(segment, index) in highlightedSegments" :key="index">
              <mark v-if="segment.kind === 'chunk'" class="agent-highlight" ref="highlightRefs">{{ segment.text }}</mark>
              <mark v-else-if="segment.kind === 'answer'" class="agent-answer-highlight" ref="highlightRefs">{{ segment.text }}</mark>
              <span v-else>{{ segment.text }}</span>
            </template>
          </div>
          <el-empty v-else description="暂无正文内容" />

          <div class="chapter-bottom-nav">
            <el-button :disabled="!hasPrevChapter" @click="goPrevChapter">
              <el-icon><ArrowLeft /></el-icon>
              上一章
            </el-button>
            <el-button @click="showCatalogDrawer = true">
              <el-icon><Menu /></el-icon>
              目录
            </el-button>
            <el-button type="primary" :disabled="!hasNextChapter" @click="goNextChapter">
              下一章
              <el-icon><ArrowRight /></el-icon>
            </el-button>
          </div>
        </div>
      </main>

      <aside class="right-panel">
        <div class="panel-title">章节跳转</div>
        <div class="muted">当前：{{ currentChapter.title }}</div>
        <div class="nav-actions">
          <el-button size="small" :disabled="!hasPrevChapter" @click="goPrevChapter">上一章</el-button>
          <el-button size="small" :disabled="!hasNextChapter" @click="goNextChapter">下一章</el-button>
        </div>

        <div class="panel-section">
          <div class="section-title">阅读统计</div>
          <div class="stat-card">
            <div class="stat-num">{{ readProgress }}%</div>
            <div class="stat-label">阅读进度</div>
          </div>
          <div class="chapter-stat">
            <span>本章进度</span>
            <strong>{{ chapterProgress }}%</strong>
          </div>
        </div>

        <div class="panel-section">
          <div class="section-head">
            <div class="section-title no-margin">问答/索引</div>
            <div class="qa-verify-toggle">
              <span class="qa-verify-label">答案回代验证</span>
              <el-switch
                v-model="qaVerificationEnabled"
                size="small"
                :disabled="selectedModule !== 'qa'"
                @change="saveQaVerificationEnabled"
              />
            </div>
          </div>
          <div class="agent-side-tags">
            <el-tag size="small" :type="retrievalStatusTagType" effect="plain">{{ retrievalStatusLabel }}</el-tag>
          </div>
          <p class="agent-side-text muted-tight">
            {{ selectedModule === 'qa' ? '开启后将使用答案回代验证增强问答可靠性。' : '该开关仅在智能问答模式下生效。' }}
          </p>
          <div v-if="showRetrievalProgress" class="retrieval-progress-wrap">
            <el-progress :percentage="retrievalProgress" :stroke-width="12" />
            <div class="retrieval-progress-meta">{{ retrievalVectorCount }} / {{ retrievalChunkCount }} 子chunk向量</div>
          </div>
          <p class="agent-side-text">{{ retrievalStatusText }}</p>
        </div>

        <div v-if="agentReply || agentResults.length" class="panel-section agent-side-section">
          <div class="agent-side-head">
            <span class="section-title agent-side-title">Agent 响应</span>
            <div class="agent-side-tags">
              <el-tag size="small" type="success" effect="plain">{{ selectedModuleLabel }}</el-tag>
              <el-tag size="small" type="info" effect="plain">Top {{ searchTopK }}</el-tag>
            </div>
          </div>

          <div v-if="qaAnswer" class="qa-answer-box">
            <span>答案</span>
            <strong>{{ qaAnswer }}</strong>
          </div>
          <p v-else-if="agentReply" class="agent-side-text">{{ agentReply }}</p>

          <div v-if="agentResults.length" class="agent-results-box">
            <div class="agent-results-title">检索结果（{{ agentResults.length }}）</div>
            <div class="agent-side-list">
              <article
                v-for="(item, index) in agentResults"
                :key="resultKey(item, index)"
                class="agent-side-item"
                :class="{ active: activeHighlight?.resultKey === resultKey(item, index) }"
              >
                <button type="button" class="agent-result-head" @click="jumpToAgentResult(item, index)">
                  <span class="agent-side-meta">
                    第{{ item.chapter_no }}章 · Chunk {{ item.chunk_no }}
                    <em>{{ formatAgentMatch(item) }}</em>
                  </span>
                </button>
                <button
                  type="button"
                  class="agent-side-snippet-btn"
                  @click="jumpToAgentResult(item, index)"
                >
                  {{ item.snippet }}
                </button>
              </article>
            </div>
          </div>
          <el-empty v-else description="无匹配片段" :image-size="60" />
        </div>
      </aside>
    </div>

    <div class="chat-input-bar">
      <el-input
        v-model="chatInput"
        type="textarea"
        :rows="2"
        resize="none"
        :placeholder="chatPlaceholder"
      />
      <div class="prompt-row">
        <el-button size="small" :type="selectedModule === 'summary' ? 'primary' : 'default'" plain @click="setModule('summary')">生成摘要</el-button>
        <el-button
          size="small"
          :type="selectedModule === 'qa' ? 'primary' : 'default'"
          plain
          @click="setModule('qa')"
        >智能问答</el-button>
        <el-button
          size="small"
          :type="selectedModule === 'semantic_retrieval' ? 'primary' : 'default'"
          plain
          @click="setModule('semantic_retrieval')"
        >智能检索</el-button>
        <el-select v-model="searchTopK" size="small" class="topk-select" @change="saveSearchTopK">
          <el-option v-for="value in topKOptions" :key="value" :label="`Top ${value}`" :value="value" />
        </el-select>
        <el-button type="primary" size="small" :loading="chatLoading" @click="sendChat">发送</el-button>
      </div>
      <div v-if="visibleAgentExamples.length" class="example-row">
        <span class="example-label">示例：</span>
        <el-button
          v-for="example in visibleAgentExamples"
          :key="example"
          size="small"
          text
          @click="usePrompt(example)"
        >
          {{ example }}
        </el-button>
      </div>
    </div>

    <el-drawer v-model="showCatalogDrawer" title="目录" size="360px">
      <div class="drawer-catalog">
        <button
          v-for="(chapter, index) in chapters"
          :key="chapter.key"
          type="button"
          :class="['drawer-catalog-item', { active: index === currentChapterIndex }]"
          @click="selectChapterFromDrawer(index)"
        >
          <span>第 {{ index + 1 }} 章</span>
          <strong>{{ chapter.title }}</strong>
        </button>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { ref, computed, onMounted, onUnmounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { RefreshRight } from '@element-plus/icons-vue'
import request from '../utils/request'
import { useCoverGrad } from '../composables/useCoverGrad'

const route = useRoute()
const router = useRouter()
const bookId = route.params.bookId

const book = ref({})
const chapterSummary = ref('')
const chapterSummaryLoading = ref(false)
const bookSummary = ref('')
const bookSummaryLoading = ref(false)
const collectLoading = ref(false)
const isCollected = ref(false)
const readProgress = ref(0)
const chapterProgress = ref(0)
const fontSize = ref(parseInt(localStorage.getItem('readFontSize') || '16'))
const lineHeight = '1.95'
const centerRef = ref(null)
const contentRef = ref(null)
const highlightRefs = ref([])
const currentChapterIndex = ref(0)
const showCatalogDrawer = ref(false)
const activeHighlight = ref(null)
let restoring = false

const { getCoverGrad } = useCoverGrad()

const chapters = computed(() => normalizeChapters(book.value))
const currentChapter = computed(() => {
  return chapters.value[currentChapterIndex.value] || {
    key: 'empty',
    title: '正文',
    content: '',
    charStart: 0,
    contentCharStart: 0,
    charEnd: 0
  }
})
const highlightedSegments = computed(() => {
  const text = currentChapter.value.content || ''
  const target = activeHighlight.value
  if (!text || !target || target.chapterIndex !== currentChapterIndex.value) {
    return [{ text, kind: 'plain' }]
  }

  let localStart = Number(target.localStart)
  let localEnd = Number(target.localEnd)
  if (!Number.isFinite(localStart) || !Number.isFinite(localEnd)) {
    localStart = target.charStart - currentChapter.value.contentCharStart
    localEnd = target.charEnd - currentChapter.value.contentCharStart
  }
  localStart = Math.max(0, Math.min(text.length, localStart))
  localEnd = Math.max(localStart, Math.min(text.length, localEnd))
  if (localEnd <= localStart) {
    return [{ text, kind: 'plain' }]
  }
  const answerStart = Number(target.answerLocalStart)
  const answerEnd = Number(target.answerLocalEnd)
  const hasAnswerRange = Number.isFinite(answerStart)
    && Number.isFinite(answerEnd)
    && answerEnd > answerStart
    && answerStart >= localStart
    && answerEnd <= localEnd

  if (!hasAnswerRange) {
    return [
      { text: text.slice(0, localStart), kind: 'plain' },
      { text: text.slice(localStart, localEnd), kind: 'chunk' },
      { text: text.slice(localEnd), kind: 'plain' }
    ].filter(segment => segment.text)
  }

  return [
    { text: text.slice(0, localStart), kind: 'plain' },
    { text: text.slice(localStart, answerStart), kind: 'chunk' },
    { text: text.slice(answerStart, answerEnd), kind: 'answer' },
    { text: text.slice(answerEnd, localEnd), kind: 'chunk' },
    { text: text.slice(localEnd), kind: 'plain' }
  ].filter(segment => segment.text)
})
const hasPrevChapter = computed(() => currentChapterIndex.value > 0)
const hasNextChapter = computed(() => currentChapterIndex.value < chapters.value.length - 1)
const wordCount = computed(() => (book.value.content || '').length)
const readTime = computed(() => {
  const mins = Math.max(1, Math.ceil(wordCount.value / 300))
  return mins >= 60 ? `${Math.floor(mins / 60)}小时${mins % 60}分钟` : `${mins} 分钟`
})

const chatInput = ref('')
const chatLoading = ref(false)
const agentReply = ref('')
const qaAnswer = ref('')
const agentResults = ref([])
const agentExamples = ref([])
const defaultAgentExamples = {
  summary: ['生成这章节的摘要', '生成这本书的摘要'],
  qa: ['孙少平在哪里打工？', '孙少平为什么离开双水村？', '田润叶喜欢谁？', '少安办砖厂遇到了什么困难？'],
  semantic_retrieval: ['福军和爱云', '煤矿打工', '双水村', '砖厂遇到困难']
}
const implicitModulePrompts = {
  summary: '生成这章节的摘要',
  qa: '针对这本书进行智能问答',
  semantic_retrieval: '在这本书中检索关键词'
}
const implicitPromptSet = new Set(Object.values(implicitModulePrompts))
const topKOptions = [2, 5, 10, 20]
const searchTopK = ref(Number(localStorage.getItem('agentSearchTopK') || '5'))
if (!topKOptions.includes(searchTopK.value)) searchTopK.value = 5
const qaVerificationEnabled = ref(localStorage.getItem('qaVerificationEnabled') === '1')
const selectedModule = ref('semantic_retrieval')
const retrievalProgress = ref(0)
const retrievalChunkCount = ref(0)
const retrievalVectorCount = ref(0)
const selectedModuleLabel = computed(() => {
  if (selectedModule.value === 'summary') return '摘要模式'
  if (selectedModule.value === 'qa') return '问答模式'
  return '检索模式'
})
const chatPlaceholder = computed(() => {
  if (selectedModule.value === 'summary') return '直接发送生成当前章节摘要，也可输入“生成这本书的摘要”'
  if (selectedModule.value === 'qa') return '输入关于本书的问题...'
  return '输入要检索的人物、事件或关键词...'
})
const visibleAgentExamples = computed(() => {
  return agentExamples.value.length
    ? agentExamples.value
    : defaultAgentExamples[selectedModule.value] || []
})
const retrievalStatus = computed(() => String(book.value.retrieval_index_status || 'PENDING').toUpperCase())
const retrievalReady = computed(() => retrievalStatus.value === 'READY')
const showRetrievalProgress = computed(() => retrievalStatus.value !== 'READY' && retrievalStatus.value !== 'FAILED')
const retrievalStatusLabel = computed(() => {
  if (retrievalStatus.value === 'READY') return '已完成'
  if (retrievalStatus.value === 'FAILED') return '构建失败'
  if (retrievalStatus.value === 'RUNNING') return '构建中'
  return '待构建'
})
const retrievalStatusTagType = computed(() => {
  if (retrievalStatus.value === 'READY') return 'success'
  if (retrievalStatus.value === 'FAILED') return 'danger'
  if (retrievalStatus.value === 'RUNNING') return 'warning'
  return 'info'
})
const retrievalStatusText = computed(() => {
  const msg = cleanDisplayText(book.value.retrieval_index_message || '')
  if (msg) return msg
  if (retrievalStatus.value === 'READY') return '检索chunk已完成，可进行检索或问答。'
  if (retrievalStatus.value === 'FAILED') return '检索chunk构建失败，请重试重建。'
  return '正在划分检索chunk，完成后可进行检索或问答。'
})
let retrievalStatusTimer = null
let bookSummaryTaskTimer = null
const chapterSummaryIntentPattern = /(这章|本章|章节|当前章)/
const bookSummaryIntentPattern = /(这本书|全书|整本书|本书)/

function normalizeChapters(data) {
  const apiChapters = Array.isArray(data?.chapters) ? data.chapters : []
  if (apiChapters.length) {
    return apiChapters.map((chapter, index) => {
      const title = chapter.chapter_title || chapter.title || `第 ${index + 1} 章`
      const charStart = Number(chapter.char_start ?? chapter.charStart ?? 0)
      const charEnd = Number(chapter.char_end ?? chapter.charEnd ?? charStart)
      return buildChapterView({
        key: chapter.id || chapter.chapter_id || `${chapter.chapter_no || index + 1}-${index}`,
        chapterId: Number(chapter.id || chapter.chapter_id || 0),
        no: Number(chapter.chapter_no || index + 1),
        title,
        content: chapter.chapter_content || chapter.content || '',
        charStart,
        charEnd
      })
    })
  }
  return splitContentToChapters(data?.content || '')
}

function buildChapterView(chapter) {
  const raw = String(chapter.content || '').trim()
  const title = chapter.title || `第 ${chapter.no} 章`
  let displayContent = raw
  let contentCharStart = Number(chapter.charStart || 0)

  if (raw.startsWith(title)) {
    const rest = raw.slice(title.length)
    const leadingWhitespaceLength = rest.length - rest.trimStart().length
    displayContent = rest.trimStart()
    contentCharStart += title.length + leadingWhitespaceLength
  }

  return {
    ...chapter,
    title,
    content: displayContent || raw,
    charStart: Number(chapter.charStart || 0),
    contentCharStart,
    charEnd: Number(chapter.charEnd || contentCharStart + displayContent.length)
  }
}

function splitContentToChapters(content) {
  const text = String(content || '').trim()
  if (!text) return []

  const headingPattern = /^\s*(第[零〇一二三四五六七八九十百千万\d]+[章节回卷部篇][^\r\n]{0,80}|Chapter\s+\d+[^\r\n]{0,80}|\d{1,3}[、．\s]+[^\r\n]{1,80})\s*$/gim
  const starts = []
  let match

  while ((match = headingPattern.exec(text)) !== null) {
    const title = match[1].trim()
    if (title) {
      const titleOffset = match.index + Math.max(0, match[0].indexOf(match[1]))
      starts.push({ offset: titleOffset, title })
    }
    if (match[0].length === 0) headingPattern.lastIndex++
  }

  if (!starts.length || starts[0].offset > 400) {
    starts.unshift({ offset: 0, title: '正文' })
  }

  return starts.map((start, index) => {
    const end = starts[index + 1]?.offset ?? text.length
    const raw = text.slice(start.offset, end).trim()
    return buildChapterView({
      key: `${index + 1}-${start.offset}`,
      no: index + 1,
      title: start.title || `第 ${index + 1} 章`,
      content: raw,
      charStart: start.offset,
      charEnd: end
    })
  })
}

function changeFontSize(delta) {
  fontSize.value = Math.max(12, Math.min(26, fontSize.value + delta))
  localStorage.setItem('readFontSize', fontSize.value)
  nextTick(updateProgress)
}

function progressKey() {
  return `read-state-${bookId}`
}

function saveReadState() {
  const payload = {
    chapterIndex: currentChapterIndex.value,
    chapterProgress: chapterProgress.value,
    readProgress: readProgress.value,
    scrollTop: centerRef.value?.scrollTop || 0,
    savedAt: Date.now()
  }
  localStorage.setItem(progressKey(), JSON.stringify(payload))
  localStorage.setItem(`read-progress-${bookId}`, String(readProgress.value))
}

function getContentScrollRange() {
  const el = centerRef.value
  const contentEl = contentRef.value
  if (!el || !contentEl) return { top: 0, max: 0 }

  const top = Math.max(0, contentEl.offsetTop - 12)
  const bottom = contentEl.offsetTop + contentEl.offsetHeight
  const max = Math.max(0, bottom - el.clientHeight - top)
  return { top, max }
}

function updateProgress() {
  if (restoring) return
  const totalChapters = Math.max(1, chapters.value.length)
  const { top, max } = getContentScrollRange()
  const scrollTop = centerRef.value?.scrollTop || 0
  const chapterRatio = max <= 0 ? 1 : Math.max(0, Math.min(1, (scrollTop - top) / max))

  chapterProgress.value = Math.round(chapterRatio * 100)
  readProgress.value = Math.min(100, Math.round(((currentChapterIndex.value + chapterRatio) / totalChapters) * 100))
  saveReadState()
}

function restoreReadState() {
  const savedState = safeParse(localStorage.getItem(progressKey()))
  const fallbackProgress = parseInt(localStorage.getItem(`read-progress-${bookId}`) || '0')
  const lastIndex = Math.max(0, chapters.value.length - 1)

  if (savedState && Number.isFinite(savedState.chapterIndex)) {
    currentChapterIndex.value = Math.min(lastIndex, Math.max(0, savedState.chapterIndex))
    fetchLatestChapterSummary(false)
    nextTick(() => {
      restoring = true
      const el = centerRef.value
      if (el) {
        el.scrollTo({ top: Math.max(0, Number(savedState.scrollTop || 0)), behavior: 'auto' })
      }
      restoring = false
      updateProgress()
    })
    return
  }

  if (fallbackProgress > 0 && chapters.value.length) {
    const guessedIndex = Math.min(lastIndex, Math.floor((fallbackProgress / 100) * chapters.value.length))
    currentChapterIndex.value = guessedIndex
  }
  fetchLatestChapterSummary(false)
  nextTick(() => scrollToReadingTop('auto'))
}

function safeParse(value) {
  try {
    return value ? JSON.parse(value) : null
  } catch {
    return null
  }
}

function scrollToReadingTop(behavior = 'smooth') {
  const el = centerRef.value
  if (!el) return
  const { top } = getContentScrollRange()
  restoring = true
  el.scrollTo({ top, behavior })
  setTimeout(() => {
    restoring = false
    updateProgress()
  }, behavior === 'smooth' ? 260 : 0)
}

function resetChapterAgentState() {
  activeHighlight.value = null
  agentReply.value = ''
  qaAnswer.value = ''
  agentResults.value = []
}

function handleChapterChange() {
  resetChapterAgentState()
  chapterSummary.value = ''
  fetchLatestChapterSummary(false)
  nextTick(() => {
    scrollToReadingTop('smooth')
    saveReadState()
  })
}

function goToChapter(index, options = {}) {
  if (index < 0 || index >= chapters.value.length) return
  if (!options.keepHighlight) {
    activeHighlight.value = null
  }
  currentChapterIndex.value = index
  handleChapterChange()
}

function goPrevChapter() {
  if (hasPrevChapter.value) goToChapter(currentChapterIndex.value - 1)
}

function goNextChapter() {
  if (hasNextChapter.value) goToChapter(currentChapterIndex.value + 1)
}

function selectChapterFromDrawer(index) {
  showCatalogDrawer.value = false
  goToChapter(index)
}

function resultKey(item, index = 0) {
  return `${item.retrieval_chunk_id || item.chunk_id || 'result'}-${item.subchunk_no || 0}-${index}`
}

function resolveAgentTarget(item, index = 0) {
  const charStart = Number(item.char_start ?? 0)
  const charEnd = Number(item.char_end ?? charStart)
  const chapterNo = Number(item.chapter_no ?? 0)
  let chapterIndex = -1

  if (item.match_type === 'qa_evidence' && chapterNo > 0) {
    chapterIndex = chapters.value.findIndex(chapter => Number(chapter.no) === chapterNo)
  }

  if (chapterIndex < 0 && Number.isFinite(charStart)) {
    chapterIndex = chapters.value.findIndex(chapter => {
      const start = Number(chapter.charStart || 0)
      const end = Number(chapter.charEnd || 0)
      return charStart >= start && charStart < end
    })
  }

  if (chapterIndex < 0 && Number.isFinite(charEnd)) {
    chapterIndex = chapters.value.findIndex(chapter => {
      const start = Number(chapter.charStart || 0)
      const end = Number(chapter.charEnd || 0)
      return charEnd > start && charEnd <= end
    })
  }

  if (chapterIndex < 0 && chapterNo > 0) {
    chapterIndex = chapters.value.findIndex(chapter => Number(chapter.no) === chapterNo)
  }

  if (chapterIndex < 0) return null
  const chapter = chapters.value[chapterIndex]
  const localRange = resolveLocalEvidenceRange(chapter, item)
  const answerLocalRange = resolveLocalAnswerRange(chapter, item, localRange)
  return {
    resultKey: resultKey(item, index),
    chunkId: item.chunk_id,
    retrievalChunkId: item.retrieval_chunk_id,
    chapterIndex,
    localStart: localRange?.start,
    localEnd: localRange?.end,
    answerLocalStart: answerLocalRange?.start,
    answerLocalEnd: answerLocalRange?.end,
    charStart,
    charEnd: Math.max(charEnd, charStart + 1)
  }
}

function resolveLocalEvidenceRange(chapter, item) {
  const chapterText = chapter?.content || ''
  if (!chapterText) return null
  if (item.match_type !== 'qa_evidence') {
    const precise = resolveAbsoluteLocalRange(chapter, item)
    if (precise) return precise
  }

  const candidates = [
    cleanDisplayText(item.answer),
    cleanDisplayText(item.snippet),
  ].filter(text => text.length >= 2)

  for (const candidate of candidates) {
    const exactIndex = chapterText.indexOf(candidate)
    if (exactIndex >= 0) {
      return { start: exactIndex, end: exactIndex + candidate.length }
    }

    const compactCandidate = candidate.replace(/\s+/g, '')
    if (compactCandidate.length >= 6) {
      const probe = compactCandidate.slice(0, Math.min(24, compactCandidate.length))
      const compactChapter = chapterText.replace(/\s+/g, '')
      const compactIndex = compactChapter.indexOf(probe)
      if (compactIndex >= 0) {
        const rawIndex = findRawIndexFromCompactIndex(chapterText, compactIndex)
        if (rawIndex >= 0) {
          const rawEnd = findRawIndexFromCompactIndex(chapterText, compactIndex + compactCandidate.length)
          return {
            start: rawIndex,
            end: rawEnd >= 0 ? rawEnd : Math.min(chapterText.length, rawIndex + candidate.length)
          }
        }
      }
    }
  }
  return null
}

function resolveAbsoluteLocalRange(chapter, item) {
  const charStart = Number(item.char_start ?? NaN)
  const charEnd = Number(item.char_end ?? NaN)
  if (!Number.isFinite(charStart) || !Number.isFinite(charEnd) || charEnd <= charStart) {
    return null
  }

  const chapterText = chapter?.content || ''
  const baseStart = Number(chapter?.contentCharStart ?? chapter?.charStart ?? 0)
  const localStart = Math.max(0, Math.min(chapterText.length, charStart - baseStart))
  const localEnd = Math.max(localStart, Math.min(chapterText.length, charEnd - baseStart))
  if (localEnd <= localStart) {
    return null
  }
  return { start: localStart, end: localEnd }
}

function resolveLocalAnswerRange(chapter, item, chunkRange) {
  if (!chapter || !chunkRange) return null
  const answerText = cleanDisplayText(item.answer)
  const chapterText = chapter.content || ''
  const start = Number(chunkRange.start)
  const end = Number(chunkRange.end)
  if (!answerText || answerText.length < 1 || end <= start) return null

  const answerCharStart = Number(item.answer_char_start ?? NaN)
  const answerCharEnd = Number(item.answer_char_end ?? NaN)
  if (Number.isFinite(answerCharStart) && Number.isFinite(answerCharEnd) && answerCharEnd > answerCharStart) {
    const baseStart = Number(chapter.contentCharStart ?? chapter.charStart ?? 0)
    const localStart = Math.max(start, Math.min(end, answerCharStart - baseStart))
    const localEnd = Math.max(localStart, Math.min(end, answerCharEnd - baseStart))
    if (localEnd > localStart) {
      return { start: localStart, end: localEnd }
    }
  }

  const chunkText = chapterText.slice(start, end)
  const hit = chunkText.indexOf(answerText)
  if (hit >= 0) {
    return { start: start + hit, end: start + hit + answerText.length }
  }
  return null
}

function findRawIndexFromCompactIndex(text, compactIndex) {
  let compactCount = 0
  for (let i = 0; i < text.length; i++) {
    if (/\s/.test(text[i])) continue
    if (compactCount === compactIndex) return i
    compactCount++
  }
  return compactCount === compactIndex ? text.length : -1
}

function jumpToAgentResult(item, index = 0) {
  const target = resolveAgentTarget(item, index)
  if (!target) {
    ElMessage.warning('未能定位到对应章节')
    return
  }

  currentChapterIndex.value = target.chapterIndex
  nextTick(() => {
    activeHighlight.value = target
    nextTick(() => {
      const marks = highlightRefs.value
      const mark = Array.isArray(marks) ? marks[0] : marks
      if (mark?.scrollIntoView) {
        mark.scrollIntoView({ behavior: 'smooth', block: 'center' })
      } else {
        scrollToReadingTop('smooth')
      }
      saveReadState()
    })
  })
}

function formatAgentMatch(item) {
  if (Number(item.qa_evidence_hit || 0) === 1 || item.match_type === 'qa_evidence') {
    return `问答证据 · confidence ${Number(item.qa_confidence || 0).toFixed(4)}`
  }
  if (item.match_type === 'keyword') {
    return `关键词命中 · score ${Number(item.semantic_score || 0).toFixed(4)}`
  }
  return `语义匹配 · score ${Number(item.semantic_score || 0).toFixed(4)}`
}

function cleanDisplayText(value) {
  return String(value || '')
    .replace(/\uFFFD/g, '')
    .replace(/[^\S\r\n]+/g, ' ')
    .trim()
}

onMounted(async () => {
  await fetchBook()
  startRetrievalStatusPolling()
  await nextTick()
  if (centerRef.value) {
    centerRef.value.addEventListener('scroll', updateProgress, { passive: true })
  }
  restoreReadState()
})

onUnmounted(() => {
  if (centerRef.value) {
    centerRef.value.removeEventListener('scroll', updateProgress)
  }
  stopRetrievalStatusPolling()
  stopBookSummaryTaskPolling()
})

async function fetchBook() {
  try {
    if (!bookId || Number.isNaN(Number(bookId))) {
      ElMessage.error('书籍ID无效')
      router.push('/bookshelf')
      return
    }
    await request.get('/csrf/')
    const res = await request.get(`/book/detail/${bookId}/`)
    if (res.code === 200) {
      book.value = res.data || {}
      isCollected.value = !!res.data?.is_collect
      if (!chapters.value.length && book.value.content) {
        ElMessage.warning('未识别到章节标题，已按全文阅读展示')
      }
      await fetchLatestBookSummary(false)
      await fetchLatestChapterSummary(false)
    } else {
      ElMessage.error(res.msg || '书籍加载失败')
      router.push('/bookshelf')
    }
  } catch {
    router.push('/bookshelf')
  }
}

function extractSummaryText(data) {
  return cleanDisplayText(
    data?.chapterSummary ||
    data?.bookSummary ||
    data?.summary ||
    ''
  )
}

function buildChapterSummaryPayload() {
  const chapter = currentChapter.value || {}
  const payload = {
    type: 'chapter',
    scope: 'chapter',
    summaryMode: 'quality',
    profile: 'balanced',
    bookId: Number(bookId)
  }

  const chapterId = Number(chapter.chapterId || 0)
  if (chapterId > 0) {
    payload.chapterId = chapterId
  } else {
    payload.chapterNo = Number(chapter.no || currentChapterIndex.value + 1)
  }
  return payload
}

async function fetchLatestChapterSummary(showErrorToast = false) {
  const chapter = currentChapter.value || {}
  const chapterId = Number(chapter.chapterId || 0)
  if (!Number.isFinite(chapterId) || chapterId <= 0) {
    chapterSummary.value = ''
    return false
  }
  try {
    const res = await request.get('/summary/latest/chapter', {
      params: {
        bookId: Number(bookId),
        chapterId
      }
    })
    if (res.code === 200) {
      chapterSummary.value = extractSummaryText(res.data)
      return !!chapterSummary.value
    }
    chapterSummary.value = ''
    if (showErrorToast) {
      ElMessage.warning(res.msg || '暂无章节摘要')
    }
    return false
  } catch {
    chapterSummary.value = ''
    return false
  }
}

async function fetchLatestBookSummary(showErrorToast = false) {
  try {
    const res = await request.get('/summary/latest/book', {
      params: { bookId: Number(bookId) }
    })
    if (res.code === 200) {
      bookSummary.value = extractSummaryText(res.data)
      return !!bookSummary.value
    }
    bookSummary.value = ''
    if (showErrorToast) {
      ElMessage.warning(res.msg || '暂无全书摘要')
    }
    return false
  } catch {
    bookSummary.value = ''
    return false
  }
}

async function generateChapterSummary(forceRegenerate = false, showSuccessToast = true) {
  chapterSummaryLoading.value = true
  try {
    const payload = {
      ...buildChapterSummaryPayload(),
      regenerate: forceRegenerate
    }
    const res = await request.post('/summary/generate/chapter', payload)
    if (res.code !== 200) {
      ElMessage.error(res.msg || '章节摘要生成失败')
      return false
    }
    chapterSummary.value = extractSummaryText(res.data)
    if (showSuccessToast) {
      ElMessage.success('章节摘要已生成')
    }
    return true
  } finally {
    chapterSummaryLoading.value = false
  }
}

function stopBookSummaryTaskPolling() {
  if (bookSummaryTaskTimer) {
    clearInterval(bookSummaryTaskTimer)
    bookSummaryTaskTimer = null
  }
}

async function pollBookSummaryTask(taskId) {
  const started = Date.now()
  return new Promise((resolve) => {
    stopBookSummaryTaskPolling()
    bookSummaryTaskTimer = setInterval(async () => {
      try {
        const res = await request.get(`/summary/task/${taskId}`)
        if (res.code !== 200) {
          stopBookSummaryTaskPolling()
          resolve({ ok: false, error: res.msg || '查询摘要任务失败' })
          return
        }
        const data = res.data || {}
        const status = String(data.status || '').toUpperCase()
        if (status === 'SUCCESS') {
          stopBookSummaryTaskPolling()
          resolve({ ok: true, response: data.result || null })
          return
        }
        if (status === 'FAILED') {
          stopBookSummaryTaskPolling()
          resolve({ ok: false, error: data.error || '全书摘要生成失败' })
          return
        }
        if (Date.now() - started > 30 * 60 * 1000) {
          stopBookSummaryTaskPolling()
          resolve({ ok: false, error: '全书摘要任务超时' })
        }
      } catch {
        stopBookSummaryTaskPolling()
        resolve({ ok: false, error: '全书摘要任务轮询失败' })
      }
    }, 2000)
  })
}

async function generateBookSummary(forceRegenerate = false, showSuccessToast = true) {
  bookSummaryLoading.value = true
  try {
    const res = await request.post('/summary/generate/book/async', {
      type: 'book',
      scope: 'book',
      bookId: Number(bookId),
      summaryMode: 'quality',
      profile: 'balanced',
      regenerate: forceRegenerate
    })
    if (res.code !== 200) {
      ElMessage.error(res.msg || '全书摘要生成失败')
      return false
    }

    const task = res.data || {}
    if (String(task.status || '').toUpperCase() === 'SUCCESS' && task.result) {
      bookSummary.value = extractSummaryText(task.result)
      if (showSuccessToast) ElMessage.success(task.cached ? '已加载全书摘要（缓存）' : '全书摘要已生成')
      return true
    }

    const taskId = task.taskId
    if (!taskId) {
      ElMessage.error('全书摘要任务创建失败')
      return false
    }

    const done = await pollBookSummaryTask(taskId)
    if (!done.ok) {
      ElMessage.error(done.error || '全书摘要生成失败')
      return false
    }
    bookSummary.value = extractSummaryText(done.response)
    if (showSuccessToast) {
      ElMessage.success('全书摘要已生成')
    }
    return true
  } finally {
    stopBookSummaryTaskPolling()
    bookSummaryLoading.value = false
  }
}

async function regenerateChapterSummary() {
  if (!chapters.value.length) return
  await generateChapterSummary(true, true)
}

async function regenerateBookSummary() {
  if (!chapters.value.length) return
  await generateBookSummary(true, true)
}

async function generateSummary() {
  if (!chapters.value.length) return
  await generateChapterSummary(false, true)
}

async function toggleCollect() {
  collectLoading.value = true
  try {
    const res = await request.post('/book/collect/', {
      book_id: bookId,
      is_collect: !isCollected.value
    })
    if (res.code === 200) {
      isCollected.value = !isCollected.value
      ElMessage.success(res.msg || (isCollected.value ? '已收藏' : '已取消收藏'))
    }
  } finally {
    collectLoading.value = false
  }
}

function usePrompt(text) {
  chatInput.value = text
}

function setModule(module) {
  selectedModule.value = module
  agentExamples.value = []
  if (implicitPromptSet.has(chatInput.value.trim())) {
    chatInput.value = ''
  }
}

function saveSearchTopK() {
  if (!topKOptions.includes(searchTopK.value)) {
    searchTopK.value = 5
  }
  localStorage.setItem('agentSearchTopK', String(searchTopK.value))
}

function saveQaVerificationEnabled() {
  localStorage.setItem('qaVerificationEnabled', qaVerificationEnabled.value ? '1' : '0')
}

function resolveSummaryIntent(text) {
  const normalized = String(text || '').replace(/\s+/g, '')
  if (!normalized.includes('摘要')) {
    return null
  }
  if (bookSummaryIntentPattern.test(normalized)) {
    return 'book'
  }
  if (chapterSummaryIntentPattern.test(normalized)) {
    return 'chapter'
  }
  if (selectedModule.value === 'summary' || normalized.includes('生成摘要')) {
    return 'chapter'
  }
  return null
}

async function sendChat() {
  const inputText = chatInput.value.trim()
  const text = inputText || (selectedModule.value === 'summary' ? implicitModulePrompts.summary : '')
  if (!text) {
    ElMessage.warning(selectedModule.value === 'qa' ? '请输入问题' : '请输入检索关键词')
    return
  }
  chatLoading.value = true
  activeHighlight.value = null
  qaAnswer.value = ''
  try {
    const summaryIntent = resolveSummaryIntent(text)
    if (summaryIntent === 'chapter') {
      const ok = await generateChapterSummary(false, false)
      if (ok) {
        agentReply.value = '章节摘要已生成，见章节标题下方。'
        agentResults.value = []
        agentExamples.value = defaultAgentExamples.summary
      }
      return
    }
    if (summaryIntent === 'book') {
      const ok = await generateBookSummary(false, false)
      if (ok) {
        agentReply.value = '全书摘要已生成，见书籍信息右侧。'
        agentResults.value = []
        agentExamples.value = defaultAgentExamples.summary
      }
      return
    }

    const res = selectedModule.value === 'qa'
      ? await request.post('/rag-qa/ask', {
          book_id: Number(bookId),
          question: text,
          top_k: searchTopK.value,
          qa_verification_enabled: qaVerificationEnabled.value
        })
      : await request.post('/agent/chat/', {
          book_id: Number(bookId),
          message: text,
          module: selectedModule.value,
          top_k: searchTopK.value
        })
    if (res.code !== 200) {
      ElMessage.error(res.msg || 'Agent 调用失败')
      return
    }
    const data = res.data || {}
    agentReply.value = cleanDisplayText(data.message)
    qaAnswer.value = data.resolved_module === 'qa' && data.answer ? cleanDisplayText(data.answer) : ''
    agentResults.value = Array.isArray(data.results)
      ? data.results.map(item => ({
          ...item,
          answer: cleanDisplayText(item.answer),
          snippet: cleanDisplayText(item.snippet)
        }))
      : []
    agentExamples.value = Array.isArray(data.input_examples) && data.input_examples.length
      ? data.input_examples
      : []
    if (data.resolved_module === 'qa') {
      if (data.qa_success) {
        ElMessage.success('已生成问答答案')
      } else {
        ElMessage.warning(data.message || '未能生成稳定答案')
      }
    } else if (data.retrieval_index_status && String(data.retrieval_index_status).toUpperCase() !== 'READY') {
      ElMessage.info(data.message || '正在划分检索chunk，完成后可进行检索或问答。')
    } else if (data.resolved_module !== 'semantic_retrieval') {
      ElMessage.info(data.message || '当前仅接入语义检索与问答模块')
    } else if (agentResults.value.length) {
      ElMessage.success(`已返回 ${agentResults.value.length} 条语义检索结果`)
    }
  } finally {
    chatLoading.value = false
  }
}

function stopRetrievalStatusPolling() {
  if (retrievalStatusTimer) {
    clearInterval(retrievalStatusTimer)
    retrievalStatusTimer = null
  }
}

function applyRetrievalStatus(statusData) {
  if (!statusData) return
  book.value = {
    ...book.value,
    retrieval_index_status: statusData.retrieval_index_status,
    retrieval_index_message: statusData.retrieval_index_message,
    retrieval_index_updated_at: statusData.retrieval_index_updated_at
  }
  retrievalChunkCount.value = Number(statusData.retrieval_chunk_count || 0)
  retrievalVectorCount.value = Number(statusData.retrieval_vector_count || 0)

  const status = String(statusData.retrieval_index_status || '').toUpperCase()
  if (status === 'READY') {
    retrievalProgress.value = 100
  } else if (status === 'FAILED') {
    retrievalProgress.value = 0
  } else {
    retrievalProgress.value = Math.max(0, Math.min(99, Number(statusData.retrieval_progress || 0)))
  }
}

async function pollRetrievalStatusOnce() {
  const res = await request.get(`/book/index-status/${bookId}/`)
  if (res.code !== 200 || !res.data) return null
  applyRetrievalStatus(res.data)
  return res.data
}

function startRetrievalStatusPolling() {
  stopRetrievalStatusPolling()
  pollRetrievalStatusOnce().catch(() => {})
  if (retrievalReady.value) return
  retrievalStatusTimer = setInterval(async () => {
    const previous = retrievalStatus.value
    try {
      const statusData = await pollRetrievalStatusOnce()
      if (!statusData) return
      if (previous !== 'READY' && retrievalStatus.value === 'READY') {
        ElMessage.success('划分检索chunk完成，可进行检索或问答。')
        agentReply.value = '划分检索chunk完成，可进行检索或问答。'
        stopRetrievalStatusPolling()
      }
      if (retrievalStatus.value === 'FAILED') {
        stopRetrievalStatusPolling()
      }
    } catch {
      // ignore transient poll failures
    }
  }, 5000)
}
</script>

<style scoped>
.app-shell {
  height: 100vh;
  background: #f6f7fb;
  display: flex;
  flex-direction: column;
}

.read-progressbar {
  position: fixed;
  top: 0;
  left: 0;
  height: 3px;
  z-index: 200;
  background: linear-gradient(90deg, #111827, #4f7cff, #67c23a);
  transition: width 0.15s ease;
}

.topbar {
  height: 56px;
  background: #ffffff;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 16px;
  border-bottom: 1px solid #edf0f5;
  gap: 12px;
}
.left-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.title {
  font-size: 14px;
  font-weight: 600;
  max-width: 360px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.top-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.chapter-select { width: 260px; }
.font-ctrl { display: flex; align-items: center; gap: 4px; }
.font-num { min-width: 24px; text-align: center; font-size: 12px; color: #6b7280; }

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
.center-panel { padding-bottom: 110px; }

.panel-title {
  font-size: 13px;
  font-weight: 700;
  color: #111827;
  margin-bottom: 12px;
}
.catalog-list,
.drawer-catalog {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.catalog-item,
.drawer-catalog-item {
  width: 100%;
  border: 1px solid #eef1f6;
  border-radius: 8px;
  padding: 9px 10px;
  background: #fff;
  color: #374151;
  cursor: pointer;
  text-align: left;
  display: flex;
  align-items: flex-start;
  gap: 8px;
}
.catalog-item.active,
.drawer-catalog-item.active {
  border-color: #4f7cff;
  background: #f5f8ff;
  color: #1f4fd6;
}
.catalog-no {
  flex: 0 0 20px;
  font-size: 11px;
  color: #9aa3b2;
}
.catalog-title {
  min-width: 0;
  font-size: 12px;
  line-height: 1.45;
}
.drawer-catalog-item {
  display: block;
}
.drawer-catalog-item span {
  display: block;
  font-size: 11px;
  color: #9aa3b2;
  margin-bottom: 4px;
}
.drawer-catalog-item strong {
  font-size: 13px;
  line-height: 1.5;
}

.book-hero {
  display: flex;
  gap: 22px;
  align-items: stretch;
  background: #ffffff;
  border-radius: 16px;
  padding: 18px;
  border: 1px solid #eef1f6;
  margin-bottom: 16px;
}
.hero-cover {
  position: relative;
  flex-shrink: 0;
  width: 100px;
  height: 140px;
  border-radius: 10px;
  overflow: hidden;
}
.hero-char {
  position: absolute;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  font-size: 42px;
  font-weight: 900;
  color: rgba(255,255,255,0.9);
  z-index: 1;
}
.hero-img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; z-index: 2; }
.hero-detail { flex: 1; min-width: 0; }
.hero-title { font-size: 20px; font-weight: 800; margin: 0 0 10px; }
.hero-meta { display: flex; gap: 12px; flex-wrap: wrap; margin-bottom: 16px; }
.hero-meta span { display: flex; align-items: center; gap: 4px; font-size: 13px; color: #6b7280; }
.hero-stats { display: flex; gap: 20px; }
.stat { text-align: center; }
.stat-n { font-size: 18px; font-weight: 800; color: #111827; }
.stat-l { font-size: 11px; color: #9aa3b2; margin-top: 4px; }

.summary-card,
.agent-card {
  border-radius: 14px;
  padding: 16px;
  margin-bottom: 16px;
}
.summary-card {
  background: #f7f9ff;
  border: 1px solid #e1e7ff;
}
.book-summary-card {
  width: 100%;
  background: #f6fff7;
  border-color: #dff4e4;
}
.chapter-summary-card {
  background: #f5f8ff;
  border-color: #dce9ff;
}
.agent-card {
  background: #f7fff8;
  border: 1px solid #dff4e4;
}
.summary-hd,
.agent-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 14px;
  font-weight: 700;
  margin-bottom: 10px;
}
.summary-hd-left {
  display: flex;
  align-items: center;
  gap: 8px;
}
.summary-refresh-btn {
  padding: 4px;
  color: #6b7280;
}
.summary-loading { font-size: 13px; color: #6b7280; }
.summary-text,
.agent-text {
  font-size: 13px;
  line-height: 1.8;
  color: #374151;
  margin: 0;
}
.agent-text { margin-bottom: 10px; }
.summary-placeholder {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
  color: #9aa3b2;
}
.agent-result-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.agent-result-item {
  border: 1px solid #e5f2e8;
  background: #ffffff;
  border-radius: 10px;
  padding: 10px;
}
.agent-result-meta {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  font-size: 12px;
  color: #6b7280;
  margin-bottom: 6px;
}
.agent-result-snippet {
  font-size: 13px;
  line-height: 1.7;
  color: #111827;
}

.content-card {
  background: #ffffff;
  border-radius: 16px;
  padding: 18px 20px;
  border: 1px solid #eef1f6;
}
.content-hd {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 18px;
  border-bottom: 1px solid #eef1f6;
  padding-bottom: 12px;
}
.chapter-kicker {
  font-size: 12px;
  color: #9aa3b2;
  margin-bottom: 6px;
}
.chapter-title {
  margin: 0;
  color: #111827;
  font-size: 19px;
  line-height: 1.4;
}
.progress-label { flex-shrink: 0; font-size: 12px; color: #9aa3b2; }
.book-content {
  color: #2d3748;
  white-space: pre-wrap;
  font-family: "Georgia", "Noto Serif SC", "SimSun", serif;
  max-width: 760px;
  margin: 0 auto;
  word-break: break-word;
  overflow-wrap: anywhere;
}
.chapter-bottom-nav {
  max-width: 760px;
  margin: 34px auto 0;
  padding-top: 18px;
  border-top: 1px solid #eef1f6;
  display: flex;
  justify-content: center;
  gap: 10px;
  flex-wrap: wrap;
}

.panel-section { margin-top: 18px; }
.section-title { font-size: 12px; font-weight: 700; margin-bottom: 8px; color: #111827; }
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}
.section-title.no-margin {
  margin-bottom: 0;
}
.qa-verify-toggle {
  display: flex;
  align-items: center;
  gap: 6px;
}
.qa-verify-label {
  font-size: 11px;
  color: #6b7280;
  white-space: nowrap;
}
.muted { font-size: 12px; color: #9aa3b2; line-height: 1.6; }
.muted-tight {
  margin: 2px 0 8px;
  font-size: 11px;
  line-height: 1.5;
}
.nav-actions { display: flex; gap: 6px; margin-top: 10px; }
.stat-card {
  border: 1px solid #eef1f6;
  border-radius: 10px;
  padding: 10px;
  background: #fafbff;
}
.stat-num { font-size: 18px; font-weight: 800; }
.stat-label { font-size: 12px; color: #9aa3b2; }
.chapter-stat {
  margin-top: 10px;
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: #6b7280;
}
.chapter-stat strong { color: #111827; }
.agent-side-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.agent-side-title {
  margin-bottom: 0;
}
.agent-side-tags {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.agent-side-text {
  margin: 0 0 10px;
  font-size: 12px;
  line-height: 1.7;
  color: #4b5563;
}
.retrieval-progress-wrap {
  margin: 8px 0 10px;
}
.retrieval-progress-meta {
  margin-top: 6px;
  font-size: 11px;
  color: #9aa3b2;
}
.qa-answer-box {
  margin-bottom: 10px;
  border: 1px solid #dce9ff;
  border-radius: 8px;
  background: #f5f8ff;
  padding: 9px 10px;
}
.qa-answer-box span {
  display: block;
  font-size: 11px;
  color: #6b7280;
  margin-bottom: 4px;
}
.qa-answer-box strong {
  display: block;
  font-size: 13px;
  line-height: 1.6;
  color: #111827;
  font-weight: 700;
  word-break: break-word;
}
.agent-results-box {
  border: 1px solid #dce9ff;
  border-radius: 8px;
  overflow: hidden;
  background: #fbfdff;
  display: flex;
  flex-direction: column;
  height: clamp(260px, calc(100vh - 520px), 460px);
  min-height: 0;
}
.agent-results-title {
  flex: 0 0 auto;
  border-bottom: 1px solid #dce9ff;
  background: #f5f8ff;
  color: #1f4fd6;
  padding: 8px 9px;
  font-size: 12px;
  font-weight: 600;
}
.agent-side-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  flex: 1 1 auto;
  min-height: 0;
  max-height: none;
  overflow-y: auto;
  padding: 8px;
}
.agent-side-item {
  flex: 0 0 auto;
  width: 100%;
  border: 1px solid #e5f2e8;
  border-radius: 8px;
  background: #fbfffc;
  text-align: left;
  overflow: hidden;
}
.agent-side-item:hover {
  border-color: #67c23a;
  background: #f2fbf3;
}
.agent-side-item.active {
  border-color: #67c23a;
  background: #f2fbf3;
}
.agent-result-head {
  width: 100%;
  border: 0;
  background: transparent;
  cursor: pointer;
  padding: 9px;
  text-align: left;
}
.agent-side-meta {
  display: block;
  font-size: 11px;
  line-height: 1.5;
  color: #6b7280;
}
.agent-side-meta em {
  display: block;
  font-style: normal;
  color: #9aa3b2;
}
.agent-side-snippet-btn {
  display: block;
  width: 100%;
  border: 0;
  border-top: 1px solid #e5f2e8;
  background: rgba(255, 255, 255, 0.42);
  padding: 8px 9px 10px;
  text-align: left;
  cursor: pointer;
  font-size: 12px;
  line-height: 1.65;
  color: #111827;
  word-break: break-word;
  overflow-wrap: anywhere;
}
.agent-side-snippet-btn:hover {
  background: rgba(103, 194, 58, 0.08);
}
.agent-highlight {
  background: #fff1a8;
  color: inherit;
  border-radius: 3px;
  padding: 1px 2px;
  box-shadow: 0 0 0 1px rgba(245, 158, 11, 0.22);
}

.agent-answer-highlight {
  background: #cfe6ff;
  color: #0f2e6e;
  border-radius: 3px;
  padding: 1px 2px;
  box-shadow: 0 0 0 1px rgba(59, 130, 246, 0.28);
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
  flex-wrap: wrap;
}
.topk-select {
  width: 96px;
}
.module-disabled {
  opacity: 0.55;
  filter: grayscale(0.2);
}
.example-row {
  margin-top: 4px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.example-label {
  font-size: 12px;
  color: #9aa3b2;
}

@media (max-width: 1200px) {
  .shell-body { grid-template-columns: 220px 1fr; }
  .right-panel { display: none; }
}

@media (max-width: 900px) {
  .topbar {
    height: auto;
    align-items: stretch;
    flex-direction: column;
    padding: 10px 12px;
  }
  .top-actions {
    align-items: stretch;
    flex-wrap: wrap;
  }
  .chapter-select { width: 100%; }
  .shell-body { grid-template-columns: 1fr; padding: 10px; }
  .left-panel { display: none; }
  .center-panel { padding-bottom: 150px; }
  .book-hero { gap: 14px; padding: 14px; flex-wrap: wrap; }
  .hero-cover { width: 78px; height: 110px; }
  .book-summary-card { flex: 1 1 100%; }
  .hero-stats { gap: 12px; flex-wrap: wrap; }
  .chat-input-bar { padding-bottom: 14px; }
}
</style>
