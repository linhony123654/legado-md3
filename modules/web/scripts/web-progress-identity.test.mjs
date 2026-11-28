import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import ts from 'typescript'

const source = readFileSync(new URL('../src/utils/chapterProgress.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { target: ts.ScriptTarget.ES2021, module: ts.ModuleKind.ESNext },
})
const { readingPosition, createProgressWriter } = await import(`data:text/javascript;base64,${Buffer.from(outputText).toString('base64')}`)
const first = { bookUrl: 'one', name: 'Shared', author: '', chapterIndex: 0, chapterPos: 17, positionReady: true }
const second = { ...first, bookUrl: 'two', chapterPos: 2 }
const firstChapter = { bookUrl: first.bookUrl, title: 'Intro', index: 0 }
const secondChapter = { ...firstChapter, bookUrl: second.bookUrl }

test('embedded progress is a snapshot of the selected edition', () => {
  const original = readingPosition(first, first.bookUrl, firstChapter)
  const selected = readingPosition(second, second.bookUrl, secondChapter)
  assert.equal(original.url, first.bookUrl)
  assert.equal(original.durChapterPos, 17)
  assert.equal(selected.url, second.bookUrl)
  assert.equal(selected.durChapterPos, 2)
})

test('stale catalogue, chapter, or pending content cannot produce a save', () => {
  assert.equal(readingPosition(second, first.bookUrl, firstChapter), undefined)
  assert.equal(readingPosition(second, second.bookUrl, firstChapter), undefined)
  assert.equal(readingPosition(second, second.bookUrl, { ...secondChapter, index: 1 }), undefined)
  assert.equal(readingPosition({ ...second, positionReady: false }, second.bookUrl, secondChapter), undefined)
})

test('standalone chapters use the catalogue request ID as their owner', () => {
  assert.equal(readingPosition(second, second.bookUrl, { title: 'Intro', index: 0 }).url, second.bookUrl)
})

test('transport retries reuse the sequence of their snapshot across a deliberate rewind', () => {
  const writer = createProgressWriter(undefined, false)
  const forward = readingPosition(first, first.bookUrl, firstChapter)
  const rewind = { ...forward, durChapterPos: 0, durChapterTime: forward.durChapterTime - 999 }
  const original = writer.stamp(forward, 'lease')
  const later = writer.stamp(rewind, 'lease')
  assert.equal(later.progressSequence, original.progressSequence + 1)
  assert.deepEqual(writer.stamp(forward, 'lease'), original)
  assert.deepEqual(writer.stamp(rewind, 'lease'), later)
  assert.equal(later.durChapterPos, 0)
})

test('reload resumes its counter and a copied tab starts an independent writer', () => {
  const values = new Map()
  const storage = {getItem: key => values.get(key), setItem: (key, value) => values.set(key, value)}
  const w = createProgressWriter(storage, false)
  const position = readingPosition(second, second.bookUrl, secondChapter)
  const firstSequence = w.stamp(position, 'lease').progressSequence
  const reloaded = createProgressWriter(storage, true)
  assert.equal(reloaded.client, w.client)
  const reloadedSequence = reloaded.stamp(position, 'lease').progressSequence
  assert.ok(reloadedSequence > firstSequence)
  assert.ok(w.stamp({ ...position }, 'lease').progressSequence > reloadedSequence)
  const copied = createProgressWriter(storage, false)
  assert.notEqual(copied.client, w.client)
  assert.equal(copied.stamp(position, 'other-lease').progressSequence, 1)
})
