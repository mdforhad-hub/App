package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.model.MatrixUiState
import com.example.model.NetworkTransport
import com.example.model.SlotItem
import com.example.model.ViewportPreset
import com.example.network.Socks5ProxyManager
import com.example.ui.components.MatrixSlotCard
import com.example.ui.components.PresetSelectorBox
import com.example.ui.components.SlotWebView
import com.example.ui.components.Socks5ProxyDialog
import com.example.ui.components.StatusPill
import com.example.ui.components.TerminalConsolePanel
import com.example.ui.components.TerminalInputBox
import com.example.viewmodel.MatrixViewModel

@Composable
fun MatrixDashboardScreen(
    viewModel: MatrixViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val proxyFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importProxiesFromUri(uri)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .statusBarsPadding()
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.top_bar_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        bottomBar = {
            TerminalConsolePanel(
                logs = state.logs,
                isExpanded = state.isConsoleExpanded,
                onToggleExpanded = viewModel::toggleConsoleExpanded,
                onClearLogs = viewModel::clearLogs,
                modifier = Modifier.navigationBarsPadding()
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            val gridColumns = if (maxWidth >= 720.dp) 3 else 2

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 1040.dp)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryStatusStrip(state = state)

                ControlMatrixPanel(
                    state = state,
                    onPresetSelected = viewModel::onPresetSelected,
                    onUrlChanged = viewModel::onUrlChanged,
                    onClearUrl = viewModel::clearUrl,
                    onReloadSecChanged = viewModel::onReloadSecondsChanged,
                    onRotateSecChanged = viewModel::onRotateSecondsChanged,
                    onTabCountChanged = viewModel::onTabCountChanged,
                    onApplyTabs = viewModel::applyTabCount,
                    onToggleRun = viewModel::toggleRun,
                    onOpenProxyManager = viewModel::openProxyDialog,
                    onUploadProxyFile = {
                        proxyFilePicker.launch(arrayOf("text/plain", "text/*"))
                    }
                )

                LazyVerticalGrid(
                    columns = GridCells.Fixed(gridColumns),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("slot_grid"),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(state.slots, key = { it.id }) { slot ->
                        MatrixSlotCard(
                            slot = slot,
                            deviceModel = state.deviceModel,
                            onActivateOrInspect = { id ->
                                if (slot.isActive) {
                                    viewModel.openFullscreenSlot(id)
                                } else {
                                    viewModel.reloadSingleSlot(id)
                                }
                            },
                            onReload = viewModel::reloadSingleSlot,
                            onClose = viewModel::closeSlot,
                            onProgress = viewModel::onSlotProgress,
                            onPageStarted = viewModel::onSlotPageStarted,
                            onError = viewModel::onSlotError
                        )
                    }
                }
            }
        }
    }

    if (state.showProxyDialog) {
        Socks5ProxyDialog(
            draftText = state.proxyDraftText,
            activeProxies = state.proxies,
            activeProxyIndex = state.activeProxyIndex,
            onDraftChange = viewModel::onProxyDraftChanged,
            onUploadFileClick = {
                proxyFilePicker.launch(arrayOf("text/plain", "text/*"))
            },
            onSave = viewModel::saveProxyDraft,
            onClear = viewModel::clearProxyPool,
            onDismiss = viewModel::closeProxyDialog
        )
    }

    val fullscreenSlot = state.fullscreenSlotId?.let { id ->
        state.slots.find { it.id == id }
    }
    if (fullscreenSlot != null) {
        FullscreenSlotDialog(
            slot = fullscreenSlot,
            onReload = { viewModel.reloadSingleSlot(fullscreenSlot.id) },
            onDismiss = viewModel::closeFullscreenSlot,
            onProgress = { p, title -> viewModel.onSlotProgress(fullscreenSlot.id, p, title) },
            onPageStarted = { viewModel.onSlotPageStarted(fullscreenSlot.id) },
            onError = { msg -> viewModel.onSlotError(fullscreenSlot.id, msg) }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TelemetryStatusStrip(state: MatrixUiState) {
    val proxyStatusText = if (state.proxies.isEmpty()) {
        "Direct"
    } else {
        "#${(state.activeProxyIndex + 1).coerceAtLeast(1)}/${state.proxies.size}"
    }

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        StatusPill(
            prefix = stringResource(R.string.status_prefix_net),
            value = state.networkTransport.label,
            highlightError = state.networkTransport == NetworkTransport.OFFLINE
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_dev),
            value = state.deviceModel
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_os),
            value = state.osVersion
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_loc),
            value = state.localeTag
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_tabs),
            value = state.slots.size.toString()
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_ip),
            value = state.ipGeoInfo.ip,
            highlightError = state.ipGeoInfo.isError
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_country),
            value = state.ipGeoInfo.country
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_city),
            value = state.ipGeoInfo.city
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_fmt),
            value = state.activeDeviceFormat.displayName
        )
        StatusPill(
            prefix = stringResource(R.string.status_prefix_proxy),
            value = proxyStatusText
        )
    }
}

