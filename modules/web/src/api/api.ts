/** https://github.com/gedoor/legado/tree/master/app/src/main/java/io/legado/app/api */
/** https://github.com/gedoor/legado/tree/master/app/src/main/java/io/legado/app/web */

import type { webReadConfig } from '@/web'
import ajax from './axios'
import { createProgressWriter } from '@/utils/chapterProgress'
import type {
  BaseBook,
  Book,
  BookChapter,
  OrderedWebProgress,
  SeachBook,
} from '@/book'
import type { Source } from '@/source'
import { isStandaloneReader, standalone } from './standalone'

export type LeagdoApiResponse<T> = {
  isSuccess: boolean
  errorMsg: string
  data: T
}

export let legado_http_entry_point = ''
export let legado_webSocket_entry_point = ''

let wsOnError: typeof WebSocket.prototype.onerror = () => {}
let wsOnMessage: typeof WebSocket.prototype.onmessage = () => {}
export const setWebsocketOnMessage = (callback: typeof wsOnMessage) =>
  (wsOnMessage = callback)
export const setWebsocketOnError = (callback: typeof wsOnError) => {
  //WebSocket.prototype.onerror = callback
  wsOnError = callback
}

export const setApiEntryPoint = (
  http_entry_point: string,
  webSocket_entry_point: string,
) => {
  legado_http_entry_point = new URL(http_entry_point).toString()
  legado_webSocket_entry_point = new URL(webSocket_entry_point).toString()
  ajax.defaults.baseURL = legado_http_entry_point
}

// 书架API
// Http
const getReadConfig = async (http_url = legado_http_entry_point) => {
  if (isStandaloneReader) {
    let local: webReadConfig | undefined
    try { local = JSON.parse(localStorage.getItem('legado.go.readConfig') || 'null') || undefined }
    catch { local = undefined }
    try {
      const remote = await standalone.getReadConfig()
      if (remote && Object.keys(remote).length > 0) {
        localStorage.setItem('legado.go.readConfig', JSON.stringify(remote))
        return remote
      }
    } catch { /* fall back to local cache */ }
    return local
  }
  const { data } = await ajax.get<LeagdoApiResponse<string>>('getReadConfig', {
    baseURL: http_url.toString(),
    timeout: 3000,
  })
  if (data.isSuccess) {
    try {
      return JSON.parse(data.data) as webReadConfig
    } catch {}
  }
}
const saveReadConfig = (config: webReadConfig) => {
  if (isStandaloneReader) {
    localStorage.setItem('legado.go.readConfig', JSON.stringify(config))
    return standalone.saveReadConfig(config).catch(() => {})
  }
  return ajax.post<LeagdoApiResponse<string>>('saveReadConfig', config)
}

function openProgressWriter() {
  const navigation = performance.getEntriesByType('navigation')[0] as PerformanceNavigationTiming | undefined
  let storage: Storage | undefined
  try { storage = sessionStorage } catch { /* Continue in memory. */ }
  return createProgressWriter(storage, navigation?.type === 'reload' || navigation?.type === 'back_forward')
}

export const progressWriter = isStandaloneReader ? undefined : openProgressWriter()

const saveBookProgress = (position: OrderedWebProgress) =>
  ajax.post<LeagdoApiResponse<string>>('saveBookProgress', position, { timeout: 3000 })

const saveBookProgressWithBeacon = async (position: OrderedWebProgress) => {
  const endpoint = new URL('saveBookProgress', legado_http_entry_point)
  const body = JSON.stringify(position)
  if (navigator.sendBeacon?.(endpoint, body)) return
  await fetch(endpoint, { method: 'POST', body, keepalive: true, credentials: 'same-origin' })
}

const getBookShelf = () => ajax.get<LeagdoApiResponse<Book[]>>('getBookshelf')

const getChapterList = (bookUrl: string, signal: AbortSignal) =>
  ajax.get<LeagdoApiResponse<BookChapter[]>>(
    'getChapterList',
    { signal, params: { url: bookUrl, progressClient: progressWriter?.client } },
  )

export type ReaderWebParagraph = { html: string; start: number; endExclusive: number }
export type ReaderWebChapter = { title: string; characterCount: number; paragraphs: ReaderWebParagraph[] }

const getBookContent = (
  /** @type {string} */ bookUrl: string,
  /** @type {number} */ chapterIndex: number,
  signal: AbortSignal,
) =>
  ajax.get<LeagdoApiResponse<ReaderWebChapter>>(
    'getBookContent?format=semantic&url=' +
      encodeURIComponent(bookUrl) +
      '&index=' +
      chapterIndex,
    { signal },
  )

