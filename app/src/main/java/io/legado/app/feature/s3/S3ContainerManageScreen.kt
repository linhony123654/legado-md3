package io.legado.app.feature.s3

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.domain.model.settings.S3Container
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.AppScaffold
import io.legado.app.ui.widget.components.AppTextField
import io.legado.app.ui.widget.components.alert.AppAlertDialog
import io.legado.app.ui.widget.components.button.PrimaryButton
import io.legado.app.ui.widget.components.card.NormalCard
import io.legado.app.ui.widget.components.menuItem.RoundDropdownMenu
import io.legado.app.ui.widget.components.menuItem.RoundDropdownMenuItem
import io.legado.app.ui.widget.components.progressIndicator.AppLinearProgressIndicator
import io.legado.app.ui.widget.components.settingItem.SwitchSettingItem
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.ui.widget.components.topbar.GlassTopAppBar
import io.legado.app.ui.widget.components.topbar.TopBarNavigationButton
import org.koin.androidx.compose.koinViewModel
import java.text.NumberFormat

@Composable
internal fun S3ContainerManageRouteScreen(
    onBack: () -> Unit,
    viewModel: S3ContainerManageViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources by rememberUpdatedState(LocalResources.current)
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            snackbar.showSnackbar(
                effect.detail?.let { resources.getString(effect.message, it) }
                    ?: resources.getString(effect.message),
            )
        }
    }
    S3ContainerManageScreen(state, viewModel::onIntent, onBack, snackbar)
}

