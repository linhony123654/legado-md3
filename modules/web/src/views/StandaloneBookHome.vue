<template>
  <main class="book-home" :class="{ dark: store.isNight }"
    @touchstart.passive="rememberTouch" @touchend.passive="releaseTouch">
    <header>
      <router-link to="/" class="back" aria-label="返回书架"><span aria-hidden="true">‹</span> 书架</router-link>
      <h1>书籍首页</h1>
    </header>
    <p v-if="loading" class="status" role="status">正在读取书籍</p>
    <p v-else-if="!book" class="status" role="alert">{{ error }}</p>
    <template v-else>
      <section class="hero">
        <div class="cover">
          <img v-if="book.coverUrl && !coverFailed" :src="API.getProxyCoverUrl(book.coverUrl)"
            alt="" @error="coverFailed = true">
          <span v-else aria-hidden="true">{{ book.name.slice(0, 1) }}</span>
        </div>
        <h2>{{ book.name }}</h2>
        <p v-if="book.author || book.originName">{{ [book.author, book.originName].filter(Boolean).join(' · ') }}</p>
        <ul v-if="tags.length" class="tags" aria-label="标签">
          <li v-for="tag in tags" :key="tag">{{ tag }}</li>
        </ul>
      </section>

      <section v-if="book.intro" class="info">
        <h2>简介</h2>
        <p :class="{ collapsed: !expanded }">{{ book.intro }}</p>
        <button v-if="book.intro.length > 100" type="button" class="quiet"
          :aria-expanded="expanded" @click="expanded = !expanded">
          {{ expanded ? '收起简介' : '展开简介' }}
        </button>
      </section>

      <section class="actions" aria-label="书籍操作">
        <button type="button" :disabled="busy" @click="toggleShelf">
          {{ book.shelved ? '移出书架' : '加入书架' }}
        </button>
        <button type="button" :disabled="busy" @click="refreshChapters">更新目录</button>
        <details v-if="book.shelved && groups.length">
          <summary>书架分组</summary>
          <label v-for="group in groups" :key="group.id">
            <input type="checkbox" :checked="book.groups?.includes(group.id)" :disabled="busy"
              @change="changeGroup(group.id, ($event.target as HTMLInputElement).checked)">
            {{ group.group?.name }}
          </label>
        </details>
      </section>

      <section v-if="position?.history?.length" class="history">
        <details>
          <summary>云端进度</summary>
          <ul>
            <li v-for="(record, index) in position.history" :key="index">
              <button type="button" class="quiet" @click="startReading(record.progress)">
                {{ record.progress.durChapterTitle }} <small>{{ record.deviceName }}</small>
              </button>
            </li>
          </ul>
        </details>
      </section>

      <p v-if="error" class="status" role="status">{{ error }}</p>
      <p v-else-if="position?.catalogueConflict" class="status" role="status">
        目录不一致，已保留本机阅读进度。目录匹配后会自动同步。
      </p>
      <p v-else-if="position?.mismatch" class="status" role="status">
        云端记录在「{{ position.mismatch.progress.durChapterTitle }}」，当前目录不同。可以打开正文后手动选择章节。
      </p>
      <p v-else-if="position?.offline || position?.pending" class="status" role="status">
        云端进度暂未同步，恢复连接后会继续尝试。
      </p>

      <footer>
        <button type="button" class="read" @click="startReading()">
          {{ hasProgress ? '继续阅读' : '开始阅读' }}
        </button>
      </footer>
    </template>
  </main>
</template>

<script setup lang="ts">
import API from '@api'
import { flushWebShelf, standalone, type Position, type ShelfRecord, type StandaloneBook } from '@/api/standalone'
import type { BookProgress } from '@/book'
import { useBookStore } from '@/store'

const route = useRoute()
const router = useRouter()
const store = useBookStore()
const book = ref<StandaloneBook>()
const position = ref<Position>()
const groups = ref<ShelfRecord[]>([])
const shelfRecord = ref<ShelfRecord>()
const loading = ref(true)
const busy = ref(false)
const expanded = ref(false)
const coverFailed = ref(false)
const error = ref('')
const tags = computed(() => [...new Set(book.value?.kind?.split(/[,，、]/).map(tag => tag.trim()).filter(Boolean) || [])].slice(0, 6))
const hasProgress = computed(() => !!(position.value?.progress.durChapterIndex || position.value?.progress.durChapterPos))
let touch: { x: number; y: number } | undefined

