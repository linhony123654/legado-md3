<template>
  <div
    class="chapter-wrapper"
    :style="bodyTheme"
    :class="{ night: isNight, day: !isNight, standalone: isStandaloneReader }"
    @click="toggleToolbar"
  >
    <div class="tool-bar" :style="leftBarTheme">
      <div class="tools">
        <el-popover
          placement="right"
          :width="popupWidth"
          trigger="click"
          :show-arrow="false"
          v-model:visible="popCataVisible"
          popper-class="pop-cata"
        >
          <PopCatalog @getContent="getContent" class="popup" />
          <template #reference>
            <div class="tool-icon" :class="{ 'no-point': false }">
              <div class="iconfont">&#58905;</div>
              <div class="icon-text">目录</div>
            </div>
          </template>
        </el-popover>
        <el-popover
          placement="right"
          :width="popupWidth"
          trigger="click"
          :show-arrow="false"
          v-model:visible="readSettingsVisible"
          popper-class="pop-setting"
        >
          <read-settings class="popup" />
          <template #reference>
            <div class="tool-icon" :class="{ 'no-point': noPoint }">
              <div class="iconfont">&#58971;</div>
              <div class="icon-text">设置</div>
            </div>
          </template>
        </el-popover>
        <component :is="isStandaloneReader ? 'button' : 'div'" class="tool-icon" @click="toShelf">
          <div class="iconfont">&#58892;</div>
          <div class="icon-text">书架</div>
        </component>
        <button v-if="isStandaloneReader" type="button" class="tool-icon" :class="{ 'no-point': noPoint }" @click="addBookmarkHere">
          <div class="iconfont">&#58905;</div>
          <div class="icon-text">书签</div>
        </button>
        <button v-if="isStandaloneReader" type="button" class="tool-icon" :class="{ 'no-point': noPoint }" @click="overwriteCloudHere">
          <div class="iconfont">&#58914;</div>
          <div class="icon-text">同步</div>
        </button>
        <div class="tool-icon" :class="{ 'no-point': noPoint }" @click="toTop">
          <div class="iconfont">&#58914;</div>
          <div class="icon-text">顶部</div>
        </div>
        <div
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="toBottom"
        >
          <div class="iconfont">&#58915;</div>
          <div class="icon-text">底部</div>
        </div>
      </div>
    </div>
    <div class="read-bar" :style="rightBarTheme">
      <div class="tools">
        <component
          :is="isStandaloneReader ? 'button' : 'div'"
          :aria-label="isStandaloneReader ? '上一章' : undefined"
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="toPreChapter"
        >
          <div class="iconfont">&#58920;</div>
          <span v-if="miniInterface">上一章</span>
        </component>
        <component
          :is="isStandaloneReader ? 'button' : 'div'"
          :aria-label="isStandaloneReader ? '下一章' : undefined"
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="toNextChapter"
        >
          <span v-if="miniInterface">下一章</span>
          <div class="iconfont">&#58913;</div>
        </component>
      </div>
    </div>
    <div class="chapter-bar"></div>
    <div class="chapter" ref="content" :style="chapterTheme">
      <div class="content">
        <div class="top-bar" ref="top"></div>
        <div
          v-for="data in chapterData"
          :key="data.index"
          :chapterIndex="data.index"
          ref="chapter"
        >
          <chapter-content
            ref="chapterRef"
            :chapterIndex="data.index"
            :contents="data.content"
            :title="data.title"
            :spacing="store.config.spacing"
            :fontSize="fontSize"
            :fontFamily="fontFamily"
            @readedLengthChange="onReadedLengthChange"
            v-if="showContent"
          />
        </div>
        <div class="loading" ref="loading"></div>
        <div class="bottom-bar" ref="bottom"></div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import jump from '@/plugins/jump'
import settings from '@/config/themeConfig'
import API, { type ReaderWebParagraph } from '@api'
import { isStandaloneReader, standalone } from '@/api/standalone'
import { useLoading } from '@/hooks/loading'
import { useThrottleFn } from '@vueuse/shared'
import { isNullOrBlank } from '@/utils/utils'
import { initXboxGamepad } from '@/utils/xboxGamepad'

