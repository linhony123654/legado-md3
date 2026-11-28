package io.legado.app.ui.book.read

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.emptyPreferences
import io.legado.app.data.repository.ReadSettingsRepository
import io.legado.app.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.coroutines.EmptyCoroutineContext

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReadBookTitleBarActionsTest {
    private lateinit var context: Context
    private lateinit var delegate: ReadButtonConfigDelegate
    private var config = ReadMenuConfig()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        delegate = ReadButtonConfigDelegate(
            context,
            CoroutineScope(EmptyCoroutineContext),
            ReadSettingsRepository(SettingsRepository(), MutableStateFlow(emptyPreferences())),
            object : ReadButtonConfigDelegate.Host {
                override fun updateMenuConfig(transform: (ReadMenuConfig) -> ReadMenuConfig) {
                    config = transform(config)
                }

                override fun applyConfigUpdate(update: ConfigUpdate) = Unit
            },
        )
    }

    @Test
    fun defaultTopBarPlacesCloudProgressBeforeOfflineCacheWhenSyncIsConfigured() {
        delegate.refresh()
        val intents = mutableListOf<ReadBookIntent>()
        val actions = actions(onIntent = intents::add)
        assertEquals(listOf("cloud_progress", "download"), actions.take(2).map { it.id })
        actions.first().onClick()
        assertEquals(listOf(ReadBookIntent.MenuCloudProgress), intents)
        assertFalse(actions(configured = false).any { it.id == "cloud_progress" })
        assertFalse(actions(inBookshelf = false).any { it.id == "cloud_progress" })
        assertEquals(listOf("more_actions"), actions(compact = true).map { it.id })
    }

    @Test
    fun addsProgressBesideCacheWhenUpgradingSavedButtonsAndHonorsTurningItOff() {
        savePreviousConfig("change_source,true;download,true;refresh,false;more_actions,true")
        delegate.refresh()
        assertEquals(
            listOf("change_source", "cloud_progress", "download", "more_actions"),
            actions().map { it.id },
        )
        delegate.saveTitleBarActions(config.titleBarActions.map {
            if (it.id == "cloud_progress") it.copy(enabled = false) else it
        })
        delegate.refresh()
        assertEquals(listOf("change_source", "download", "more_actions"), actions().map { it.id })
    }

    @Test
    fun fullCustomTopBarKeepsItsEnabledButtons() {
        val existing = listOf("search", "download", "refresh", "change_source", "catalog", "more_actions")
        savePreviousConfig(existing.joinToString(";") { "$it,true" })
        delegate.refresh()
        assertEquals(existing, actions().map { it.id })
        assertTrue(config.titleBarActions.any { it.id == "cloud_progress" && !it.enabled })
    }

    private fun savePreviousConfig(value: String) {
        context.getSharedPreferences("title_bar_actions", Context.MODE_PRIVATE)
            .edit()
            .putString("actions", value)
            .apply()
    }

    private fun actions(
        configured: Boolean = true,
        inBookshelf: Boolean = true,
        compact: Boolean = false,
        onIntent: (ReadBookIntent) -> Unit = {},
    ) = loadTitleBarActions(
        context,
        ReadBookUiState(
            menuConfig = config.copy(titleBarCompact = compact),
            isReadingProgressSyncConfigured = configured,
            inBookshelf = inBookshelf,
            isLocalBook = false,
        ),
        eyeProtectionActive = false,
        onIntent = onIntent,
    )
}
