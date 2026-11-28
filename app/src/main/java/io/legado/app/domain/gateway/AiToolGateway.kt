package io.legado.app.domain.gateway

import io.legado.app.domain.model.AiToolCall
import io.legado.app.domain.model.AiToolDefinition
import io.legado.app.domain.model.AiToolResult
import io.legado.app.domain.model.settings.AiToolSettings
import kotlinx.coroutines.flow.Flow

interface AiToolGateway {
    val settings: Flow<AiToolSettings>
    suspend fun updateSettings(transform: (AiToolSettings) -> AiToolSettings)
    fun toolCatalog(): List<AiToolDefinition>
    fun availableTools(): List<AiToolDefinition>
    fun requiresConfirmation(toolName: String): Boolean
    suspend fun execute(call: AiToolCall): AiToolResult
}

internal suspend fun AiToolGateway.executeOfferedTool(
    call: AiToolCall,
    offeredTools: List<AiToolDefinition>,
): AiToolResult = if (offeredTools.any { it.name == call.name }) {
    execute(call)
} else {
    call.unavailableResult()
}

internal fun AiToolCall.unavailableResult() =
    AiToolResult(id, name, """{"error":"This tool is unavailable for this request."}""")
