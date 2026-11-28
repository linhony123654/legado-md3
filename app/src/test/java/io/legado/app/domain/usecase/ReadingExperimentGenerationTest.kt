package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.AiTextGateway
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiGenerateResponse
import io.legado.app.domain.model.AiModelConfig
import io.legado.app.domain.model.AiProviderConfig
import io.legado.app.domain.model.AiTaskPresetConfig
import io.legado.app.domain.model.CompanionWriting
import io.legado.app.domain.model.ExperimentChapter
import io.legado.app.domain.model.ExperimentPassage
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingExperimentGenerationTest {
    private val provider = AiProviderConfig("test", "test", "openai", "https://example.test", "")
    private val preset = AiTaskPresetConfig(
        "test", "test", "test", AiModelConfig("test", provider, "test", "test"), "",
    )

    @Test
    fun recapSendsOnlyReadParagraphsAndVerifiesTheResponse() = runTest {
        val gateway = FixedGateway(
            """[
              {"paragraphId":1,"quote":"她登上渡船","summary":"上船"},
              {"paragraphId":2,"quote":"剧透标识","summary":"未来情节"},
              {"paragraphId":1,"quote":"她登上渡船","summary":"虚构关系",
               "kind":"relationship","name":"渡船","otherName":"尚未登场的人"}
            ]""",
        )
        val chapter = ExperimentChapter(
            20, "ch20", "本章", listOf(
                ExperimentPassage(1, 0, 7, "她登上渡船。"),
                ExperimentPassage(2, 7, 14, "剧透标识。"),
            ),
        )
        val result = ReadingExperimentGeneration(gateway).recap(preset, chapter.before(9))
        assertEquals(listOf("上船"), result.map { it.summary })
        val request = gateway.requests.single()
        assertTrue(request.messages.last().content.contains("她登上渡船"))
        assertFalse(request.messages.any { "剧透标识" in it.content })
        assertTrue(request.tools.isEmpty())
        assertNull(request.toolContext)
    }

    @Test
    fun companionUsesOnlyTheSelectionAndItsProvidedContext() = runTest {
        val gateway = FixedGateway("她是在等船。")
        val result = ReadingExperimentGeneration(gateway).answer(preset, "她看向河面。", "船还没到。", "她在等什么？")
        assertEquals("她是在等船。", result)
        val request = gateway.requests.single()
        val prompt = request.messages.last().content
        assertTrue(prompt.contains("她看向河面。"))
        assertTrue(prompt.contains("船还没到。"))
        assertTrue(prompt.contains("她在等什么？"))
        assertEquals(2, request.messages.size)
        assertTrue(request.tools.isEmpty())
        assertNull(request.toolContext)
    }

    @Test
    fun onlyRevisionIncludesTheOriginalNoteAndNoWritingModeOffersTools() = runTest {
        val gateway = FixedGateway("信封暗示她提前做了准备。")
        val generation = ReadingExperimentGeneration(gateway)
        for (purpose in CompanionWriting.entries) {
            val draft = generation.draft(
                preset, purpose, "她打开信封。", "她回到房间。", "写得简短一点", "这封信值得留意。",
            )
            assertEquals("信封暗示她提前做了准备。", draft)
            val request = gateway.requests.last()
            val input = request.messages.last().content
            assertTrue("她打开信封。" in input)
            assertTrue("她回到房间。" in input)
            assertTrue("写得简短一点" in input)
            assertEquals(purpose == CompanionWriting.Revision, "这封信值得留意。" in input)
            assertTrue(request.tools.isEmpty())
            assertNull(request.toolContext)
        }
        assertEquals(3, gateway.requests.map { it.messages.first().content }.distinct().size)
    }

    private class FixedGateway(private val answer: String) : AiTextGateway {
        val requests = mutableListOf<AiGenerateRequest>()

        override suspend fun generate(request: AiGenerateRequest): Result<AiGenerateResponse> {
            requests += request
            return Result.success(AiGenerateResponse(answer))
        }

        override fun generateStream(request: AiGenerateRequest) = error("Unexpected streaming request")
        override suspend fun fetchModels(provider: AiProviderConfig) = error("Unexpected model discovery")
    }
}
