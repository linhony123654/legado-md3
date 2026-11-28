import type { BaseBook, BookChapter, OrderedWebProgress, WebBookProgress } from '@/book'

export function readingPosition(
  book: BaseBook & { chapterIndex: number; chapterPos: number; positionReady?: boolean },
  catalogBookUrl: string,
  chapter?: BookChapter,
): WebBookProgress | undefined {
  if (!book.positionReady || !book.bookUrl || book.bookUrl !== catalogBookUrl ||
    !chapter?.title || chapter.index !== book.chapterIndex ||
    (chapter.bookUrl && chapter.bookUrl !== book.bookUrl)) return
  return {
    url: book.bookUrl, name: book.name, author: book.author,
    durChapterIndex: book.chapterIndex, durChapterPos: book.chapterPos,
    durChapterTime: Date.now(), durChapterTitle: chapter.title,
  }
}

/** Offsets are supplied by the server in the Android reader's UTF-16 body space. */
export const paragraphAtPosition = (
  paragraphs: ReadonlyArray<{ start: number; endExclusive: number }>,
  position: number,
): number => {
  if (paragraphs.length === 0) return -1
  const index = paragraphs.findIndex(paragraph => paragraph.endExclusive > position)
  return index < 0 ? paragraphs.length - 1 : index
}

// Retain the writer and counter on reload or history restoration. A newly opened
// tab gets its own identity even when its sessionStorage is copied from its opener.
export function createProgressWriter(storage: Storage | undefined, resume: boolean) {
  const key = 'legado.web.progressWriter'
  let client = Array.from(crypto.getRandomValues(new Uint8Array(16)), byte =>
    byte.toString(16).padStart(2, '0')).join('')
  let sequence = 0
  const readState = (): { client: string; sequence: number } | undefined => {
    try {
      const previous = JSON.parse(storage?.getItem(key) || 'null')
      if (previous && /^[0-9a-f]{32}$/.test(previous.client) && Number.isSafeInteger(previous.sequence) &&
        previous.sequence >= 0 && previous.sequence < Number.MAX_SAFE_INTEGER) {
        return previous
      }
    } catch { /* Storage may be unavailable in a private browsing context. */ }
  }
  const saved = resume ? readState() : undefined
  if (saved) {
    client = saved.client
    sequence = saved.sequence
  }
  const remember = () => {
    try { storage?.setItem(key, JSON.stringify({ client, sequence })) } catch { /* Continue in memory. */ }
  }
  remember()
  const snapshots = new WeakMap<WebBookProgress, OrderedWebProgress>()
  return {
    client,
    stamp(position: WebBookProgress, progressSession: string): OrderedWebProgress {
      const previous = snapshots.get(position)
      if (previous?.progressSession === progressSession) return previous
      const saved = readState()
      if (saved?.client === client) sequence = Math.max(sequence, saved.sequence)
      const ordered = { ...position, progressSession, progressSequence: ++sequence }
      remember()
      snapshots.set(position, ordered)
      return ordered
    },
  }
}
