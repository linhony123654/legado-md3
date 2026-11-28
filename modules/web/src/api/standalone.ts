import type { Book, BookProgress, SeachBook } from '@/book'
import type { webReadConfig } from '@/web'

export const isStandaloneReader = import.meta.env.MODE === 'standalone'

export type StandaloneBook = Book & {
  originalUrl: string
  groups?: string[]
  revision: number
  shelved: boolean
}

export type StandaloneSource = {
  id: string
  name: string
  enabled: boolean
  hasExplore?: boolean
}

export type SourceImportReport = {
  imported: number
  skipped: number
  errors?: string[]
}

export type ReadingMark = {
  id?: string
  time?: number
  bookName?: string
  bookAuthor?: string
  bookUrl?: string
  chapterIndex?: number
  chapterName?: string
  chapterPos?: number
  bookText?: string
  content?: string
  anchorJson?: string
  styleJson?: string
  note?: string
  enabled?: boolean
  createdAt?: number
  updatedAt?: number
}

export type ReadingMarkChange = {
  key: string
  bookId: string
  revision: string
  mark?: ReadingMark | null
}

export type ReadingMarkRecord = {
  key: string
  bookId: string
  revision: string
  version: number
  mark?: ReadingMark | null
}

export type ReadingMarksReply = {
  records: ReadingMarkRecord[]
  conflicts: string[]
  next?: string | null
}

type SharedBook = Pick<StandaloneBook, 'bookUrl' | 'origin' | 'tocUrl' | 'name' | 'author' | 'coverUrl' | 'intro' | 'kind' | 'originName' | 'groups'>
export type ShelfRecord = {
  id: string
  revision: number
  deleted?: boolean
  group?: { name: string; order: number }
  book?: SharedBook
}

export type ShelfSnapshot = { revision: number; records: ShelfRecord[]; conflicts: string[] }
type ShelfChangeResult = ShelfSnapshot & { queued?: boolean }
export type Checkpoint = { progress: BookProgress; syncedAt?: number; deviceName?: string; generation?: string }
export type Position = Checkpoint & {
  offline?: boolean
  pending?: boolean
  catalogueConflict?: boolean
  mismatch?: Checkpoint
  history?: Checkpoint[]
}

type Envelope<T> = { isSuccess: boolean; errorMsg?: string; data: T }

class StandaloneHttpError extends Error {
  constructor(message: string, readonly status: number) {
    super(message)
  }
}

class StandaloneLogicalError extends Error {
  constructor(message: string) {
    super(message)
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch('/api/v1/' + path, init)
  if (response.status === 401) location.reload()
  if (!response.ok) {
    throw new StandaloneHttpError(
      response.status === 409 ? '书架已在另一设备修改，请刷新后重试' : '连接阅读服务失败',
      response.status,
    )
  }
  return response.json() as Promise<T>
}

async function envelope<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await request<Envelope<T>>(path, init)
  if (!response.isSuccess) throw new StandaloneLogicalError(response.errorMsg || '无法读取数据')
  return response.data
}

const jsonRequest = (data: unknown): RequestInit => ({
  method: 'POST',
  headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify(data),
})
const query = (key: string, value: string) => new URLSearchParams({ [key]: value }).toString()

export const standalone = {
  search: (key: string) => envelope<SeachBook[]>('searchBook?' + query('key', key)),
  book: (id: string) => envelope<StandaloneBook>('book?' + query('url', id)),
  progress: (id: string) => envelope<Position>('progress?' + query('url', id)),
  overwriteProgress: (position: BookProgress & { url: string }) =>
    envelope<Position>('progress/overwrite', jsonRequest(position)),
  clearHistory: (id: string) => envelope<boolean>('progress/clearHistory', jsonRequest({ url: id })),
  refresh: (id: string) => envelope<unknown[]>('refreshToc?' + query('url', id)),
  shelf: () => request<ShelfSnapshot>('shelf'),
  changeShelf,
  importSources: (sources: unknown) => envelope<SourceImportReport | number>('saveBookSources', jsonRequest(sources)),
  sources: () => envelope<StandaloneSource[]>('getBookSources'),
  toggleSource: (id: string, enabled: boolean) => envelope<boolean>('bookSource/toggle', jsonRequest({ id, enabled })),
  deleteSource: (id: string) => envelope<boolean>('bookSource?' + query('id', id), { method: 'DELETE' }),
  exportSourcesUrl: () => '/api/v1/exportBookSources',
  changeSourceSearch: (id: string) => envelope<StandaloneBook[]>('changeSource?' + query('url', id)),
  changeSourceApply: (oldId: string, newId: string) =>
    envelope<StandaloneBook>('changeSource', jsonRequest({ oldId, newId })),
  getReadConfig: () => envelope<webReadConfig | null>('readConfig'),
  saveReadConfig: (config: webReadConfig) => envelope<boolean>('readConfig', jsonRequest(config)),
  listMarks: (bookId: string) => request<ReadingMarksReply>('reading-marks/android/sync?' + query('bookId', bookId)),
  syncMarks: (changes: ReadingMarkChange[]) =>
    request<ReadingMarksReply>('reading-marks/android/sync', jsonRequest({ changes })),
  recordWebSession: (bookId: string, startMs: number, endMs: number, chapter: number) =>
    fetch('/api/v1/reading-stats/web/session', {
      method: 'POST',
      keepalive: true,
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ bookId, startMs, endMs, chapter }),
    }).catch(() => {}),
  logout: () => fetch('/logout', { method: 'POST' }).finally(() => location.reload()),
}