const content = ref()
// loading spinner
const { isLoading, loadingWrapper } = useLoading(content, '正在获取信息')
const store = useBookStore()
const chapterRequests = new AbortController()
const chapterSignal = chapterRequests.signal
let stopGamepad: (() => void) | undefined
let returnToShelfTimer: number | undefined
let selectedBookUrl: string | undefined
let contentVersion = 0

const {
  catalog,
  popCataVisible,
  readSettingsVisible,
  miniInterface,
  showContent,
  bookProgress,
  theme,
  isNight,
} = storeToRefs(store)

const chapterPos = computed({
  get: () => store.readingBook.chapterPos,
  set: value => (store.readingBook.chapterPos = value),
})
const chapterIndex = computed({
  get: () => store.readingBook.chapterIndex,
  set: value => (store.readingBook.chapterIndex = value),
})
const isSeachBook = computed({
  get: () => store.readingBook.isSeachBook,
  set: value => (store.readingBook.isSeachBook = value),
})

// 当前阅读书籍readingBook持久化
watch(
  () => store.readingBook,
  book => {
    if (chapterSignal.aborted || book.bookUrl !== selectedBookUrl) return
    // 最近阅读
    localStorage.setItem('readingRecent', JSON.stringify(book))
    //保存 sessionStorage
    sessionStorage.setItem('chapterIndex', book.chapterIndex.toString())
    sessionStorage.setItem('chapterPos', book.chapterPos.toString())
  },
  { deep: 1 },
)

// 无限滚动
const infiniteLoading = computed(() => store.config.infiniteLoading)
let scrollObserver: IntersectionObserver | null
const loading = ref()
watchEffect(() => {
  if (!infiniteLoading.value) {
    scrollObserver?.disconnect()
  } else {
    scrollObserver?.observe(loading.value)
  }
})
const loadMore = () => {
  const last = chapterData.value[chapterData.value.length - 1]
  if (!last) return
  const index = last.index
  if (catalog.value.length - 1 > index) {
    getContent(index + 1, false)
    store.saveBookProgress() // 保存的是上一章的进度，不是预载的本章进度
  }
}
// IntersectionObserver回调 底部加载
const onReachBottom = (entries: IntersectionObserverEntry[]) => {
  if (chapterSignal.aborted || isLoading.value) return
  for (const { isIntersecting } of entries) {
    if (!isIntersecting) return
    loadMore()
  }
}

// 自动翻页（滚动模式，行为对齐App端）
const autoPagePaused = ref(false)
let autoPageRaf = 0
let autoPageLastFrame = 0
let autoPageResumeTimer: number | undefined

/**
 * 自动翻页速度（毫秒/页）。防御历史配置或手改 JSON：非法值回落到默认 10 秒/页，
 * 避免 0 造成 `innerHeight / 0` 一次性滚到章末。
 */
const autoPageDurationMs = () => {
  const seconds = Number(store.config.autoPageSpeed)
  return Math.min(120, Math.max(1, Number.isFinite(seconds) ? seconds : 10)) * 1000
}

/**
 * 章末判定。要求内容超过一屏，避免首屏尚未加载时把空页面误判为已到章末。
 */
const atChapterEnd = () =>
  document.documentElement.scrollHeight > window.innerHeight + 1 &&
  window.innerHeight + window.scrollY >= document.documentElement.scrollHeight - 1

