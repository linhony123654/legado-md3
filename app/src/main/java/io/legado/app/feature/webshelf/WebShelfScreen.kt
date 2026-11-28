package io.legado.app.feature.webshelf

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewModelScope
import io.legado.app.R
import io.legado.app.data.repository.WebReadingHistoryStatus
import io.legado.app.data.repository.WebShelfProblem
import io.legado.app.data.repository.WebShelfRepository
import io.legado.app.data.repository.WebShelfStatus
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.button.PrimaryButton
import io.legado.app.ui.widget.components.button.SecondaryButton
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import java.text.DateFormat
import java.util.Date

@Stable
internal data class WebShelfUiState(val status: WebShelfStatus = WebShelfStatus(), val working: Boolean = false)

internal sealed interface WebShelfIntent {
    data class Connect(val address: String, val token: String) : WebShelfIntent
    data object Sync : WebShelfIntent
    data object Disconnect : WebShelfIntent
}

internal class WebShelfViewModel(private val repository: WebShelfRepository) : ViewModel() {
    private val working = MutableStateFlow(false)
    val state = combine(repository.status, working, ::WebShelfUiState)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WebShelfUiState(repository.status.value))

    fun onIntent(intent: WebShelfIntent) {
        if (working.value) return
        working.value = true
        viewModelScope.launch {
            try {
                when (intent) {
                    is WebShelfIntent.Connect -> repository.connect(intent.address, intent.token)
                    WebShelfIntent.Sync -> repository.sync()
                    WebShelfIntent.Disconnect -> repository.disconnect()
                }
            } finally {
                working.value = false
            }
        }
    }
}

@Composable
internal fun WebShelfRoute(
    onBack: () -> Unit,
    viewModel: WebShelfViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    WebShelfScreen(state, viewModel::onIntent, dropUnlessResumed(block = onBack))
}

@Composable
private fun WebShelfScreen(state: WebShelfUiState, onIntent: (WebShelfIntent) -> Unit, onBack: () -> Unit) {
    val status = state.status
    val address = status.address
    var draftAddress by remember(address) { mutableStateOf(address.orEmpty()) }
    var token by remember(address) { mutableStateOf("") }
    val busy = state.working || status.syncing
    AppScaffold(topBar = {
        GlassTopAppBar(
            title = stringResource(R.string.web_shelf_title),
            navigationIcon = { TopBarNavigationButton(onClick = onBack) },
        )
    }) { insets ->
        Box(
            Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AppText(stringResource(R.string.web_shelf_summary), style = LegadoTheme.typography.bodyLarge)
                if (address == null) {
                    AppTextField(
                        value = draftAddress,
                        onValueChange = { draftAddress = it },
                        label = stringResource(R.string.web_shelf_address),
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        enabled = !busy,
                        singleLine = true,
                    )
                    AppTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = stringResource(R.string.web_shelf_token),
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                        enabled = !busy,
                        singleLine = true,
                    )
                    PrimaryButton(
                        text = stringResource(R.string.web_shelf_connect),
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && draftAddress.isNotBlank() && token.isNotBlank(),
                        onClick = { onIntent(WebShelfIntent.Connect(draftAddress, token)) },
                    )
                } else {
                    AppText(address, style = LegadoTheme.typography.titleMedium)
                    if (status.completedAt != 0L) {
                        val time = remember(status.completedAt) { DateFormat.getDateTimeInstance().format(Date(status.completedAt)) }
                        AppText(stringResource(R.string.web_shelf_last_sync, time))
                    }
                    PrimaryButton(
                        text = stringResource(R.string.web_shelf_sync_now),
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.working,
                        onClick = { onIntent(WebShelfIntent.Sync) },
                    )
                    SecondaryButton(
                        text = stringResource(R.string.web_shelf_disconnect),
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !state.working,
                        onClick = { onIntent(WebShelfIntent.Disconnect) },
                    )
                }
                if (busy) AppText(stringResource(R.string.web_shelf_syncing))
                status.problem?.let { problem ->
                    AppText(
                        text = stringResource(when (problem) {
                            WebShelfProblem.InvalidConnection -> R.string.web_shelf_invalid
                            WebShelfProblem.Unauthorized -> R.string.web_shelf_unauthorized
                            WebShelfProblem.Unreachable -> R.string.web_shelf_unreachable
                            WebShelfProblem.ServerReset -> R.string.web_shelf_server_reset
                            WebShelfProblem.Conflict -> R.string.web_shelf_conflict
                        }),
                        color = LegadoTheme.colorScheme.onSurfaceVariant,
                    )
                }
                status.marks?.let { marks ->
                    val message = when {
                        marks.failed -> stringResource(R.string.web_shelf_marks_failed)
                        marks.conflicts > 0 -> stringResource(R.string.web_shelf_marks_conflicts, marks.conflicts)
                        else -> stringResource(R.string.web_shelf_marks_synced)
                    }
                    AppText(message, color = LegadoTheme.colorScheme.onSurfaceVariant)
                }
                status.history?.let { history ->
                    AppText(stringResource(when (history) {
                        WebReadingHistoryStatus.Uploading -> R.string.web_shelf_history_uploading
                        WebReadingHistoryStatus.Current -> R.string.web_shelf_history_current
                        WebReadingHistoryStatus.Failed -> R.string.web_shelf_history_failed
                    }), color = LegadoTheme.colorScheme.onSurfaceVariant)
                }
                AppText(stringResource(R.string.web_shelf_progress_summary), color = LegadoTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
