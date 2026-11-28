package io.legado.app.domain.usecase

import io.legado.app.domain.gateway.AiStreamEvent
import io.legado.app.domain.gateway.AiTextGateway
import io.legado.app.domain.gateway.AiToolGateway
import io.legado.app.domain.model.AiGenerateRequest
import io.legado.app.domain.model.AiModelConfig
import io.legado.app.domain.model.AiProviderConfig
import io.legado.app.domain.model.AiToolCall
import io.legado.app.domain.model.AiToolDefinition
import io.legado.app.domain.model.AiToolResult
import io.legado.app.domain.model.settings.AiToolSettings
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiToolAwareGenerationUseCaseTest {
    @Test
    fun `read-only generation executes only tools advertised to the model`() = runTest {
        val read = AiToolDefinition("read_book", "", emptyMap())
        val write = AiToolDefinition("save_note", "", emptyMap())
        val executed = mutableListOf<String>()
        val tools = object : AiToolGateway {
            override val settings = flowOf(AiToolSettings())
            override suspend fun updateSettings(transform: (AiToolSettings) -> AiToolSettings) =
                error("Unexpected settings update")

            override fun toolCatalog() = listOf(read, write)
            override fun availableTools() = toolCatalog()
            override fun requiresConfirmation(toolName: String) = toolName == write.name
            override suspend fun execute(call: AiToolCall): AiToolResult {
                executed += call.name
                return AiToolResult(call.id, call.name, "{}")
            }
        }
        val requests = mutableListOf<AiGenerateRequest>()
        val model = object : AiTextGateway {
            override suspend fun generate(request: AiGenerateRequest) = error("Unexpected call")
            override suspend fun fetchModels(provider: AiProviderConfig) = error("Unexpected call")
            override fun generateStream(request: AiGenerateRequest) = if (requests.isEmpty()) {
                requests += request
                flowOf(
                    AiStreamEvent.ToolCallDelta("read", 0, read.name, "{}", "function"),
                    AiStreamEvent.ToolCallDelta("write", 1, write.name, "{}", "function"),
                )
            } else {
                requests += request
                flowOf(AiStreamEvent.Content("done"))
            }
        }

        val provider = AiProviderConfig("test", "test", "openai", "https://example.test", "")
        val request = AiGenerateRequest(
            model = AiModelConfig("test", provider, "test", "test"),
            messages = emptyList(),
        )
        assertEquals("done", AiToolAwareGenerationUseCase(model, tools).generate(request))
        assertEquals(listOf(read), requests.first().tools)
        assertEquals(listOf(read.name), executed)
        assertTrue(requests.last().messages.last().content.contains("unavailable", ignoreCase = true))
    }
}