function rememberTouch(event: TouchEvent) {
  if (event.touches.length !== 1 || (event.target as Element).closest('a,button,input,summary')) return
  const finger = event.touches[0]
  touch = { x: finger.clientX, y: finger.clientY }
}

function releaseTouch(event: TouchEvent) {
  const finger = event.changedTouches[0]
  if (touch && finger && touch.x - finger.clientX > 75 && Math.abs(touch.y - finger.clientY) < 55) startReading()
  touch = undefined
}

async function loadBook(id: string) {
  book.value = undefined
  position.value = undefined
  shelfRecord.value = undefined
  coverFailed.value = false
  expanded.value = false
  loading.value = true
  error.value = ''
  const [details, progress, shelf] = await Promise.allSettled([
    standalone.book(id), standalone.progress(id), standalone.shelf(),
  ])
  if (route.params.id !== id) return
  loading.value = false
  if (details.status === 'rejected') {
    error.value = details.reason instanceof Error ? details.reason.message : '无法读取书籍'
    return
  }
  book.value = details.value
  document.title = book.value.name + ' · 书籍首页'
  if (progress.status === 'fulfilled') position.value = progress.value
  if (progress.status === 'rejected') error.value = progress.reason.message
  if (shelf.status === 'fulfilled') {
    groups.value = shelf.value.records.filter(record => record.group && !record.deleted)
    shelfRecord.value = shelf.value.records.find(record => record.id === id)
  }
}

watch(() => route.params.id, id => { if (typeof id === 'string') void loadBook(id) }, { immediate: true })

async function reconnectShelf() {
  const changed = await flushWebShelf()
  if (!changed || typeof route.params.id !== 'string') return
  await loadBook(route.params.id)
}
onMounted(() => window.addEventListener('online', reconnectShelf))
onBeforeUnmount(() => window.removeEventListener('online', reconnectShelf))

async function toggleShelf() {
  const current = book.value
  if (!current) return
  if (current.shelved && !await ElMessageBox.confirm('移出书架的改动会同步到安卓。', '移出书架').catch(() => false)) return
  busy.value = true
  try {
    const change: ShelfRecord = { id: current.bookUrl, revision: current.revision }
    if (current.shelved) change.deleted = true
    else change.book = {
      bookUrl: current.originalUrl, origin: current.origin, name: current.name, author: current.author,
      tocUrl: current.tocUrl, coverUrl: current.coverUrl, intro: current.intro, kind: current.kind,
      originName: current.originName,
    }
    await writeBookChange(change)
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '书架同步失败'
  } finally {
    busy.value = false
  }
}

async function changeGroup(group: string, selected: boolean) {
  const current = book.value
  if (!current) return
  const membership = new Set(current.groups || [])
  if (selected) membership.add(group)
  else membership.delete(group)
  busy.value = true
  try {
    const record = shelfRecord.value
    if (!record?.book || record.id !== current.bookUrl || record.revision !== current.revision) {
      await loadBook(current.bookUrl)
      error.value = '书籍分组已在另一设备修改，请重试'
      return
    }
    await writeBookChange({
      id: current.bookUrl,
      revision: current.revision,
      book: { ...record.book, groups: [...membership] },
    })
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '分组同步失败'
  } finally {
    busy.value = false
  }
}

async function writeBookChange(change: ShelfRecord) {
  const result = await standalone.changeShelf([change])
  const updated = result.queued ? change : result.records.find(record => record.id === change.id)
  if (book.value?.bookUrl !== change.id || !updated) return
  shelfRecord.value = updated
  book.value = { ...book.value, shelved: !!updated.book && !updated.deleted, groups: updated.book?.groups,
    revision: updated.revision }
  error.value = result.queued ? '书架改动将在联网后同步' :
    result.conflicts.length ? '书架已在另一设备修改，请重试' : ''
}