// The browser cannot set Authorization on the secondary WebSocket port.
const openSocket = async (path: string, onFinish: () => void) => {
  try {
    const { data } = await ajax.get<LeagdoApiResponse<string>>('webSocketTicket')
    const url = new URL(path, legado_webSocket_entry_point)
    return new WebSocket(url, ['legado', data.data])
  } catch {
    onFinish()
  }
}

// webSocket
const search = async (
  searchKey: string,
  onReceive: (data: SeachBook[]) => void,
  onFinish: () => void,
) => {
  if (isStandaloneReader) {
    void standalone.search(searchKey).then(onReceive).catch(error => ElMessage.error(error.message)).finally(onFinish)
    return
  }
  const socket = await openSocket('searchBook', onFinish)
  if (!socket) return
  socket.onerror = wsOnError

  socket.onopen = () => {
    socket.send(`{"key":"${searchKey}"}`)
  }
  socket.onmessage = event => {
    try {
      onReceive(JSON.parse(event.data))
      wsOnMessage?.call(socket, event)
    } catch {
      onFinish()
    }
  }

  socket.onclose = () => {
    onFinish()
  }
}

const saveBook = (book: BaseBook) =>
  ajax.post<LeagdoApiResponse<string>>('saveBook', book)
const deleteBook = (book: BaseBook) =>
  ajax.post<LeagdoApiResponse<string>>('deleteBook', book)

const isBookSource = /bookSource/i.test(location.href)

// 源编辑API
// Http
const getSources = () =>
  isBookSource ? ajax.get('getBookSources') : ajax.get('getRssSources')

const saveSource = (data: Source) =>
  isBookSource
    ? ajax.post<LeagdoApiResponse<string>>('saveBookSource', data)
    : ajax.post<LeagdoApiResponse<string>>('saveRssSource', data)

const saveSources = (data: Source[]) =>
  isBookSource
    ? ajax.post<LeagdoApiResponse<Source[]>>('saveBookSources', data)
    : ajax.post<LeagdoApiResponse<Source[]>>('saveRssSources', data)

const deleteSource = (data: Source[]) =>
  isBookSource
    ? ajax.post<LeagdoApiResponse<string>>('deleteBookSources', data)
    : ajax.post<LeagdoApiResponse<string>>('deleteRssSources', data)

// webSocket
const debug = async (
  /** @type {string} */ sourceUrl: string,
  /** @type {string} */ searchKey: string,
  /** @type {(data: string) => void} */ onReceive: (data: string) => void,
  /** @type {() => void} */ onFinish: () => void,
) => {
  const socket = await openSocket(isBookSource ? 'bookSourceDebug' : 'rssSourceDebug', onFinish)
  if (!socket) return
  socket.onerror = wsOnError
  socket.onopen = () => {
    socket.send(JSON.stringify({ tag: sourceUrl, key: searchKey }))
  }
  socket.onmessage = event => {
    onReceive(event.data)
    wsOnMessage?.call(socket, event)
  }

  socket.onclose = () => {
    onFinish()
  }
}

/**
 * 从阅读获取需要特定处理的书籍封面
 * @param {string} coverUrl
 */
const getProxyCoverUrl = (coverUrl: string) => {
  if (coverUrl.startsWith(legado_http_entry_point)) return coverUrl
  return new URL(
    'cover?path=' + encodeURIComponent(coverUrl),
    legado_http_entry_point,
  ).toString()
}
/**
 * 从阅读获取需要特定处理的图片
 * @param {string} bookUrl
 * @param {string} src
 * @param {number|`${number}`} width
 */
const getProxyImageUrl = (
  bookUrl: string,
  src: string,
  width: number | `${number}`,
) => {
  if (src.startsWith(legado_http_entry_point) || src.startsWith('/api/v1/image')) return src
  return new URL(
    'image?path=' +
      encodeURIComponent(src) +
      '&url=' +
      encodeURIComponent(bookUrl) +
      '&width=' +
      width,
    legado_http_entry_point,
  ).toString()
}

export default {
  getReadConfig,
  saveReadConfig,
  saveBookProgress,
  saveBookProgressWithBeacon,
  getBookShelf,
  getChapterList,
  getBookContent,
  search,
  saveBook,
  deleteBook,

  getSources,
  saveSources,
  saveSource,
  deleteSource,
  debug,

  getProxyCoverUrl,
  getProxyImageUrl,
}
