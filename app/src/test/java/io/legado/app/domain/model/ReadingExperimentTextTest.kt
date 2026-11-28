package io.legado.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingExperimentTextTest {
    @Test
    fun recapExcludesIncompleteParagraphsAndRejectsUnknownEvidence() {
        val chapter = ExperimentChapter(
            index = 2,
            url = "chapter-2",
            title = "chapter",
            passages = listOf(
                ExperimentPassage(0, 0, 5, "已读正文。"),
                ExperimentPassage(1, 6, 13, "未读部分剧透。"),
            ),
        ).before(10)

        assertEquals(listOf("已读正文。"), chapter.passages.map { it.text })
        assertTrue(chapter.hasEvidence(0, "已读"))
        assertFalse(chapter.hasEvidence(1, "剧透"))
        assertFalse(chapter.hasEvidence(0, "剧透"))
    }

    @Test
    fun stageKeepsBodyOffsetsAndDialoguePunctuation() {
        val source = "前言😀。\n“走吧！”他点头。"
        val beats = splitNovelStage(source)
        assertEquals(listOf("前言😀。", "“走吧！”", "他点头。"), beats.map { source.substring(it.start, it.end) })
        assertEquals(listOf(false, true, false), beats.map { it.dialogue })
        assertEquals(1, beats.stageIndexAt(source.indexOf('走')))
        assertEquals(0, beats.stageIndexAt(3))
    }

    @Test
    fun stageKeepsAnOriginalOffsetWhenReturningToEntryBeat() {
        val beats = splitNovelStage("你好。下一段。")
        assertEquals(1, beats.stageReturnOffset(entryOffset = 1, currentIndex = 0))
        assertEquals(3, beats.stageReturnOffset(entryOffset = 1, currentIndex = 1))
    }

    @Test
    fun stageSeparatesDialogueFromNarrationAndKeepsTheQuoteAnchor() {
        val source = "他问：“来了？快坐。”他点头。"
        val beats = splitNovelStage(source)
        assertEquals(listOf("他问：", "“来了？", "快坐。”", "他点头。"),
            beats.map { source.substring(it.start, it.end) })
        assertEquals(listOf(null, 3, 3, null), beats.map { it.dialogueStart })
    }
}
