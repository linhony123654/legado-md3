import type { Book, BookProgress, SeachBook } from '@/book'

export const isStandaloneReader = import.meta.env.MODE === 'standalone'

export type StandaloneBook = Book & {
  originalUrl: string
  groups?: string[]
  revision: number
  shelved: boolean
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

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await fetch('/api/v1/' + path, init)
  if (response.status === 401) location.reload()
  if (!response.ok) {
    throw new Error(response.status === 409 ? '书架已在另一设备修改，请刷新后重试' : '连接阅读服务失败')
  }
  return response.json() as Promise<T>
}

async function envelope<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await request<Envelope<T>>(path, init)
  if (!response.isSuccess) throw new Error(response.errorMsg || '无法读取数据')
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
  refresh: (id: string) => envelope<unknown[]>('refreshToc?' + query('url', id)),
  shelf: () => request<ShelfSnapshot>('shelf'),
  changeShelf,
  importSources: (sources: unknown) => envelope<number>('saveBookSources', jsonRequest(sources)),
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
  } catch {
    // The queued changes survive a disconnected browser and retry on reconnect.
  }
}

const pendingPrefix = 'legado.go.position.'
type PendingPosition = BookProgress & { url: string; generation: string }
const sending = new Set<string>()

export function queuePosition(position: PendingPosition) {
  const key = pendingPrefix + position.url
  try {
    const current = localStorage.getItem(key)
    const previous: PendingPosition | null = current ? JSON.parse(current) : null
    if (!previous || previous.generation !== position.generation ||
      previous.durChapterIndex < position.durChapterIndex ||
      previous.durChapterIndex === position.durChapterIndex && previous.durChapterPos <= position.durChapterPos) {
      localStorage.setItem(key, JSON.stringify(position))
    }
    void sendPosition(key)
  } catch {
    void envelope('saveBookProgress', jsonRequest(position)).catch(() => {})
  }
}

async function sendPosition(key: string) {
  if (sending.has(key)) return
  const payload = localStorage.getItem(key)
  if (!payload) return
  sending.add(key)
  let success = false
  try {
    await envelope('saveBookProgress', {
      method: 'POST',
      body: payload,
      keepalive: true,
      headers: { 'Content-Type': 'application/json' },
    })
    success = true
    if (localStorage.getItem(key) === payload) localStorage.removeItem(key)
  } catch {
    // Keep the entry until a later connection can deliver it to the server.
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
