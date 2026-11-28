<template>
  <div :class="{ 'index-wrapper': true, night: isNight, day: !isNight, standalone: isStandaloneReader }">
    <div class="navigation-wrapper">
      <div class="navigation-title-wrapper">
        <div class="navigation-title">{{ isStandaloneReader ? '我的书架' : '阅读' }}</div>
        <div v-if="!isStandaloneReader" class="navigation-sub-title">清风不识字，何故乱翻书</div>
      </div>
      <div class="search-wrapper">
        <el-input
          :placeholder="isStandaloneReader ? '搜索书名或作者' : '搜索书籍，在线书籍自动加入书架'"
          aria-label="搜索书名或作者"
          v-model="searchWord"
          class="search-input"
          :prefix-icon="SearchIcon"
          @keyup.enter="searchBook"
        >
          <template v-if="isStandaloneReader" #suffix>
            <button v-if="searchWord || isSearching" class="shelf-search" type="button" @click="clearSearch">清空</button>
            <button class="shelf-search" type="button" @click="searchBook">搜索</button>
          </template>
        </el-input>
      </div>
      <div v-if="isStandaloneReader" class="shelf-controls">
        <button type="button" @click="sourceFile?.click()">导入书源</button>
        <input ref="sourceFile" type="file" accept=".json,application/json" hidden @change="importSources">
        <button type="button" @click="editGroup()">新建分组</button>
        <label for="shelf-group">书架分组</label>
        <select id="shelf-group" v-model="activeGroup">
          <option value="">全部</option>
          <option v-for="record in groups" :key="record.id" :value="record.id">{{ record.group?.name }}</option>
        </select>
        <template v-if="selectedGroup">
          <button type="button" @click="editGroup(selectedGroup)">重命名</button>
          <button type="button" @click="removeGroup(selectedGroup)">移除分组</button>
        </template>
        <p v-if="shelfError" role="status">{{ shelfError }}</p>
      </div>
      <div v-else class="bottom-wrapper">
        <div class="recent-wrapper">
          <div class="recent-title">最近阅读</div>
          <div class="reading-recent">
            <el-tag
              :type="
                readingRecent.name == '尚无阅读记录' ? 'warning' : 'primary'
              "
              class="recent-book"
              size="large"
              @click="
                toDetail(
                  readingRecent.bookUrl,
                  readingRecent.name,
                  readingRecent.author,
                  readingRecent.chapterIndex,
                  readingRecent.chapterPos,
                  readingRecent.isSeachBook,
                  true,
                )
              "
              :class="{ 'no-point': readingRecent.bookUrl == '' }"
            >
              {{ readingRecent.name }}
            </el-tag>
          </div>
        </div>
        <div class="setting-wrapper">
          <div class="setting-title">基本设定</div>
          <div class="setting-item">
            <el-tag
              :type="connectType"
              size="large"
              class="setting-connect"
              @click="setLegadoRetmoteUrl"
            >
              {{ connectStatus }}
            </el-tag>
          </div>
        </div>
      </div>
      <div v-if="!isStandaloneReader" class="bottom-icons">
        <a
          href="https://github.com/gedoor/legado_web_bookshelf"
          target="_blank"
        >
          <div class="bottom-icon">
            <img :src="githubUrl" alt="" />
          </div>
        </a>
      </div>
    </div>
    <div class="shelf-wrapper" ref="shelfWrapper">
      <p class="standalone-empty" v-if="isStandaloneReader && !books.length && !isSearching">
        书架还没有书。导入书源后搜索，或在安卓连接这台服务同步书架。
      </p>
      <book-items
        :books="books"
        :shelfUrls="shelfUrls"
        @bookClick="handleBookClick"
        :isSearch="isSearching"
      ></book-items>
    </div>
  </div>
</template>

<script setup lang="ts">
import '@/assets/bookshelf.css'
import '@/assets/fonts/shelffont.css'
import { useBookStore } from '@/store'
import githubUrl from '@/assets/imgs/github.png'
import { useLoading } from '@/hooks/loading'
import { Search as SearchIcon } from '@element-plus/icons-vue'
import API, { legado_http_entry_point } from '@api'
import { validatorHttpUrl } from '@/utils/utils'
import type { Book, SeachBook } from '@/book'
import { flushWebProgress, flushWebShelf, isStandaloneReader, standalone, type ShelfRecord, type StandaloneBook } from '@/api/standalone'

