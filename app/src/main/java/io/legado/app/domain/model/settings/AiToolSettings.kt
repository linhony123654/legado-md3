package io.legado.app.domain.model.settings

data class AiToolSettings(
    val disabledTools: Set<String> = emptySet(),
)