@Composable
private fun ControlMatrixPanel(
    state: MatrixUiState,
    onPresetSelected: (ViewportPreset) -> Unit,
    onUrlChanged: (String) -> Unit,
    onClearUrl: () -> Unit,
    onReloadSecChanged: (String) -> Unit,
    onRotateSecChanged: (String) -> Unit,
    onTabCountChanged: (String) -> Unit,
    onApplyTabs: () -> Unit,
    onToggleRun: () -> Unit,
    onOpenProxyManager: () -> Unit,
    onUploadProxyFile: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.background,
        shape = MaterialTheme.shapes.small,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PresetSelectorBox(
                    label = stringResource(R.string.label_mode),
                    icon = Icons.Filled.Dashboard,
                    selectedPreset = state.activePreset,
                    onPresetSelected = onPresetSelected,
                    modifier = Modifier.weight(1f)
                )

                TerminalInputBox(
                    label = stringResource(R.string.label_web_url),
                    icon = Icons.Filled.Link,
                    value = state.urlInput,
                    onValueChange = onUrlChanged,
                    placeholder = stringResource(R.string.placeholder_web_url),
                    testTag = "url_input",
                    keyboardType = KeyboardType.Uri,
                    showClear = true,
                    onClear = onClearUrl,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TerminalInputBox(
                    label = stringResource(R.string.label_reload_sec),
                    icon = Icons.Filled.Timer,
                    value = state.reloadSecondsInput,
                    onValueChange = onReloadSecChanged,
                    placeholder = "15",
                    testTag = "reload_input",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f)
                )

                TerminalInputBox(
                    label = stringResource(R.string.label_rotate_sec),
                    icon = Icons.Filled.Sync,
                    value = state.rotateSecondsInput,
                    onValueChange = onRotateSecChanged,
                    placeholder = "15",
                    testTag = "rotate_input",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                TerminalInputBox(
                    label = stringResource(R.string.label_tabs),
                    icon = Icons.Filled.GridView,
                    value = state.tabCountInput,
                    onValueChange = onTabCountChanged,
                    placeholder = "6",
                    testTag = "tabs_input",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.weight(2f)
                )

                Button(
                    onClick = onApplyTabs,
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("apply_tabs_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = stringResource(R.string.cd_apply_tabs),
                        modifier = Modifier.size(22.dp)
                    )
                }

                OutlinedButton(
                    onClick = onToggleRun,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (state.isRunning) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.outline
                        }
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = if (state.isRunning) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        }
                    ),
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("toggle_run_button")
                ) {
                    Icon(
                        imageVector = if (state.isRunning) {
                            Icons.Filled.Stop
                        } else {
                            Icons.Filled.PlayArrow
                        },
                        contentDescription = stringResource(
                            if (state.isRunning) R.string.cd_stop_matrix else R.string.cd_start_matrix
                        ),
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // Dedicated SOCKS5 Proxy Pool slot (1..100 proxies)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.VpnLock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.label_socks5_pool),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val activeLabel = if (state.proxies.isEmpty()) {
                        "0/${Socks5ProxyManager.MAX_PROXIES} (Direct)"
                    } else {
                        val current = state.proxies.getOrNull(state.activeProxyIndex)
                        "${state.proxies.size}/${Socks5ProxyManager.MAX_PROXIES} • ${current?.displayEndpoint ?: ""}"
                    }
                    Text(
                        text = activeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onOpenProxyManager,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("socks5_paste_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.EditNote,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.btn_paste_proxies),
                        style = MaterialTheme.typography.labelSmall
                    )
                }

                Button(
                    onClick = onUploadProxyFile,
                    shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("socks5_upload_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.UploadFile,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.btn_upload_proxies),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

@Composable
private fun FullscreenSlotDialog(
    slot: SlotItem,
    onReload: () -> Unit,
    onDismiss: () -> Unit,
    onProgress: (Int, String?) -> Unit,
    onPageStarted: () -> Unit,
    onError: (String) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler(onBack = onDismiss)

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp)
                .border(1.dp, MaterialTheme.colorScheme.outline, MaterialTheme.shapes.small),
            color = MaterialTheme.colorScheme.background,
            shape = MaterialTheme.shapes.small
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "# Slot ${slot.id} · ${slot.deviceFormat.displayName}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onReload,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.cd_reload_slot),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close_fullscreen),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }

                if (slot.isLoading) {
                    LinearProgressIndicator(
                        progress = { (slot.progress.coerceIn(5, 100)) / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primaryContainer
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    SlotWebView(
                        url = slot.url,
                        viewportMode = slot.viewportMode,
                        deviceFormat = slot.deviceFormat,
                        reloadVersion = slot.reloadVersion,
                        onProgress = onProgress,
                        onPageStarted = onPageStarted,
                        onError = onError,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}