@Composable
private fun S3ContainerManageScreen(
    state: S3ManageState,
    onIntent: (S3ManageIntent) -> Unit,
    onBack: () -> Unit,
    snackbar: SnackbarHostState,
) {
    AppScaffold(
        topBar = {
            GlassTopAppBar(
                title = stringResource(R.string.s3_container_manage),
                navigationIcon = { TopBarNavigationButton(onClick = onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { insets ->
        Box(
            Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                AppText(
                    stringResource(R.string.s3_container_manage_summary),
                    style = LegadoTheme.typography.bodySmall,
                    color = LegadoTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
                )
                if (state.isWorking) AppLinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.containers, key = { it.id }) { item ->
                        S3ContainerCard(
                            item, item.id == state.defaultId, item.id == state.cacheId, !state.isWorking, onIntent,
                        )
                    }
                }
                PrimaryButton(
                    onClick = { onIntent(S3ManageIntent.OpenEditor()) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp).heightIn(min = 48.dp),
                    enabled = !state.isWorking,
                    text = stringResource(R.string.s3_container_add),
                )
            }
        }
    }
    state.draft?.let { S3Editor(it, state.isWorking, onIntent) }
    state.pendingDelete?.let { item ->
        AppAlertDialog(
            show = true,
            onDismissRequest = { onIntent(S3ManageIntent.Dismiss) },
            title = stringResource(R.string.s3_container_delete),
            text = stringResource(R.string.s3_delete_confirmation, item.displayName),
            confirmText = stringResource(R.string.delete),
            onConfirm = { onIntent(S3ManageIntent.Delete) },
            dismissText = stringResource(R.string.cancel),
            onDismiss = { onIntent(S3ManageIntent.Dismiss) },
        )
    }
}

@Composable
private fun S3ContainerCard(
    item: S3Container,
    isDefault: Boolean,
    isCache: Boolean,
    actionsEnabled: Boolean,
    onIntent: (S3ManageIntent) -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    NormalCard(
        onClick = if (actionsEnabled) ({ onIntent(S3ManageIntent.OpenEditor(item.id)) }) else null,
        cornerRadius = 16.dp,
        containerColor = LegadoTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val name = if (isDefault) stringResource(R.string.s3_default_name, item.displayName) else item.displayName
                AppText(name, style = LegadoTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val location = listOf(item.bucket, item.prefix).filter(String::isNotBlank).joinToString("/")
                val used = formatStorage(item.usedBytes)
                val capacityText = if (item.capacityBytes == 0L) stringResource(R.string.s3_capacity_unlimited, used) else {
                    stringResource(
                        R.string.s3_capacity_line,
                        formatStorage(item.capacityBytes),
                        used,
                        formatStorage((item.capacityBytes - item.usedBytes).coerceAtLeast(0)),
                        stringResource(if (item.isFull) R.string.yes else R.string.no),
                    )
                }
                val stateText = stringResource(if (item.enabled) R.string.s3_enabled else R.string.s3_disabled)
                val detailColor = LegadoTheme.colorScheme.onSurfaceVariant
                AppText(location, style = LegadoTheme.typography.bodySmall, color = detailColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                AppText(capacityText, style = LegadoTheme.typography.bodySmall, color = detailColor)
                AppText(
                    if (isCache) stringResource(R.string.s3_cache_state, stateText) else stateText,
                    style = LegadoTheme.typography.bodySmall,
                    color = detailColor,
                )
            }
            Box {
                IconButton(onClick = { showMenu = true }, enabled = actionsEnabled) {
                    Icon(Icons.Filled.MoreVert, stringResource(R.string.s3_container_actions, item.displayName))
                }
                RoundDropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) { dismiss ->
                    val menuActions = listOf(
                        R.string.s3_container_edit to S3ManageIntent.OpenEditor(item.id),
                        R.string.s3_test_connection to S3ManageIntent.Test(item.id),
                        R.string.s3_refresh_capacity to S3ManageIntent.RefreshUsage(item.id),
                    ) + (if (item.enabled) listOf(
                        R.string.s3_set_default to S3ManageIntent.SetDefault(item.id),
                        if (isCache) R.string.s3_use_default_cache to S3ManageIntent.SetCache(null)
                        else R.string.s3_use_for_cache to S3ManageIntent.SetCache(item.id),
                    ) else emptyList()) + listOf(
                        (if (item.enabled) R.string.s3_disable else R.string.s3_enable) to
                            S3ManageIntent.SetEnabled(item.id, !item.enabled),
                        R.string.s3_container_delete to S3ManageIntent.AskToDelete(item.id),
                    )
                    menuActions.forEach { (label, intent) ->
                        RoundDropdownMenuItem(
                            text = stringResource(label),
                            color = if (label == R.string.s3_container_delete) LegadoTheme.colorScheme.error else androidx.compose.ui.graphics.Color.Unspecified,
                            onClick = {
                                dismiss()
                                onIntent(intent)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun S3Editor(draft: S3ContainerDraft, working: Boolean, onIntent: (S3ManageIntent) -> Unit) {
    val container = draft.container
    fun edit(update: S3Container.() -> S3Container) =
        onIntent(S3ManageIntent.Edit(draft.copy(container = container.update())))

    AppAlertDialog(
        show = true,
        onDismissRequest = { onIntent(S3ManageIntent.Dismiss) },
        title = stringResource(if (container.id.isBlank()) R.string.s3_container_add else R.string.s3_container_edit),
        content = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                S3Field(R.string.s3_container_name, container.name) { value -> edit { copy(name = value) } }
                S3Field(R.string.s3_endpoint, container.endpoint, KeyboardType.Uri) { value -> edit { copy(endpoint = value) } }
                S3Field(R.string.s3_bucket, container.bucket) { value -> edit { copy(bucket = value) } }
                S3Field(R.string.s3_access_key, container.accessKey) { value -> edit { copy(accessKey = value) } }
                S3Field(R.string.s3_secret_key, container.secretKey, KeyboardType.Password) { value -> edit { copy(secretKey = value) } }
                S3Field(R.string.s3_capacity_gb, draft.capacity, KeyboardType.Decimal) {
                    onIntent(S3ManageIntent.Edit(draft.copy(capacity = it)))
                }
                S3Field(R.string.s3_prefix, container.prefix) { value -> edit { copy(prefix = value) } }
                S3Field(R.string.s3_region, container.region) { value -> edit { copy(region = value) } }
                S3Field(R.string.s3_session_token, container.sessionToken.orEmpty(), KeyboardType.Password) {
                    value -> edit { copy(sessionToken = value) }
                }
                SwitchSettingItem(
                    title = stringResource(R.string.s3_enabled),
                    checked = container.enabled,
                    onCheckedChange = { value -> edit { copy(enabled = value) } },
                )
                SwitchSettingItem(
                    title = stringResource(R.string.s3_path_style),
                    checked = container.pathStyle,
                    onCheckedChange = { value -> edit { copy(pathStyle = value) } },
                )
                draft.error?.let {
                    AppText(
                        stringResource(R.string.s3_action_failed, it),
                        style = LegadoTheme.typography.bodySmall,
                        color = LegadoTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmText = stringResource(R.string.save),
        confirmEnabled = !working && container.endpoint.isNotBlank() &&
            (container.bucket.isNotBlank() || runCatching {
                io.legado.app.lib.cloud.S3Config.parseAddress(
                    container.endpoint, container.bucket, container.region, container.pathStyle,
                )
            }.isSuccess) &&
            container.accessKey.isNotBlank() && container.secretKey.isNotBlank(),
        onConfirm = { onIntent(S3ManageIntent.Save) },
        dismissText = stringResource(R.string.cancel),
        onDismiss = { onIntent(S3ManageIntent.Dismiss) },
    )
}

@Composable
private fun S3Field(
    label: Int,
    value: String,
    input: KeyboardType = KeyboardType.Text,
    onValueChange: (String) -> Unit,
) {
    AppTextField(
        value = value,
        onValueChange = onValueChange,
        label = stringResource(label),
        modifier = Modifier.fillMaxWidth(),
        backgroundColor = LegadoTheme.colorScheme.surface,
        keyboardOptions = KeyboardOptions(keyboardType = input),
        visualTransformation = if (input == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None,
        singleLine = true,
    )
}

private val S3Container.displayName: String get() = name.ifBlank { bucket }

private fun formatStorage(bytes: Long): String {
    val gb = bytes >= 1024 * S3Container.BYTES_PER_MB
    val divisor = if (gb) 1024.0 * S3Container.BYTES_PER_MB else S3Container.BYTES_PER_MB.toDouble()
    val amount = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(bytes / divisor)
    return if (gb) "$amount GB" else "$amount MB"
}
