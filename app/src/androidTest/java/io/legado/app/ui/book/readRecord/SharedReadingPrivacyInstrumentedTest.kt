package io.legado.app.ui.book.readRecord

import android.graphics.Bitmap
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.descendants
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.legado.app.R
import io.legado.app.data.entities.readRecord.ReadRecord
import io.legado.app.data.entities.readRecord.ReadRecordDetail
import io.legado.app.domain.gateway.PrivateAccessGateway
import io.legado.app.domain.gateway.PrivateContentGateway
import io.legado.app.domain.model.PrivateAccessState
import io.legado.app.domain.model.PrivateRecordSource
import io.legado.app.domain.model.WebReadingPeriod
import io.legado.app.domain.model.settings.AppUiConfiguration
import io.legado.app.domain.model.settings.PrivateAccessSettings
import io.legado.app.ui.theme.AppTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.core.context.GlobalContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class SharedReadingPrivacyInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun firstFrameAndUpdatedSessionsWaitForLocalAuthorization() {
        val activity = compose.activity
        val settings = MutableStateFlow<PrivateAccessSettings?>(null)
        val grants = MutableStateFlow<PrivateAccessState?>(null)
        val facts = ConcurrentHashMap<Set<String>, MutableStateFlow<List<PrivateRecordSource>?>>()
        fun source(names: Set<String>) = facts.getOrPut(names) { MutableStateFlow(null) }

        val access = object : PrivateAccessGateway by GlobalContext.get().get<PrivateAccessGateway>() {
            override val settings = settings.filterNotNull()
            override val state = grants.filterNotNull()
        }
        val content = object : PrivateContentGateway by GlobalContext.get().get<PrivateContentGateway>() {
            override fun flowPrivateRecordSources(names: Set<String>?) = source(names.orEmpty()).filterNotNull()
        }
        val isolated = koinApplication { modules(module {
            single<PrivateContentGateway> { content }
            single<PrivateAccessGateway> { access }
        }) }
        val zone = ZoneId.of("UTC")
        val secret = SharedReadingSession("1", "Hidden night reading", "Test author", "web", 1_700_001_234_000, 1_700_002_345_000, 75)
        val public = secret.copy(id = "2", name = "Open morning reading", startMs = 1_720_001_234_000,
            endMs = 1_720_001_234_000 + 182_000, chapter = 120)
        val next = secret.copy(id = "3", name = "New private page", chapter = 88)
        val contributorCount = mutableStateOf(0)
        val reportDuration = 987_000L
        val sessions = mutableStateOf(persistentListOf(secret, public))
        val privateCopy = PrivateRecordSource(" Hidden\u00a0night\treading ", "Test\u3000 author", "book://private", 8L)
        val names = setOf(secret.name, public.name)

        val firstFrame = AtomicReference<Set<String>?>()
        val decor = activity.window.decorView as ViewGroup
        val heading = activity.getString(R.string.web_reading_sessions)
        val drawListener = object : ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (firstFrame.get() != null) return
                val labels = mutableSetOf<String>()
                fun visit(node: SemanticsNode) {
                    node.config.getOrNull(SemanticsProperties.Text)?.forEach { labels += it.text }
                    node.config.getOrNull(SemanticsProperties.ContentDescription)?.let(labels::addAll)
                    node.children.forEach(::visit)
                }
                decor.descendants.filterIsInstance<RootForTest>().forEach { visit(it.semanticsOwner.unmergedRootSemanticsNode) }
                if (heading in labels) {
                    firstFrame.set(labels)
                    decor.post { decor.viewTreeObserver.removeOnDrawListener(this) }
                }
            }
        }
        compose.runOnUiThread { decor.viewTreeObserver.addOnDrawListener(drawListener) }
        compose.setContent {
            KoinIsolatedContext(isolated) {
                AppTheme(AppUiConfiguration()) {
                    // Keep both real lazy-list rows in the viewport at handset and tablet resolutions.
                    CompositionLocalProvider(LocalDensity provides Density(1f)) {
                        ReadRecordOverviewScreen(ReadRecordOverviewUiState(), false,
                            SharedReadingState.Ready(WebReadingPeriod("day", LocalDate.of(2024, 1, 1), zone),
                                reportDuration, 0, contributorCount.value, persistentListOf(), persistentListOf(), sessions.value, null),
                            {}, { _, _ -> null }, {}, { _, _ -> })
                    }
                }
            }
        }

        fun fields(row: SharedReadingSession): List<String> {
            val formatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withZone(zone)
            return listOf(row.name,
                activity.getString(R.string.web_reading_session_detail, activity.getString(R.string.web_reading_source_web),
                    row.chapter + 1, ReadRecordFormatter.formatDuration(row.endMs - row.startMs)),
                activity.getString(R.string.web_reading_session_range, formatter.format(Instant.ofEpochMilli(row.startMs)),
                    formatter.format(Instant.ofEpochMilli(row.endMs))))
        }
        fun hidden(row: SharedReadingSession) = fields(row).forEach {
            compose.onNodeWithText(it, useUnmergedTree = true).assertDoesNotExist()
        }
        fun shown(row: SharedReadingSession) = fields(row).forEach {
            compose.onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed()
        }
        fun saveFrame(name: String) {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            File(activity.cacheDir, "shared-reading-$name.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }

        compose.onNodeWithText(activity.getString(R.string.web_reading_sessions)).assertIsDisplayed()
        compose.waitUntil { firstFrame.get() != null }
        val labels = firstFrame.get()!!
        for (field in fields(secret) + fields(public)) {
            assertFalse("Sensitive content in the first drawn frame: $field", labels.any { field in it })
        }
        hidden(secret)
        hidden(public)
        saveFrame("pending")
        val locked = PrivateAccessState(isEnabled = true)
        compose.runOnIdle {
            settings.value = PrivateAccessSettings(enabled = true)
            grants.value = locked
        }
        hidden(secret)
        hidden(public)
        compose.runOnIdle { source(names).value = listOf(privateCopy) }
        hidden(secret)
        shown(public)
        saveFrame("locked")
        compose.runOnIdle { grants.value = locked.copy(grantedBookUrls = setOf(privateCopy.bookUrl)) }
        shown(secret)
        saveFrame("granted")
        compose.runOnIdle { grants.value = locked }
        hidden(secret)
        compose.runOnIdle { source(names).value = listOf(privateCopy, privateCopy.copy(name = public.name)) }
        hidden(public)
        compose.runOnIdle { sessions.value = persistentListOf(next) }
        hidden(next)
        compose.runOnIdle { source(setOf(next.name)).value = listOf(privateCopy.copy(name = next.name)) }
        hidden(next)
        compose.runOnIdle { grants.value = locked.copy(grantedGroupIds = setOf(8L)) }
        shown(next)
        compose.runOnIdle { grants.value = locked }
        hidden(next)

        // A report can include contributors outside both its top-ten ranking and the current history page.
        compose.runOnIdle {
            sessions.value = persistentListOf(public)
            contributorCount.value = 12
        }
        val total = ReadRecordFormatter.formatDuration(reportDuration)
        compose.onNodeWithText(total).assertDoesNotExist()
        compose.runOnIdle { source(emptySet()).value = listOf(privateCopy) }
        shown(public)
        compose.onNodeWithText(total).assertDoesNotExist()
        compose.runOnIdle { grants.value = locked.copy(isUnlocked = true) }
        compose.onNodeWithText(total).assertIsDisplayed()
        compose.runOnIdle { grants.value = locked }
        compose.onNodeWithText(total).assertDoesNotExist()
        compose.runOnIdle { source(emptySet()).value = emptyList() }
        compose.onNodeWithText(total).assertIsDisplayed()
    }

    @Test fun localSummaryNeverRequestsLockedCoversOrAnnouncesTheirTime() {
        val activity = compose.activity
        val locked = PrivateAccessState(isEnabled = true)
        val grants = MutableStateFlow(locked)
        val facts = MutableStateFlow<List<PrivateRecordSource>?>(null)
        val access = object : PrivateAccessGateway by GlobalContext.get().get<PrivateAccessGateway>() {
            override val settings = MutableStateFlow(PrivateAccessSettings(enabled = true))
            override val state = grants
        }
        val content = object : PrivateContentGateway by GlobalContext.get().get<PrivateContentGateway>() {
            override fun flowPrivateRecordSources(names: Set<String>?) = facts.filterNotNull()
        }
        val isolated = koinApplication { modules(module {
            single<PrivateAccessGateway> { access }
            single<PrivateContentGateway> { content }
        }) }
        val secret = ReadRecord(bookName = "Local private cover", bookAuthor = "Local writer", readTime = 7_200_000)
        val public = ReadRecord(bookName = "Local public cover", bookAuthor = "Other", readTime = 420_000)
        val privateSource = PrivateRecordSource("Local\u3000 private cover", secret.bookAuthor, "book://hidden-local", 4L)
        val date = LocalDate.of(2025, 3, 12)
        val selectedDate = mutableStateOf<LocalDate?>(null)
        val requested = mutableListOf<String>()
        val details = listOf(secret, public).map {
            ReadRecordDetail(bookName = it.bookName, bookAuthor = it.bookAuthor, date = date.toString(), readTime = it.readTime)
        }
        val total = secret.readTime + public.readTime
        val title = activity.getString(R.string.read_record_total_achievement)
        val dateTitle = activity.getString(R.string.read_record_date_overview, date.monthValue, date.dayOfMonth)
        fun description(title: String, count: Int, duration: Long) =
            activity.getString(R.string.a11y_reading_summary_card, title, count, formatDuring(duration))
        fun save(name: String) {
            File(activity.cacheDir, "local-summary-$name.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.setContent {
            KoinIsolatedContext(isolated) { AppTheme(AppUiConfiguration()) {
                Column {
                    Text(activity.getString(R.string.read_record_overview))
                    SummarySection(ReadRecordUiState(totalReadTime = total, latestRecords = persistentListOf(secret, public),
                        groupedRecords = persistentMapOf(date.toString() to persistentListOf(details[0], details[1])),
                        selectedDate = selectedDate.value), { name, _ -> requested.add(name); null }, {})
                }
            } }
        }
        compose.onNodeWithText(activity.getString(R.string.read_record_overview)).assertIsDisplayed()
        compose.onNodeWithContentDescription(description(title, 2, total)).assertDoesNotExist()
        compose.runOnIdle { assertTrue(requested.isEmpty()) }
        save("pending")
        compose.runOnIdle { facts.value = listOf(privateSource) }
        compose.onNodeWithContentDescription(description(title, 1, public.readTime)).assertIsDisplayed()
        compose.runOnIdle { assertTrue(public.bookName in requested); assertFalse(secret.bookName in requested) }
        save("locked")
        compose.runOnIdle { grants.value = locked.copy(grantedBookUrls = setOf(privateSource.bookUrl)) }
        compose.onNodeWithContentDescription(description(title, 2, total)).assertIsDisplayed()
        compose.runOnIdle { assertTrue(secret.bookName in requested) }
        save("granted")
        compose.runOnIdle { grants.value = locked; requested.clear(); selectedDate.value = date }
        compose.onNodeWithContentDescription(description(dateTitle, 1, public.readTime)).assertIsDisplayed()
        compose.onNodeWithContentDescription(description(dateTitle, 2, total)).assertDoesNotExist()
        compose.runOnIdle { assertFalse(secret.bookName in requested) }
    }
}