const startAutoPage = () => {
  if (autoPageRaf || !store.config.autoPage) return
  // 弹窗打开期间不启动滚动（细节5：目录/设置弹窗打开时暂停）
  if (popCataVisible.value || readSettingsVisible.value) {
    autoPagePaused.value = true
    return
  }
  autoPageLastFrame = 0
  const tick = (now: number) => {
    if (!store.config.autoPage || autoPagePaused.value) {
      autoPageRaf = 0
      return
    }
    if (autoPageLastFrame === 0) autoPageLastFrame = now
    const elapsed = now - autoPageLastFrame
    autoPageLastFrame = now
    // 与App端一致：每帧滚动 视口高度 / (速度秒数 × 1000ms) × 本帧毫秒数
    window.scrollBy(0, (window.innerHeight / autoPageDurationMs()) * elapsed)
    // 未开启无限加载时章末不会再有新内容：停在章末，不继续空转
    if (!infiniteLoading.value && atChapterEnd()) {
      pauseAutoPage(0)
      return
    }
    autoPageRaf = requestAnimationFrame(tick)
  }
  autoPageRaf = requestAnimationFrame(tick)
}
const stopAutoPage = () => {
  if (autoPageRaf) cancelAnimationFrame(autoPageRaf)
  autoPageRaf = 0
}
const resumeAutoPage = () => {
  if (autoPageResumeTimer) {
    window.clearTimeout(autoPageResumeTimer)
    autoPageResumeTimer = undefined
  }
  if (!store.config.autoPage) return
  autoPagePaused.value = false
  startAutoPage()
}
/**
 * 暂停自动翻页
 * @param idleResumeMs 大于0时在用户停止交互一段时间后自动恢复；0表示保持暂停直到手动恢复
 */
const pauseAutoPage = (idleResumeMs = 3000) => {
  if (autoPageResumeTimer) {
    window.clearTimeout(autoPageResumeTimer)
    autoPageResumeTimer = undefined
  }
  if (!store.config.autoPage) return
  autoPagePaused.value = true
  stopAutoPage()
  if (idleResumeMs > 0) {
    autoPageResumeTimer = window.setTimeout(resumeAutoPage, idleResumeMs)
  }
}
// 开关切换
watch(
  () => store.config.autoPage,
  on => (on ? startAutoPage() : stopAutoPage()),
)
// 打开目录/设置弹窗时暂停，关闭后恢复
watch([popCataVisible, readSettingsVisible], ([cata, settings]) => {
  if (cata || settings) {
    pauseAutoPage(0)
  } else {
    resumeAutoPage()
  }
})
// 用户滚轮/触摸交互时暂停，停止操作一段时间后自动恢复（touchmove 保证长按拖动期间持续暂停）
const onUserWheel = () => pauseAutoPage()
const onUserTouch = () => pauseAutoPage()
const onUserTouchMove = () => pauseAutoPage()

// 字体
const fontFamily = computed(() => {
  if (store.config.font >= 0) {
    return settings.fonts[store.config.font]
  }
  return store.config.customFontName
})
const fontSize = computed(() => {
  return store.config.fontSize + 'px'
})

// 主题部分
const bodyColor = computed(() => settings.themes[theme.value].body)
const chapterColor = computed(() => settings.themes[theme.value].content)
const popupColor = computed(() => settings.themes[theme.value].popup)

const readWidth = computed(() => {
  if (!miniInterface.value) {
    return store.config.readWidth - 130 + 'px'
  } else {
    return window.innerWidth + 'px'
  }
})
const popupWidth = computed(() => {
  if (!miniInterface.value) {
    return store.config.readWidth - 33
  } else {
    return window.innerWidth - 33
  }
})
const bodyTheme = computed(() => {
  return {
    background: bodyColor.value,
  }
})
const chapterTheme = computed(() => {
  return {
    background: chapterColor.value,
    width: readWidth.value,
  }
})
const showToolBar = ref(isStandaloneReader)
const toggleToolbar = (event: MouseEvent) => {
  if (isStandaloneReader && (event.target as Element).closest('.tool-bar,.read-bar')) return
  showToolBar.value = !showToolBar.value
}
const leftBarTheme = computed(() => {
  return {
    background: popupColor.value,
    marginLeft: miniInterface.value
      ? 0
      : -(store.config.readWidth / 2 + 68) + 'px',
    display: miniInterface.value && !showToolBar.value ? 'none' : 'block',
  }
})
const rightBarTheme = computed(() => {
  return {
    background: popupColor.value,
    marginRight: miniInterface.value
      ? 0
      : -(store.config.readWidth / 2 + 52) + 'px',
    display: miniInterface.value && !showToolBar.value ? 'none' : 'block',
  }
})

/**
 * pc移动端判断 最大阅读宽度修正
 * 阅读宽度最小为640px 加上工具栏 68px 52px 取较大值 为 776px
 */
