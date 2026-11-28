import { defineStore } from 'pinia'
import API, { progressWriter } from '@api'
import { readingPosition } from '@/utils/chapterProgress'
import { isStandaloneReader, onStandalonePositionSaved, queuePosition, standalone } from '@/api/standalone'
import type {
  BaseBook,
  Book,
  BookChapter,
  WebBookProgress,
  SeachBook,
} from '@/book'
import type { webReadConfig } from '@/web'
import { ElMessage } from 'element-plus/es'

const default_config: webReadConfig = {
  theme: 0,
  font: 0,
  fontSize: 18,
  readWidth: 800,
  infiniteLoading: false,
  customFontName: '',
  jumpDuration: 1000,
  autoPage: false,
  autoPageSpeed: 10,
  spacing: {
    paragraph: 1,
    line: 0.8,
    letter: 0,
  },
}
let webReadConfigLoadedDate: Date | undefined
let standalonePositionListenerBound = false

export const useBookStore = defineStore('book', {
  state: () => {
    return {
      searchBooks: [] as SeachBook[],
      shelf: [] as Book[],
      catalog: [] as BookChapter[],
      catalogBookUrl: '',
      progressSession: '',
      readingBook: { chapterPos: 0, chapterIndex: 0 } as BaseBook & {
        chapterPos: number
        chapterIndex: number
        isSeachBook?: boolean
        generation?: string
        positionReady?: boolean
      },
      popCataVisible: false,
      contentLoading: true,
      showContent: false,
      config: default_config,
      miniInterface: false,
      readSettingsVisible: false,
    }
  },
  getters: {
    bookProgress: (state): WebBookProgress | undefined =>
      readingPosition(state.readingBook, state.catalogBookUrl, state.catalog[state.readingBook.chapterIndex]),
    theme: state => {
      return state.config.theme
    },
    isNight: state => state.config.theme === 6,
  },
  actions: {
    /** 从后端加载书架书籍，优先返回内存缓存 */
    async loadBookShelf(force = false): Promise<Book[]> {
      const fetchBookshellf_promise = API.getBookShelf().then(resp => {
        const { isSuccess, data, errorMsg } = resp.data
        if (isSuccess === true) {
          if (
            this.shelf.length !== data.length &&
            this.shelf.length > 0 &&
            data.length > 0
          ) {
            ElMessage.info(`书架数据已更新`)
          }
          this.shelf = isStandaloneReader
            ? data
            : data.sort((a, b) => {
                const x = a['durChapterTime'] || 0
                const y = b['durChapterTime'] || 0
                return y - x
              })
        } else {
          if (errorMsg.includes('还没有添加小说') && this.shelf.length > 0) {
            ElMessage.info('当前书架上的书籍已经被删除')
            return (this.shelf = [])
          }
          ElMessage.error(errorMsg ?? '后端返回格式错误！')
        }
        return this.shelf
      })

      if (!force && this.shelf.length > 0) {
        // bookshelf data fetched before: swallow background refresh errors to avoid unhandled rejections
        void fetchBookshellf_promise.catch(() => {})
        return this.shelf
      } else {
        return await fetchBookshellf_promise
      }
    },
    /** 从后端加载书籍目录，优先返回内存缓存 */
    async loadWebCatalog(
      book: typeof this.readingBook,
      signal: AbortSignal,
    ): Promise<BookChapter[] | null> {
      const { bookUrl, name, chapterIndex } = book
      const refresh = API.getChapterList(bookUrl as string, signal)
        .then(({ data: { isSuccess, data, errorMsg }, headers }) => {
          if (signal.aborted || bookUrl !== this.readingBook.bookUrl) return null
          if (isSuccess === false) throw new Error(errorMsg || '获取章节目录失败')
          if (
            bookUrl === this.catalogBookUrl &&
            data.length !== this.catalog.length &&
            data.length > 0 &&
            this.catalog.length > 0
          ) {
            ElMessage.info(`书籍${name}: 章节目录已更新`)
          }
          if (!isStandaloneReader) {
            const token = headers['x-legado-progress-session']
            this.progressSession = typeof token === 'string' ? token : ''
            if (!this.progressSession) ElMessage.warning('服务未返回阅读会话，本页进度暂无法保存')
          }
          this.catalogBookUrl = bookUrl
          this.catalog = data
          return this.catalog
        })
        .catch((error: unknown) => {
          if (!signal.aborted) {
            ElMessage.error(error instanceof Error ? error.message : String(error))
          }
          return null
        })
      if (
        bookUrl === this.catalogBookUrl &&
        this.catalog.length > 0 &&
        this.catalog.length - 1 >= chapterIndex
      ) {
        return this.catalog
      } else {
        return await refresh
      }
    },
    setPopCataVisible(visible: boolean) {
      this.popCataVisible = visible
    },
    setContentLoading(loading: boolean) {
      this.contentLoading = loading
    },
    setReadingBook(readingBook: typeof this.readingBook) {
      if (this.catalogBookUrl !== readingBook.bookUrl) {
        this.catalogBookUrl = ''
        this.progressSession = ''
        this.catalog = []
      }
      this.readingBook = readingBook
    },
    /** 只从从后端加载一次web阅读配置 */
    async loadWebConfig() {
      if (webReadConfigLoadedDate === undefined) {
        const _config = await API.getReadConfig()
        webReadConfigLoadedDate = new Date()
        return this.setConfig(_config)
      }
    },
    setConfig(config?: webReadConfig) {
      this.config = Object.assign({}, this.config, config)
    },
    toggleNightTheme() {
      this.config.theme = this.config.theme === 6 ? 0 : 6
      void API.saveReadConfig(this.config)
    },
    setReadSettingsVisible(visible: boolean) {
      this.readSettingsVisible = visible
    },
    setShowContent(visible: boolean) {
      this.showContent = visible
    },
    setMiniInterface(mini: boolean) {
      this.miniInterface = mini
    },
    async setSearchBooks(books: SeachBook[]) {
      books.forEach(book => {
        const alreadyInResults = this.searchBooks.some(item => item.bookUrl === book.bookUrl)
        if (alreadyInResults) return
        if (isStandaloneReader) {
          this.searchBooks.push(book)
          return
        }
        const isSeachBook = this.shelf.every(
          item => item.bookUrl !== book.bookUrl,
        )
        if (isSeachBook === true) {
          this.searchBooks.push(book)
        }
      })
    },
    clearSearchBooks() {
      this.searchBooks = []
    },
    /** 1.保存进度到app 2.修改内存中的数据*/
    async saveBookProgress(leavingPage = false, force = false) {
      const position = this.bookProgress
      if (!position) return
      const { url, ...progress } = position
      const book = this.shelf.find(item => item.bookUrl === url)
      if (book) {
        Object.assign(book, progress)
        if (!isStandaloneReader) {
          this.shelf = [...this.shelf].sort((a, b) => (b.durChapterTime || 0) - (a.durChapterTime || 0))
        }
      }
      if (isStandaloneReader) {
        if (!standalonePositionListenerBound) {
          standalonePositionListenerBound = true
          onStandalonePositionSaved((savedUrl, saved) => {
            if (this.readingBook.bookUrl === savedUrl && saved.generation !== undefined) {
              this.readingBook.generation = saved.generation
            }
          })
        }
        queuePosition({ ...position, generation: this.readingBook.generation || '', force })
        return
      }
      if (!progressWriter || !this.progressSession) return
      const ordered = progressWriter.stamp(position, this.progressSession)
      if (leavingPage) {
        await API.saveBookProgressWithBeacon(ordered)
        return
      }
      try {
        const { data } = await API.saveBookProgress(ordered)
        if (!data.isSuccess) ElMessage.error(data.errorMsg)
      } catch {
        // The Axios interceptor reports the connection failure.
      }
    },
    async overwriteCloudProgress() {
      if (!isStandaloneReader) return
      const position = this.bookProgress
      if (!position) return
      const saved = await standalone.overwriteProgress(position)
      if (saved?.generation !== undefined) {
        this.readingBook.generation = saved.generation
        sessionStorage.setItem('positionGeneration', saved.generation)
      }
      const { url, ...progress } = position
      const book = this.shelf.find(item => item.bookUrl === url)
      if (book) Object.assign(book, progress)
      return saved
    },
  },
})