const shelfQueue = 'legado.go.shelf.'
let shelfFlush: Promise<ShelfSnapshot | undefined> | undefined

async function changeShelf(changes: ShelfRecord[]): Promise<ShelfChangeResult> {
  try {
    return await request<ShelfSnapshot>('shelf/sync', jsonRequest({ changes }))
  } catch (error) {
    if (!(error instanceof TypeError)) throw error
    for (const change of changes) {
      localStorage.setItem(shelfQueue + change.id, JSON.stringify(change))
    }
    return { records: [], conflicts: [], revision: 0, queued: true }
  }
}

export function flushWebShelf(): Promise<ShelfSnapshot | undefined> {
  shelfFlush ??= deliverShelfChanges().finally(() => { shelfFlush = undefined })
  return shelfFlush
}

async function deliverShelfChanges(): Promise<ShelfSnapshot | undefined> {
  const queued = Object.keys(localStorage).filter(key => key.startsWith(shelfQueue)).slice(0, 150)
    .flatMap(key => { const body = localStorage.getItem(key); return body ? [{ key, body }] : [] })
  if (!queued.length) return
  try {
    const result = await request<ShelfSnapshot>('shelf/sync', jsonRequest({ changes: queued.map(row => JSON.parse(row.body)) }))
    for (const { key, body } of queued) {
      if (localStorage.getItem(key) === body) localStorage.removeItem(key)
    }
    if (result.conflicts.length) ElMessage.warning('待同步的书架改动有冲突，请检查后重试')
    return result
  } catch (error) {
    if (error instanceof StandaloneHttpError && error.status === 400) {
      for (const { key, body } of queued) {
        if (localStorage.getItem(key) === body) localStorage.removeItem(key)
      }
      ElMessage.warning('部分离线书架改动格式无效，已自动清理')
    }
    // Network/transient failures survive a disconnected browser and retry on reconnect.
  }
}

const pendingPrefix = 'legado.go.position.'
type PendingPosition = BookProgress & { url: string; generation: string; force?: boolean }
const sending = new Set<string>()
const positionListeners = new Set<(url: string, saved: Position) => void>()

export function onStandalonePositionSaved(listener: (url: string, saved: Position) => void): () => void {
  positionListeners.add(listener)
  return () => positionListeners.delete(listener)
}

export function queuePosition(position: PendingPosition) {
  const key = pendingPrefix + position.url
  try {
    const current = localStorage.getItem(key)
    const previous: PendingPosition | null = current ? JSON.parse(current) : null
    if (position.force || !previous || previous.generation !== position.generation ||
      previous.durChapterIndex < position.durChapterIndex ||
      previous.durChapterIndex === position.durChapterIndex && previous.durChapterPos <= position.durChapterPos) {
      localStorage.setItem(key, JSON.stringify(position))
    }
    void sendPosition(key)
  } catch {
    void envelope<Position>('saveBookProgress', jsonRequest(position)).catch(() => {})
  }
}

async function sendPosition(key: string) {
  if (sending.has(key)) return
  const payload = localStorage.getItem(key)
  if (!payload) return
  sending.add(key)
  let success = false
  try {
    const saved = await envelope<Position>('saveBookProgress', {
      method: 'POST',
      body: payload,
      keepalive: true,
      headers: { 'Content-Type': 'application/json' },
    })
    success = true
    if (localStorage.getItem(key) === payload) localStorage.removeItem(key)
    if (saved) {
      const bookUrl = key.slice(pendingPrefix.length)
      positionListeners.forEach(fn => fn(bookUrl, saved))
      if (saved.catalogueConflict) {
        ElMessage.warning('云端目录与当前书源不一致，进度暂保存在本机')
      }
    }
  } catch (error) {
    if (error instanceof StandaloneLogicalError || (error instanceof StandaloneHttpError && error.status >= 400 && error.status < 500 && error.status !== 408 && error.status !== 429)) {
      if (localStorage.getItem(key) === payload) localStorage.removeItem(key)
      ElMessage.warning(error.message || '阅读进度保存被服务端拒绝')
    }
    // Network/transient errors keep the entry until a later connection can deliver it.
  } finally {
    sending.delete(key)
  }
  if (success && localStorage.getItem(key)) void sendPosition(key)
}

export function flushWebProgress() {
  for (const key of Object.keys(localStorage)) {
    if (key.startsWith(pendingPrefix)) void sendPosition(key)
  }
}

if (isStandaloneReader) {
  window.addEventListener('online', () => {
    flushWebProgress()
    void flushWebShelf()
  })
}