const onResize = () => {
  store.setMiniInterface(window.innerWidth < 776)
  const width = store.config.readWidth /**包含padding */
  checkPageWidth(width)
}
/** 判断阅读宽度是否超出页面或者低于默认值640 */
const checkPageWidth = (readWidth: number) => {
  if (store.miniInterface) return
  if (readWidth < 640) store.config.readWidth = 640
  if (readWidth + 2 * 68 > window.innerWidth) store.config.readWidth -= 160
}
watch(
  () => store.config.readWidth,
  width => checkPageWidth(width),
)
// 顶部底部跳转
const top = ref()
const bottom = ref()
const toTop = () => {
  pauseAutoPage()
  jump(top.value)
}
const toBottom = () => {
  pauseAutoPage()
  jump(bottom.value)
}

// 书架路由切换
const route = useRoute()
const router = useRouter()
const toShelf = () => {
  router.push('/')
}
let sessionStartMs = 0
let standaloneOriginalUrl = ''

const flushReadingSession = () => {
  if (!isStandaloneReader || !selectedBookUrl || !sessionStartMs) return
  const now = Date.now()
  const elapsed = now - sessionStartMs
  if (elapsed >= 10_000 && elapsed <= 604_800_000) {
    void standalone.recordWebSession(selectedBookUrl, sessionStartMs, now, chapterIndex.value)
  }
  sessionStartMs = now
}

const addBookmarkHere = async () => {
  if (!isStandaloneReader || !selectedBookUrl) return
  const pos = bookProgress.value
  if (!pos) return
  const prompt = await ElMessageBox.prompt('输入书签备注（可留空）', '添加书签', {
    inputPlaceholder: pos.durChapterTitle,
  }).catch(() => null)
  if (!prompt) return
  try {
    const now = Date.now()
    await standalone.syncMarks([{
      key: `bookmark:${now}`,
      bookId: selectedBookUrl,
      revision: '',
      mark: {
        time: now,
        bookName: pos.name,
        bookAuthor: pos.author,
        bookUrl: standaloneOriginalUrl || selectedBookUrl,
        chapterIndex: pos.durChapterIndex,
        chapterName: pos.durChapterTitle,
        chapterPos: pos.durChapterPos,
        content: prompt.value?.trim() || '',
      },
    }])
    ElMessage.success('已添加书签')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '添加书签失败')
  }
}

const overwriteCloudHere = async () => {
  if (!isStandaloneReader || !selectedBookUrl) return
  try {
    await store.overwriteCloudProgress()
    ElMessage.success('已将当前位置设为云端最新续读点')
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '同步云端进度失败')
  }
}

// 获取章节内容
const chapterData = ref<{ index: number; content: ReaderWebParagraph[]; title: string }[]>(
  [],
)
const noPoint = ref(true)
const getContent = (index: number, reloadChapter = true, chapterPos = 0) => {
  const previousIndex = store.readingBook.chapterIndex
  const chapterChanged = reloadChapter && index !== previousIndex
  const movedBackward = chapterChanged && index < previousIndex
  if (reloadChapter) {
    contentVersion++
    store.readingBook.positionReady = false
    //展示进度条
    store.setShowContent(false)
    // Finish the reset before restoring the saved position after the chapter mounts.
    if (isStandaloneReader) window.scrollTo(0, 0)
    else jump(top.value, { duration: 0 })
    //从目录，按钮切换章节时保存进度 预加载时不保存
    saveReadingBookProgressToBrowser(index, chapterPos)
    chapterData.value = []
  }
  const version = contentVersion
  const bookUrl = store.readingBook.bookUrl
  const { title, index: chapterIndex } = catalog.value[index]

  loadingWrapper(
    API.getBookContent(bookUrl, chapterIndex, chapterSignal).then(
      res => {
        if (chapterSignal.aborted || version !== contentVersion || bookUrl !== store.readingBook.bookUrl) return
        if (res.data.isSuccess) {
          const data = res.data.data
          const content = data.paragraphs.map(paragraph => ({ ...paragraph }))
          for (const paragraph of content) {
            if (/<img\b/.test(paragraph.html) && !/^\s*<img[^>]*src[^>]+>$/.test(paragraph.html)) {
              const document = new DOMParser().parseFromString(paragraph.html, 'text/html')
              for (const image of document.querySelectorAll('img[src]')) {
                image.setAttribute('src', API.getProxyImageUrl(
                  bookUrl, image.getAttribute('src')!, store.config.readWidth,
                ))
              }
              paragraph.html = document.body.innerHTML
            }
          }
          chapterData.value.push({ index, content, title: data.title })
          if (reloadChapter) {
            store.readingBook.positionReady = true
            toChapterPos(chapterPos)
            if (chapterChanged) void store.saveBookProgress(false, movedBackward)
          }
        } else {
          ElMessage({ message: res.data.errorMsg, type: 'error' })
          const content = [{ html: res.data.errorMsg, start: 0, endExclusive: 0 }]
          chapterData.value.push({ index, content, title })
        }
        store.setContentLoading(true)
        noPoint.value = false
        store.setShowContent(true)
        if (!res.data.isSuccess) {
          throw res.data
        }
      },
      err => {
        if (chapterSignal.aborted || version !== contentVersion || bookUrl !== store.readingBook.bookUrl) return
        const content = [{ html: '获取章节内容失败！', start: 0, endExclusive: 0 }]
        chapterData.value.push({ index, content, title })
        store.setShowContent(true)
        throw err
      },
    ),
  )
}

