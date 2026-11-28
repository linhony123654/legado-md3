package io.legado.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ReadingAssetKind {
    Image,
    Font,
}

@Serializable
enum class ReadingAssetTarget(val kind: ReadingAssetKind) {
    DayBackground(ReadingAssetKind.Image),
    NightBackground(ReadingAssetKind.Image),
    TextFont(ReadingAssetKind.Font),
    TitleFont(ReadingAssetKind.Font),
}
