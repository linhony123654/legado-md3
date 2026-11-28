package io.legado.app.ui.book.cache.manage

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import io.legado.app.R
import io.legado.app.domain.model.CloudCachedBook
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.help.config.AppConfigStore
import io.legado.app.ui.theme.AppTheme
import kotlinx.collections.immutable.persistentMapOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import splitties.init.injectAsAppCtx

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "w400dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class BookCacheTabsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun switchesFromLongShelfToOtherCategoriesAndRemembersShelfPosition() {
        val context = RuntimeEnvironment.getApplication().also { it.injectAsAppCtx() }
        AppConfigStore.init(context)
        val shelf = (0 until 80).map { book("Shelf $it") }
        val offShelf = book("Archived").copy(isNotShelf = true)
        val remote = CloudCachedBook(bookUrl = "remote", name = "Remote only")
        val existing = remote.copy(bookUrl = shelf.first().bookUrl, name = "Cloud duplicate")
        val state = BookCacheManageUiState(
            isLoading = false, shelfBooks = shelf, notShelfBooks = listOf(offShelf),
            cloud = CloudCacheUiState(configured = true, loaded = true,
                books = persistentMapOf(remote.bookUrl to remote, existing.bookUrl to existing)),
        )
        val localUrls = (shelf + offShelf).mapTo(hashSetOf()) { it.bookUrl }
        compose.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                AppTheme(AppUiConfiguration(), applyBackground = false) {
                    BookCacheManageScreen(state, localUrls, emptySet(), {}, {}, {})
                }
            }
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToIndex(55)
        compose.onNodeWithText("Shelf 55").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.cloud_cache_only)).performClick()
        compose.onNodeWithText("Remote only").assertIsDisplayed()
        compose.onNodeWithText("Cloud duplicate").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.cache_section_not_in_bookshelf)).performClick()
        compose.onNodeWithText("Archived").assertIsDisplayed()
        compose.onNodeWithText("Remote only").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.cache_section_bookshelf)).performClick()
        compose.onNodeWithText("Shelf 55").assertIsDisplayed()
    }

    private fun book(name: String) = BookCacheBookItem(
        bookUrl = name, name = name, author = "", totalCount = 1, cachedCount = 1,
        cachedFileCount = 1, waitingCount = 0, downloadingCount = 0, pausedCount = 0,
        errorCount = 0, isNotShelf = false, group = 0,
    )
}