const store = useBookStore()
const isNight = computed(() => store.isNight)

const readingRecent = ref<typeof store.readingBook>({
  name: '尚无阅读记录',
  author: '',
  bookUrl: '',
  chapterIndex: 0,
  chapterPos: 0,
  isSeachBook: false,
})

const shelfWrapper = ref<HTMLElement>()
//const shelfWrapper = useTemplateRef<HTMLElement>("shelfWrapper")
const { showLoading, closeLoading, loadingWrapper, isLoading } = useLoading(
  shelfWrapper,
  '正在获取书籍信息',
)

// 书架书籍和在线书籍搜索
const books = shallowRef<Book[] | SeachBook[]>([])
const shelf = computed(() => store.shelf)
const shelfUrls = computed(() => new Set(shelf.value.map(book => book.bookUrl)))
const groups = ref<ShelfRecord[]>([])
const activeGroup = ref('')
const selectedGroup = computed(() => groups.value.find(record => record.id === activeGroup.value))
const sourceFile = ref<HTMLInputElement>()
const shelfError = ref('')
let refreshTimer: number | undefined
const searchWord = ref('')
const isSearching = ref(false)
watchEffect(() => {
  if (isSearching.value && searchWord.value != '') return
  isSearching.value = false
  books.value = []
  const visible = activeGroup.value
    ? shelf.value.filter(book => (book as StandaloneBook).groups?.includes(activeGroup.value))
    : shelf.value
  books.value = visible.filter(book => {
    return (
      book.name.includes(searchWord.value) ||
      book.author.includes(searchWord.value)
    )
  })
})

async function refreshStandAloneShelf() {
  try {
    const snapshot = (await flushWebShelf()) ?? await standalone.shelf()
    groups.value = snapshot.records.filter(record => record.group && !record.deleted)
      .sort((a, b) => (a.group?.order || 0) - (b.group?.order || 0))
    if (activeGroup.value && !selectedGroup.value) activeGroup.value = ''
    await store.loadBookShelf(true)
    shelfError.value = ''
  } catch {
    shelfError.value = '书架连接暂时不可用'
  }
}

function clearSearch() {
  searchWord.value = ''
  isSearching.value = false
  store.clearSearchBooks()
  closeLoading()
}

async function importSources(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  try {
    const count = await standalone.importSources(JSON.parse((await file.text()).replace(/^\uFEFF/, '')))
    ElMessage.success('已导入 ' + count + ' 条书源')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '书源导入失败')
  } finally {
    input.value = ''
  }
}

async function editGroup(record?: ShelfRecord) {
  const prompt = await ElMessageBox.prompt('输入分组名称', record ? '重命名分组' : '新建分组', {
    inputValue: record?.group?.name,
    inputValidator: value => !!value?.trim() || '请输入分组名称',
  }).catch(() => null)
  if (!prompt) return
  const id = record?.id || crypto.randomUUID()
  await writeGroup({ id, revision: record?.revision || 0,
    group: { name: prompt.value.trim(), order: record?.group?.order ?? groups.value.length } })
}

async function removeGroup(record: ShelfRecord) {
  if (!await ElMessageBox.confirm('移除此分组后，书籍仍在全部书架中。', '移除分组').catch(() => false)) return
  await writeGroup({ id: record.id, revision: record.revision, deleted: true })
}

async function writeGroup(record: ShelfRecord) {
  try {
    const result = await standalone.changeShelf([record])
    if (result.queued) {
      groups.value = groups.value.filter(group => group.id !== record.id)
      if (!record.deleted) groups.value.push(record)
      shelfError.value = '分组改动将在联网后同步'
      return
    }
    if (result.conflicts.length) ElMessage.warning('分组已在另一设备更新')
    await refreshStandAloneShelf()
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '分组同步失败')
  }
}
//搜索在线书籍
const searchBook = () => {
  if (searchWord.value == '') return
  books.value = []
  store.clearSearchBooks()
  showLoading()
  isSearching.value = true
  API.search(
    searchWord.value,
    searcBooks => {
      if (isLoading) {
        closeLoading()
      }
      try {
        store.setSearchBooks(searcBooks)
        books.value = store.searchBooks
        //store.searchBooks.forEach((item) => books.value.push(item));
      } catch (e) {
        ElMessage.error('后端数据错误')
        throw e
      }
    },
    () => {
      closeLoading()
      if (books.value.length == 0) {
        ElMessage.info('搜索结果为空')
      }
    },
  )
}