// 章节进度跳转和计算
const chapter = ref()
const chapterRef = ref()
const toChapterPos = (pos: number) => {
  nextTick(() => {
    if (chapterRef.value?.length === 1)
      chapterRef.value[0].scrollToReadedLength(pos)
  })
}

// 60秒保存一次进度（trailing=true 确保滚动停止后也能落盘）
const saveBookProgressThrottle = useThrottleFn(
  () => store.saveBookProgress(),
  60000,
  true,
)

const onReadedLengthChange = (index: number, pos: number) => {
  if (chapterSignal.aborted || !store.readingBook.positionReady ||
    !chapterData.value.some(chapter => chapter.index === index)) return
  saveReadingBookProgressToBrowser(index, pos)
  saveBookProgressThrottle()
}

// 文档标题
watchEffect(() => {
  document.title = catalog.value[chapterIndex.value]?.title || document.title
})

// 阅读记录保存浏览器
const saveReadingBookProgressToBrowser = (index: number, pos: number) => {
  // 保存pinia
  chapterIndex.value = index
  chapterPos.value = pos
  if (isStandaloneReader) {
    sessionStorage.setItem('chapterIndex', String(index))
    sessionStorage.setItem('chapterPos', String(pos))
  }
}

// 进度同步
// 返回导航变化 同步请求会在获取书架前完成

/**
 * VisibilityChange https://developer.mozilla.org/zh-CN/docs/Web/API/Document/visibilitychange_event
 * 监听关闭页面 切换tab 返回桌面 等操作
 * 注意不用监听点击链接导航变化 不对Safari<14.5兼容处理
 **/
let lastExitPosition: typeof bookProgress.value
const saveOnPageHide = () => {
  flushReadingSession()
  const position = bookProgress.value
  if (position && position.url === selectedBookUrl && position !== lastExitPosition) {
    lastExitPosition = position
    void store.saveBookProgress(true).catch(() => { lastExitPosition = undefined })
  }
}
const onVisibilityChange = () => {
  if (document.visibilityState === 'hidden') {
    saveOnPageHide()
    pauseAutoPage(0)
  } else {
    resumeAutoPage()
  }
}
// 定时同步

// 章节切换
const toNextChapter = () => {
  pauseAutoPage()
  store.setContentLoading(true)
  const index = chapterIndex.value + 1
  if (typeof catalog.value[index] !== 'undefined') {
    ElMessage({
      message: '下一章',
      type: 'info',
    })
    getContent(index)
  } else {
    ElMessage({
      message: '本章是最后一章',
      type: 'error',
    })
  }
}
const toPreChapter = () => {
  pauseAutoPage()
  store.setContentLoading(true)
  const index = chapterIndex.value - 1
  if (typeof catalog.value[index] !== 'undefined') {
    ElMessage({
      message: '上一章',
      type: 'info',
    })
    getContent(index)
  } else {
    ElMessage({
      message: '本章是第一章',
      type: 'error',
    })
  }
}