async function refreshChapters() {
  if (!book.value) return
  busy.value = true
  try {
    const chapters = await standalone.refresh(book.value.bookUrl)
    position.value = await standalone.progress(book.value.bookUrl)
    error.value = '目录已更新，共 ' + chapters.length + ' 条'
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '目录更新失败'
  } finally {
    busy.value = false
  }
}

function startReading(override?: BookProgress) {
  if (!book.value || loading.value) return
  const progress = override || position.value?.progress
  const index = progress?.durChapterIndex || 0
  const offset = progress?.durChapterPos || 0
  const { bookUrl, name, author } = book.value
  sessionStorage.setItem('bookUrl', bookUrl)
  sessionStorage.setItem('bookName', name)
  sessionStorage.setItem('bookAuthor', author)
  sessionStorage.setItem('chapterIndex', String(index))
  sessionStorage.setItem('chapterPos', String(offset))
  sessionStorage.setItem('positionGeneration', position.value?.generation || '')
  sessionStorage.setItem('isSeachBook', 'false')
  void router.push({ name: 'chapter' })
}
</script>

<style scoped>
.book-home {
  --surface: #f5f8f6;
  --ink: #203934;
  --muted: #546a62;
  --accent: #215c54;
  --border: #ccdcd4;
  min-height: 100%;
  box-sizing: border-box;
  background: var(--surface);
  color: var(--ink);
  padding: 16px max(16px, calc((100% - 660px) / 2)) 24px;
  font: 16px/1.6 system-ui, sans-serif;
}
.book-home.dark {
  --surface: #162321;
  --ink: #dbece4;
  --muted: #9ebbb0;
  --accent: #3f7d70;
  --border: #38534a;
}
header { min-height: 46px; display: flex; align-items: center; gap: 18px; margin-bottom: 20px; }
header h1 { font-size: 17px; font-weight: 650; margin: 0; }
.back { color: var(--ink); text-decoration: none; padding: 7px 12px; border: 1px solid var(--border); border-radius: 12px; }
.back span { font-size: 22px; vertical-align: -1px; line-height: 0.8; }
.hero { text-align: center; padding: 28px 18px 23px; border-radius: 26px; background: linear-gradient(155deg, #43827326, #43827306); }
.cover { width: 118px; aspect-ratio: 5/7; display: grid; place-items: center; margin: 0 auto; border-radius: 12px; overflow: hidden; background: #26574d; color: #e9f4e9; box-shadow: 0 9px 24px #172a2630; font: 42px Georgia, serif; }
.cover img { width: 100%; height: 100%; object-fit: cover; }
.hero h2 { font-size: clamp(22px, 6vw, 28px); margin: 16px 0 3px; overflow-wrap: anywhere; }
.hero p { color: var(--muted); margin: 0; }
.tags { list-style: none; padding: 0; margin: 15px 0 0; display: flex; flex-wrap: wrap; justify-content: center; gap: 8px; }
.tags li { font-size: 13px; padding: 3px 10px; border-radius: 100px; background: #4c837a20; }
.info { padding: 4px 3px; margin-top: 16px; }
.info h2 { font-size: 17px; margin: 2px 0 6px; }
.info p { margin: 0; white-space: pre-line; overflow-wrap: anywhere; }
.collapsed { display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 5; overflow: hidden; }
button, summary { font: inherit; color: inherit; cursor: pointer; }
.actions { display: flex; align-items: flex-start; flex-wrap: wrap; gap: 8px; margin: 18px 0; }
.actions > button, .actions details { background: transparent; border: 1px solid var(--border); border-radius: 10px; padding: 7px 12px; }
label { display: block; padding: 3px; }
.quiet { border: 0; color: var(--ink); background: transparent; text-decoration: underline; padding: 6px 4px; text-underline-offset: 4px; }
.history { border-top: 1px solid var(--border); padding: 10px 0; }
.history ul { padding-left: 24px; }
.history small { color: var(--muted); }
.status { color: var(--muted); }
footer { position: sticky; bottom: 0; padding: 10px 0 max(10px, env(safe-area-inset-bottom)); background: var(--surface); }
.read { border: 0; color: white; background: var(--accent); width: 100%; border-radius: 100px; min-height: 48px; font-weight: 650; }
</style>