//连接状态
const connectionStore = useConnectionStore()
const { connectStatus, connectType } = storeToRefs(connectionStore)

const setLegadoRetmoteUrl = () => {
  ElMessageBox.prompt(
    '请输入 后端地址 ( 如：http://127.0.0.1:9527 或者通过内网穿透的地址)',
    '提示',
    {
      confirmButtonText: '确定',
      cancelButtonText: '取消',
      inputPlaceholder: legado_http_entry_point,
      inputValidator: value => {
        if (!validatorHttpUrl(value)) return false
        const url = new URL(value)
        return !url.username && !url.password
      },
      inputErrorMessage: '输入的格式不对',
    },
  ).then(({ value }) => {
    // Keep credentials, images and unload beacons on the selected device's origin.
    const base = new URL(value)
    base.pathname = base.pathname.replace(/\/?$/, '/')
    location.assign(new URL('vue/index.html', base).href)
  }).catch(() => {})
}

const router = useRouter()
const handleBookClick = async (book: SeachBook | Book) => {
  if (isStandaloneReader) {
    await router.push({ name: 'book', params: { id: book.bookUrl } })
    return
  }
  // 判断是否为 searchBook
  const isSeachBook = 'respondTime' in book
  if (isSeachBook) {
    await API.saveBook(book)
  }
  const {
    bookUrl,
    name,
    author,
    // @ts-expect-error: descruct with default value
    durChapterIndex = 0,
    // @ts-expect-error: descruct with default value
    durChapterPos = 0,
  } = book

  toDetail(bookUrl, name, author, durChapterIndex, durChapterPos, isSeachBook)
}
const toDetail = (
  bookUrl: string,
  bookName: string,
  bookAuthor: string,
  chapterIndex: number,
  chapterPos: number,
  isSeachBook: boolean | undefined = false,
  fromReadRecentClick = false,
) => {
  if (bookName === '尚无阅读记录') return
  // 最近书籍不再书架上 自动搜索
  if (
    fromReadRecentClick &&
    shelf.value.every(book => book.bookUrl !== bookUrl)
  ) {
    searchWord.value = bookName
    searchBook()
    return
  }
  sessionStorage.setItem('bookUrl', bookUrl)
  sessionStorage.setItem('bookName', bookName)
  sessionStorage.setItem('bookAuthor', bookAuthor)
  sessionStorage.setItem('chapterIndex', String(chapterIndex))
  sessionStorage.setItem('chapterPos', String(chapterPos))
  sessionStorage.setItem('isSeachBook', String(isSeachBook))
  readingRecent.value = {
    name: bookName,
    author: bookAuthor,
    bookUrl,
    chapterIndex,
    chapterPos,
    isSeachBook,
  }
  localStorage.setItem('readingRecent', JSON.stringify(readingRecent.value))
  router.push({
    path: '/chapter',
  })
}

const loadShelf = async () => {
  await store.loadWebConfig()
  await store.loadBookShelf()
}

onMounted(() => {
  if (isStandaloneReader) {
    flushWebProgress()
    void store.loadWebConfig()
    void refreshStandAloneShelf()
    refreshTimer = window.setInterval(() => {
      if (document.visibilityState === 'visible') void refreshStandAloneShelf()
    }, 12_000)
    return
  }
  //获取最近阅读书籍
  const readingRecentStr = localStorage.getItem('readingRecent')
  if (readingRecentStr != null) {
    readingRecent.value = JSON.parse(readingRecentStr)
    if (typeof readingRecent.value.chapterIndex == 'undefined') {
      readingRecent.value.chapterIndex = 0
    }
  }
  console.log('bookshelf mounted')
  loadingWrapper(loadShelf())
})

onBeforeUnmount(() => window.clearInterval(refreshTimer))
</script>