let canJump = true
// 监听方向键
const handleKeyPress = (event: KeyboardEvent) => {
  if (!canJump) return
  if (['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(event.key)) {
    pauseAutoPage()
  }
  switch (event.key) {
    case 'ArrowLeft':
      event.stopPropagation()
      event.preventDefault()
      toPreChapter()
      break
    case 'ArrowRight':
      event.stopPropagation()
      event.preventDefault()
      toNextChapter()
      break
    case 'ArrowUp':
      event.stopPropagation()
      event.preventDefault()
      if (document.documentElement.scrollTop === 0) {
        ElMessage.warning('已到达页面顶部')
      } else {
        canJump = false
        jump(0 - document.documentElement.clientHeight + 100, {
          duration: store.config.jumpDuration,
          callback: () => (canJump = true),
        })
      }
      break
    case 'ArrowDown':
      event.stopPropagation()
      event.preventDefault()
      if (
        document.documentElement.clientHeight +
          document.documentElement.scrollTop ===
        document.documentElement.scrollHeight
      ) {
        ElMessage.warning('已到达页面底部')
      } else {
        canJump = false
        jump(document.documentElement.clientHeight - 100, {
          duration: store.config.jumpDuration,
          callback: () => (canJump = true),
        })
      }
      break
  }
}

// 阻止默认滚动事件
const ignoreKeyPress = (event: KeyboardEvent) => {
  if (event.key === 'ArrowUp' || event.key === 'ArrowDown') {
    event.preventDefault()
    event.stopPropagation()
  }
}

onMounted(async () => {
  await store.loadWebConfig()
  if (chapterSignal.aborted) return
  if (store.config.autoPage) startAutoPage()
  window.addEventListener('wheel', onUserWheel, { passive: true })
  window.addEventListener('touchstart', onUserTouch, { passive: true })
  window.addEventListener('touchmove', onUserTouchMove, { passive: true })
  //获取书籍数据（支持独立版 /#/chapter/:id 书签直达）
  const routeBookId = typeof route.params.id === 'string' && route.params.id ? route.params.id : null
  let bookUrl = routeBookId || sessionStorage.getItem('bookUrl')
  let name = sessionStorage.getItem('bookName')
  let author = sessionStorage.getItem('bookAuthor')
  let chapterIndex = Number(sessionStorage.getItem('chapterIndex') || 0)
  let chapterPos = Number(sessionStorage.getItem('chapterPos') || 0)
  const isSeachBook = sessionStorage.getItem('isSeachBook') === 'true'
  let generation = isStandaloneReader ? sessionStorage.getItem('positionGeneration') || '' : undefined
  if (isStandaloneReader && bookUrl && (sessionStorage.getItem('bookUrl') !== bookUrl || isNullOrBlank(name) || author === null)) {
    try {
      const [details, progress] = await Promise.all([
        standalone.book(bookUrl),
        standalone.progress(bookUrl).catch(() => undefined),
      ])
      if (chapterSignal.aborted) return
      name = details.name
      author = details.author
      standaloneOriginalUrl = details.originalUrl || ''
      chapterIndex = progress?.progress.durChapterIndex || 0
      chapterPos = progress?.progress.durChapterPos || 0
      generation = progress?.generation || ''
      sessionStorage.setItem('bookUrl', bookUrl)
      sessionStorage.setItem('bookName', name)
      sessionStorage.setItem('bookAuthor', author)
      sessionStorage.setItem('chapterIndex', String(chapterIndex))
      sessionStorage.setItem('chapterPos', String(chapterPos))
      sessionStorage.setItem('positionGeneration', generation)
    } catch {
      bookUrl = null
    }
  } else if (isStandaloneReader && bookUrl) {
    void standalone.book(bookUrl).then(details => { standaloneOriginalUrl = details.originalUrl || '' }).catch(() => {})
  }
  if (isNullOrBlank(bookUrl) || isNullOrBlank(name) || author === null) {
    ElMessage.warning('书籍信息为空，即将自动返回书架页面...')
    returnToShelfTimer = window.setTimeout(toShelf, 500)
    return
  }
  const book: typeof store.readingBook = {
    // @ts-expect-error: bookUrl name author is NON_Blank string here
    bookUrl,
    // @ts-expect-error: bookUrl name author is NON_Blank string here
    name,
    author,
    chapterIndex,
    chapterPos,
    isSeachBook,
    generation,
  }
  sessionStartMs = Date.now()
  onResize()
  window.addEventListener('resize', onResize)
  stopGamepad = initXboxGamepad({
    onToggleCatalog: () => {
      popCataVisible.value = !popCataVisible.value
    },
  })
  selectedBookUrl = book.bookUrl
  store.setReadingBook(book)
  loadingWrapper(
    store.loadWebCatalog(book, chapterSignal).then(chapters => {
      if (chapterSignal.aborted || chapters === null) return
      if (!chapters.length) {
        ElMessage.warning('目录为空')
        return
      }
      if (!chapters[book.chapterIndex]) {
        store.readingBook.chapterIndex = 0
        store.readingBook.chapterPos = 0
      }
      getContent(book.chapterIndex, true, book.chapterPos)
      window.addEventListener('keyup', handleKeyPress)
      window.addEventListener('keydown', ignoreKeyPress)
      // 兼容Safari < 14
      document.addEventListener('visibilitychange', onVisibilityChange)
      window.addEventListener('pagehide', saveOnPageHide)
      //监听底部加载
      scrollObserver = new IntersectionObserver(onReachBottom, {
        rootMargin: '-100% 0% 20% 0%',
      })
      if (infiniteLoading.value === true) scrollObserver.observe(loading.value)
      //第二次点击同一本书 页面标题不会变化
      document.title = '...'
      document.title = (name as string) + ' | ' + chapters[book.chapterIndex].title
    }),
  )
})

onBeforeUnmount(() => {
  flushReadingSession()
  chapterRequests.abort()
  stopGamepad?.()
  window.clearTimeout(returnToShelfTimer)
  window.removeEventListener('keyup', handleKeyPress)
  window.removeEventListener('keydown', ignoreKeyPress)
  window.removeEventListener('resize', onResize)
  window.removeEventListener('wheel', onUserWheel)
  window.removeEventListener('touchstart', onUserTouch)
  window.removeEventListener('touchmove', onUserTouchMove)
  // 兼容Safari < 14
  document.removeEventListener('visibilitychange', onVisibilityChange)
  window.removeEventListener('pagehide', saveOnPageHide)
  stopAutoPage()
  if (autoPageResumeTimer) {
    window.clearTimeout(autoPageResumeTimer)
    autoPageResumeTimer = undefined
  }
  readSettingsVisible.value = false
  popCataVisible.value = false
  scrollObserver?.disconnect()
  scrollObserver = null
})

const addToBookShelfConfirm = async () => {
  const book = store.readingBook
  // 阅读的是搜索的书籍 并未在书架
  if (book.isSeachBook === true) {
    await ElMessageBox.confirm(`是否将《${book.name}》放入书架？`, '放入书架', {
      confirmButtonText: '确认',
      cancelButtonText: '否',
      type: 'info',
      /*
        ElMessageBox.confirm默认在触发hashChange事件时自动关闭
        按下物理返回键时触发hashChange事件
        使用router.push("/")则不会触发hashChange事件
        */
      closeOnHashChange: false,
    })
      .then(() => {
        //选择是，无动作
        isSeachBook.value = false
      })
      .catch(async () => {
        //选择否，删除书籍
        await API.deleteBook(book)
      })
      .finally(() => sessionStorage.removeItem('isSeachBook'))
  }
}
onBeforeRouteLeave(async (to, from, next) => {
  console.log('onBeforeRouteLeave')
  // 弹窗时停止响应按键翻页
  window.removeEventListener('keyup', handleKeyPress)
  if (selectedBookUrl && store.readingBook.bookUrl === selectedBookUrl) {
    await store.saveBookProgress()
    await addToBookShelfConfirm()
  }
  next()
})
</script>

<style lang="scss" scoped>
.standalone button.tool-icon {
  box-sizing: content-box;
  background: inherit;
  font: inherit;
}
:deep(.chapter-img) {
  max-width: 100%;
  height: auto;
  display: block;
  margin: 12px auto;
  border-radius: 6px;
}
:deep(.pop-setting) {
  margin-left: 68px;
  top: 0;
}

:deep(.pop-cata) {
  margin-left: 10px;
}

.chapter-wrapper {
  padding: 0 4%;

  overflow-x: hidden;

  :deep(.no-point) {
    pointer-events: none;
  }

  .tool-bar {
    position: fixed;
    top: 0;
    left: 50%;
    z-index: 100;

    .tools {
      display: flex;
      flex-direction: column;

      .tool-icon {
        font-size: 18px;
        width: 58px;
        height: 48px;
        text-align: center;
        padding-top: 12px;
        cursor: pointer;
        outline: none;

        .iconfont {
          font-family: iconfont;
          width: 16px;
          height: 16px;
          font-size: 16px;
          margin: 0 auto 6px;
        }

        .icon-text {
          font-size: 12px;
        }
      }
    }
  }

  .read-bar {
    position: fixed;
    bottom: 0;
    right: 50%;
    z-index: 100;

    .tools {
      display: flex;
      flex-direction: column;

      .tool-icon {
        font-size: 18px;
        width: 42px;
        height: 31px;
        padding-top: 12px;
        text-align: center;
        align-items: center;
        cursor: pointer;
        outline: none;
        margin-top: -1px;

        .iconfont {
          font-family: iconfont;
          width: 16px;
          height: 16px;
          font-size: 16px;
          margin: 0 auto 6px;
        }
      }
    }
  }

  .chapter {
    font-family: 'Microsoft YaHei', PingFangSC-Regular, HelveticaNeue-Light,
      'Helvetica Neue Light', sans-serif;
    text-align: left;
    padding: 0 65px;
    min-height: 100vh;
    width: 670px;
    margin: 0 auto;

    .content {
      font-size: 18px;
      line-height: 1.8;
      font-family: 'Microsoft YaHei', PingFangSC-Regular, HelveticaNeue-Light,
        'Helvetica Neue Light', sans-serif;

      .bottom-bar,
      .top-bar {
        height: 64px;
      }
    }
  }
}

.day {
  :deep(.popup) {
    box-shadow:
      0 2px 4px rgba(0, 0, 0, 0.12),
      0 0 6px rgba(0, 0, 0, 0.04);
  }

  :deep(.tool-icon) {
    border: 1px solid rgba(0, 0, 0, 0.1);
    margin-top: -1px;
    color: #000;

    .icon-text {
      color: rgba(0, 0, 0, 0.4);
    }
  }

  :deep(.chapter) {
    border: 1px solid #d8d8d8;
    color: #262626;
  }
}

.night {
  :deep(.popup) {
    box-shadow:
      0 2px 4px rgba(0, 0, 0, 0.48),
      0 0 6px rgba(0, 0, 0, 0.16);
  }

  :deep(.tool-icon) {
    border: 1px solid #444;
    margin-top: -1px;
    color: #666;

    .icon-text {
      color: #666;
    }
  }

  :deep(.chapter) {
    border: 1px solid #444;
    color: #666;
  }

  :deep(.popper__arrow) {
    background: #666;
  }
}

@media screen and (max-width: 776px) {
  .chapter-wrapper {
    padding: 0;

    .tool-bar {
      left: 0;
      width: 100vw;
      margin-left: 0 !important;

      .tools {
        flex-direction: row;
        justify-content: space-between;

        .tool-icon {
          border: none;
        }
      }
    }

    .read-bar {
      right: 0;
      width: 100vw;
      margin-right: 0 !important;

      .tools {
        flex-direction: row;
        justify-content: space-between;
        padding: 0 15px;

        .tool-icon {
          border: none;
          width: auto;

          .iconfont {
            display: inline-block;
          }
        }
      }
    }

    .chapter {
      width: 100vw !important;
      padding: 0 20px;
      box-sizing: border-box;
    }
  }
}
</style>