<style lang="scss" scoped>
.index-wrapper {
  height: 100%;
  width: 100%;
  display: flex;
  flex-direction: row;

  .navigation-wrapper {
    width: 260px;
    min-width: 260px;
    padding: 48px 36px;
    background-color: #f7f7f7;

    .navigation-title {
      font-size: 24px;
      font-weight: 500;
      font-family: FZZCYSK;
    }

    .navigation-sub-title {
      font-size: 16px;
      font-weight: 300;
      font-family: FZZCYSK;
      margin-top: 16px;
      color: #b1b1b1;
    }

    .search-wrapper {
      .search-input {
        border-radius: 50%;
        margin-top: 24px;

        :deep(.el-input__wrapper) {
          border-radius: 50px;
          border-color: #e3e3e3;
        }
      }
    }

    .bottom-wrapper {
      display: flex;
      flex-direction: column;
    }

    .recent-wrapper {
      margin-top: 36px;

      .recent-title {
        font-size: 14px;
        color: #b1b1b1;
        font-family: FZZCYSK;
      }

      .reading-recent {
        margin: 18px 0;

        .recent-book {
          font-size: 10px;
          /*           // font-weight: 400;
          // margin: 12px 0;
          // font-weight: 500;
          // color: #6B7C87; */
          cursor: pointer;
          /*           // padding: 6px 18px; */
        }
      }
    }

    .setting-wrapper {
      margin-top: 36px;

      .setting-title {
        font-size: 14px;
        color: #b1b1b1;
        font-family: FZZCYSK;
      }

      .no-point {
        pointer-events: none;
      }

      .setting-connect {
        font-size: 8px;
        margin-top: 16px;
        /*         // color: #6B7C87; */
        cursor: pointer;
      }
    }

    .bottom-icons {
      position: fixed;
      bottom: 0;
      height: 120px;
      width: 260px;
      align-items: center;
      display: flex;
      flex-direction: row;
    }
  }

  .shelf-wrapper {
    padding: 48px 48px;
    width: 100%;
    display: flex;
    flex-direction: column;
    box-sizing: border-box;
    overflow: hidden;
  }
}

@media screen and (max-width: 750px) {
  .index-wrapper {
    overflow-x: hidden;
    flex-direction: column;

    .navigation-wrapper {
      padding: 20px 24px;
      box-sizing: border-box;
      width: 100%;

      .navigation-title-wrapper {
        white-space: nowrap;
        display: flex;
        justify-content: space-between;
        align-items: flex-end;
      }

      .bottom-wrapper {
        flex-direction: row;

        > * {
          flex-grow: 1;
          margin-top: 18px;

          .reading-recent,
          .setting-item {
            margin-bottom: 0px;
          }
        }
      }

      .bottom-icons {
        display: none;
      }
    }

    .shelf-wrapper {
      padding: 0;
      flex-grow: 1;

      :deep(.el-loading-spinner) {
        display: none;
      }
    }
  }
}

.night {
  .navigation-wrapper {
    background-color: #454545;

    .navigation-title {
      color: #aeaeae;
    }

    .search-wrapper {
      .search-input {
        .el-input__wrapper {
          background-color: #454545;
        }

        .el-input__inner {
          color: #b1b1b1;
        }
      }
    }
  }

  :deep(.shelf-wrapper) {
    background-color: #161819;
  }
}

.standalone {
  background: #edf2ef;
  .navigation-wrapper { background: #f8faf8; border-right: 1px solid #dce5e0; }
  .navigation-title { font-family: inherit; font-weight: 650; color: #1c3c3b; }
  .shelf-controls { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-top: 20px; }
  .shelf-controls label { width: 100%; margin-top: 12px; font-size: 14px; }
  .shelf-controls select { width: 100%; }
  button, select { color: inherit; font: inherit; background: transparent; border: 1px solid #9fb8ad; border-radius: 8px; padding: 8px 10px; }
  button { cursor: pointer; }
  .shelf-search { font-size: 12px; padding: 4px 6px; border: 0; }
  .standalone-empty { padding: 20px; color: #506661; line-height: 1.7; }
  :deep(.book) { background: #f9fbf9; border-radius: 16px; box-sizing: border-box; width: 100%; }
  :deep(.books-wrapper .wrapper) { grid-template-columns: repeat(auto-fill, minmax(min(290px, 100%), 1fr)); }
  &.night {
    color: #d7e6e1;
    .navigation-wrapper { background: #1e2a2a; border-color: #304340; }
    .navigation-title { color: #deede8; }
    :deep(.book) { background: #1d2829; }
  }
}

@media screen and (max-width: 750px) {
  .standalone {
    .shelf-wrapper { padding: 14px; min-height: 0; }
    .shelf-controls label { width: auto; margin-top: 0; }
    .shelf-controls select { width: auto; }
  }
}
</style>
