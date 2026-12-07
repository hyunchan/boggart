@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.hyunchan.boggart.android.ui.prefs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hyunchan.boggart.android.R
import io.github.hyunchan.boggart.android.ui.calldetail.ValuePill
import io.github.hyunchan.boggart.android.ui.common.BackButton
import io.github.hyunchan.boggart.android.ui.common.ChoiceRow
import io.github.hyunchan.boggart.android.ui.common.CollectEffects
import io.github.hyunchan.boggart.android.ui.common.PrefInputError
import io.github.hyunchan.boggart.android.ui.common.PrefInputs
import io.github.hyunchan.boggart.android.ui.common.PrefKeyError
import io.github.hyunchan.boggart.android.ui.common.storeViewModel
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageKind
import io.github.hyunchan.boggart.control.StoragePreset
import io.github.hyunchan.boggart.control.StoragePresetValue

/** 홈의 저장소 탭. 저장 방식별 섹션에 파일을 나열한다. 탭이 보일 때와 화면에 돌아올 때마다 다시 읽는다. */
@Composable
internal fun StorageScreen(
    onOpenFile: (kind: String, name: String) -> Unit,
    onOpenDatabase: (name: String) -> Unit,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
    viewModel: StorageViewModel = storeViewModel(::StorageViewModel),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectEffects(viewModel.effects, snackbar)
    // 탭을 고르면 이 composable이 새로 들어오며 바로 한 번 불린다.
    LifecycleResumeEffect(viewModel) {
        viewModel.onIntent(StorageIntent.Refresh)
        onPauseOrDispose {}
    }
    StorageContent(
        state,
        onOpenFile = onOpenFile,
        onOpenDatabase = onOpenDatabase,
        onRestoreAll = { viewModel.onIntent(StorageIntent.RestoreAll) },
        onRestartApp = { viewModel.onIntent(StorageIntent.RestartApp) },
        onOpenPreset = { viewModel.onIntent(StorageIntent.OpenPreset(it)) },
        onDismissPreset = { viewModel.onIntent(StorageIntent.DismissPreset) },
        onApplyPreset = { restart -> viewModel.onIntent(StorageIntent.ApplyPreset(restart)) },
        modifier = modifier,
    )
}

/**
 * 저장소 탭의 모양. 툴바는 홈이 그린다. 바뀐 값 띠와 모두 되돌리기는 저장 방식과 무관하게 하나다.
 * 섹션 제목은 개발자가 저장 방식을 알아보도록 기술 이름을 그대로 쓴다.
 */
@Composable
internal fun StorageContent(
    state: StorageState,
    onOpenFile: (kind: String, name: String) -> Unit,
    onOpenDatabase: (name: String) -> Unit,
    onRestoreAll: () -> Unit,
    onRestartApp: () -> Unit,
    onOpenPreset: (StoragePreset) -> Unit,
    onDismissPreset: () -> Unit,
    onApplyPreset: (restart: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmRestore by remember { mutableStateOf(false) }
    var confirmRestart by remember { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxSize()) {
        if (state.changedCount > 0 || state.changedDatabases > 0) {
            // 바꾼 값을 앱이 시작할 때만 읽으면 다시 시작해야 보이므로, 띠의 ⋮에 앱 다시 시작을 둔다.
            Notice(
                changedBanner(state.changedCount, state.changedDatabases),
                action = stringResource(R.string.boggart_prefs_restore_all) to { confirmRestore = true },
                menu = listOf(stringResource(R.string.boggart_restart_app) to { confirmRestart = true }),
            )
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            // 프리셋은 저장 방식을 넘나드는 묶음이라 저장 방식 섹션보다 위에 둔다. 파일이 없으면 섹션도 없다.
            if (state.presets.isNotEmpty() || state.presetsError != null) {
                item(key = "section:presets") { SectionHeader(stringResource(R.string.boggart_storage_presets)) }
                state.presetsError?.let { error ->
                    item(key = "presets:error") { Notice(stringResource(R.string.boggart_storage_presets_error, error)) }
                }
                items(state.presets, key = { "preset:${it.id}" }) { preset ->
                    PresetRow(preset, onClick = { onOpenPreset(preset) })
                    HorizontalDivider()
                }
            }
            state.sections.forEach { section ->
                item(key = "section:${section.kind}") { SectionHeader(kindLabel(section.kind)) }
                // DataStore는 등록한 것만 보이므로 비는 일은 SharedPreferences뿐이다.
                if (!state.loading && section.files.isEmpty()) {
                    item(key = "empty:${section.kind}") { EmptyMessage(stringResource(R.string.boggart_prefs_empty)) }
                }
                items(section.files, key = { "${section.kind}:${it.name}" }) { file ->
                    FileRow(file, onClick = { onOpenFile(section.kind, file.name) })
                    HorizontalDivider()
                }
            }
            // 데이터베이스는 등록한 것만 보이므로 등록이 없으면 섹션도 없다.
            if (state.databases.isNotEmpty()) {
                item(key = "section:databases") { SectionHeader(stringResource(R.string.boggart_db_section)) }
                items(state.databases, key = { "db:${it.name}" }) { database ->
                    DatabaseRowItem(database, onClick = { onOpenDatabase(database.name) })
                    HorizontalDivider()
                }
            }
        }
    }
    if (confirmRestore) {
        // 바꾼 값을 되돌리는 일은 임시 규칙 해제와 같은 "변조 해제"라 같은 제목(리디큘러스!)을 쓴다.
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text(stringResource(R.string.boggart_riddikulus)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.changedCount > 0) {
                        Text(pluralStringResource(R.plurals.boggart_prefs_restore_all_message, state.changedCount, state.changedCount))
                    }
                    if (state.changedDatabases > 0) {
                        Text(pluralStringResource(R.plurals.boggart_db_restore_all_message, state.changedDatabases, state.changedDatabases))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    onRestoreAll()
                }) { Text(stringResource(R.string.boggart_ok)) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text(stringResource(R.string.boggart_cancel)) } },
        )
    }
    if (confirmRestart) {
        RestartAppDialog(
            onConfirm = {
                confirmRestart = false
                onRestartApp()
            },
            onDismiss = { confirmRestart = false },
        )
    }
    state.confirming?.let { preset -> PresetDialog(preset, state.presetProblems, onApply = onApplyPreset, onDismiss = onDismissPreset) }
}

/** 띠 문구. 값과 데이터베이스 중 바뀐 것만 센다. */
@Composable
private fun changedBanner(values: Int, databases: Int): String = when {
    databases == 0 -> pluralStringResource(R.plurals.boggart_prefs_changed_banner, values, values)
    values == 0 -> pluralStringResource(R.plurals.boggart_db_changed_banner, databases, databases)
    else -> stringResource(
        R.string.boggart_storage_changed_both,
        pluralStringResource(R.plurals.boggart_preset_values, values, values),
        pluralStringResource(R.plurals.boggart_db_count, databases, databases),
    )
}

@Composable
private fun DatabaseRowItem(database: DatabaseRow, onClick: () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(database.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val muted = MaterialTheme.typography.labelMedium
            database.tableCount?.let {
                Text(pluralStringResource(R.plurals.boggart_db_tables, it, it), style = muted, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (database.changed) Text(stringResource(R.string.boggart_db_changed), style = muted, color = MaterialTheme.colorScheme.primary)
        }
        database.error?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun PresetRow(preset: StoragePreset, onClick: () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(preset.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val muted = MaterialTheme.typography.labelMedium
        preset.description?.let {
            Text(it, style = muted, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(
            pluralStringResource(R.plurals.boggart_preset_values, preset.values.size, preset.values.size),
            style = muted,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 프리셋 적용 확인. 무엇이 바뀌는지 줄마다 보여 준다. 시작할 때만 읽는 값이 흔해 "적용 후 다시 시작"을 함께 둔다.
 * 적용하지 못하면(아무것도 쓰지 않았다) [problems]를 보이고 닫지 않는다.
 */
@Composable
private fun PresetDialog(preset: StoragePreset, problems: List<String>, onApply: (restart: Boolean) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(preset.name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                preset.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(stringResource(R.string.boggart_preset_message), style = MaterialTheme.typography.bodyMedium)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    preset.values.forEach { value ->
                        Text(
                            presetLine(value),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (problems.isNotEmpty()) {
                    Text(stringResource(R.string.boggart_preset_problems), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
                Text(
                    stringResource(R.string.boggart_preset_restart_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onApply(true) }) { Text(stringResource(R.string.boggart_preset_apply_restart)) }
                TextButton(onClick = { onApply(false) }) { Text(stringResource(R.string.boggart_preset_apply)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.boggart_cancel)) } },
    )
}

@Composable
private fun presetLine(item: StoragePresetValue): String {
    val key = item.key ?: return stringResource(R.string.boggart_preset_clear, item.file)
    val value = item.value ?: return stringResource(R.string.boggart_preset_delete, item.file, key)
    return stringResource(R.string.boggart_preset_set, item.file, key, PrefInputs.preview(value))
}

/** 앱 다시 시작 확인. 메모리에만 있는 것(임시 규칙·캡처한 호출·모드·지연)이 사라지는 게 가장 큰 함정이라 꼭 적는다. */
@Composable
internal fun RestartAppDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.boggart_restart_title)) },
        text = { Text(stringResource(R.string.boggart_restart_message)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.boggart_restart_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.boggart_cancel)) } },
    )
}

@Composable
private fun FileRow(file: PrefsFileRow, onClick: () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val muted = MaterialTheme.typography.labelMedium
            Text(pluralStringResource(R.plurals.boggart_prefs_keys, file.keyCount, file.keyCount), style = muted, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (file.changedCount > 0) {
                Text(
                    pluralStringResource(R.plurals.boggart_prefs_changed_keys, file.changedCount, file.changedCount),
                    style = muted,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (file.encrypted) Text(stringResource(R.string.boggart_prefs_encrypted), style = muted, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** SharedPreferences 파일 하나. 줄을 누르면 값 편집, boolean은 스위치로 바로 바꾼다. */
@Composable
internal fun PrefsFileScreen(
    kind: String,
    name: String,
    onBack: () -> Unit,
    viewModel: PrefsFileViewModel = storeViewModel { PrefsFileViewModel(kind, name, it) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    CollectEffects(viewModel.effects, snackbar)
    LifecycleResumeEffect(viewModel) {
        viewModel.onIntent(PrefsFileIntent.Refresh)
        onPauseOrDispose {}
    }
    PrefsFileContent(
        state = state,
        snackbar = snackbar,
        onBack = onBack,
        onIntent = viewModel::onIntent,
    )
}

@Composable
internal fun PrefsFileContent(
    state: PrefsFileState,
    onBack: () -> Unit,
    onIntent: (PrefsFileIntent) -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var confirmRestart by rememberSaveable { mutableStateOf(false) }
    val presentCount = state.entries.count { it.value != null }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                title = { Text(state.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (!state.encrypted && !state.unavailable) {
                        FileMenu(
                            canClear = presentCount > 0,
                            onAdd = { adding = true },
                            onClear = { confirmClear = true },
                            onRestart = { confirmRestart = true },
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (state.encrypted) Notice(stringResource(R.string.boggart_prefs_encrypted_notice))
            if (state.unavailable) {
                Notice(stringResource(R.string.boggart_prefs_unavailable_notice))
                return@Column
            }
            if (!state.loading && state.entries.isEmpty()) {
                EmptyMessage(stringResource(R.string.boggart_prefs_file_empty))
                return@Column
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.entries, key = { it.key }) { entry ->
                    EntryRow(
                        entry,
                        editable = !state.encrypted,
                        onClick = { editing = entry.key },
                        onToggle = { onIntent(PrefsFileIntent.Save(entry.key, PrefValue.BooleanValue(it))) },
                        onRestore = { onIntent(PrefsFileIntent.Restore(entry.key)) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
    val entry = state.entries.firstOrNull { it.key == editing }
    if (entry != null && entry.value != null && !state.encrypted) {
        PrefEditDialog(
            entry = entry,
            value = entry.value,
            onSave = {
                onIntent(PrefsFileIntent.Save(entry.key, it))
                editing = null
            },
            onDelete = {
                onIntent(PrefsFileIntent.Delete(entry.key))
                editing = null
            },
            onRestore = {
                onIntent(PrefsFileIntent.Restore(entry.key))
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
    if (adding) {
        PrefAddDialog(
            types = StorageKind.writableTypes(state.kind),
            existing = state.entries.map { it.key },
            onAdd = { key, value ->
                onIntent(PrefsFileIntent.Add(key, value))
                adding = false
            },
            onDismiss = { adding = false },
        )
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.boggart_prefs_clear_file_title)) },
            text = { Text(pluralStringResource(R.plurals.boggart_prefs_clear_file_message, presentCount, presentCount, state.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onIntent(PrefsFileIntent.Clear)
                }) { Text(stringResource(R.string.boggart_prefs_clear_file), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.boggart_cancel)) } },
        )
    }
    if (confirmRestart) {
        RestartAppDialog(
            onConfirm = {
                confirmRestart = false
                onIntent(PrefsFileIntent.RestartApp)
            },
            onDismiss = { confirmRestart = false },
        )
    }
}

@Composable
private fun FileMenu(canClear: Boolean, onAdd: () -> Unit, onClear: () -> Unit, onRestart: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.boggart_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.boggart_prefs_add_key)) }, onClick = {
                open = false
                onAdd()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.boggart_prefs_clear_file)) }, enabled = canClear, onClick = {
                open = false
                onClear()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.boggart_restart_app)) }, onClick = {
                open = false
                onRestart()
            })
        }
    }
}

@Composable
private fun EntryRow(entry: PrefEntry, editable: Boolean, onClick: () -> Unit, onToggle: (Boolean) -> Unit, onRestore: () -> Unit) {
    val value = entry.value
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = editable && value != null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    entry.key,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                (value ?: entry.original)?.let {
                    Text(
                        it.typeName,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (value != null) {
                ValuePill(PrefInputs.preview(value), isChanged = entry.changed)
            } else {
                // Boggart가 지운 키. 원래 값이 있으니 되돌릴 수 있다.
                Text(
                    stringResource(R.string.boggart_prefs_deleted_row),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }
            if (entry.changed) OriginalLine(entry.original)
        }
        when {
            value is PrefValue.BooleanValue -> Switch(checked = value.value, onCheckedChange = onToggle, enabled = editable)
            value == null && editable -> TextButton(onClick = onRestore) { Text(stringResource(R.string.boggart_prefs_restore)) }
        }
    }
}

@Composable
private fun OriginalLine(original: PrefValue?) {
    Text(
        original?.let { stringResource(R.string.boggart_prefs_original, PrefInputs.preview(it)) }
            ?: stringResource(R.string.boggart_prefs_original_none),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 값 편집. 키의 타입은 바꾸지 않는다(앱이 다른 타입으로 읽으면 죽는다). */
@Composable
private fun PrefEditDialog(
    entry: PrefEntry,
    value: PrefValue,
    onSave: (PrefValue) -> Unit,
    onDelete: () -> Unit,
    onRestore: () -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable(entry.key) { mutableStateOf(PrefInputs.text(value)) }
    val parsed = PrefInputs.parse(value, text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.key, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TypeLabel(value.typeName)
                if (value is PrefValue.BytesValue) {
                    // 바이트를 화면에서 고칠 일은 드물고, 잘못 쓰면 앱이 바로 깨진다. 지우기와 되돌리기만 둔다.
                    Text(
                        pluralStringResource(R.plurals.boggart_prefs_bytes_readonly, value.value.size, value.value.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    PrefValueInput(value, text, parsed, onText = { text = it })
                }
                if (entry.changed) {
                    // 버튼 줄이 이미 셋이라 되돌리기는 원래 값 옆에 둔다.
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { OriginalLine(entry.original) }
                        TextButton(onClick = onRestore) { Text(stringResource(R.string.boggart_prefs_restore)) }
                    }
                }
            }
        },
        confirmButton = {
            if (value !is PrefValue.BytesValue) {
                TextButton(onClick = { (parsed as? PrefInputs.Result.Ok)?.let { onSave(it.value) } }, enabled = parsed is PrefInputs.Result.Ok) {
                    Text(stringResource(R.string.boggart_save))
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text(stringResource(R.string.boggart_prefs_delete_key), color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.boggart_cancel)) }
            }
        },
    )
}

/** 새 키. 이름, 타입, 값을 받는다. 이미 있는 키 이름은 받지 않는다. */
@Composable
private fun PrefAddDialog(types: List<String>, existing: List<String>, onAdd: (String, PrefValue) -> Unit, onDismiss: () -> Unit) {
    var key by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(types.first()) }
    var text by rememberSaveable { mutableStateOf("") }
    val like = PrefInputs.blank(type)
    val parsed = PrefInputs.parse(like, text)
    val keyError = PrefInputs.keyError(key, existing)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.boggart_prefs_add_key)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(stringResource(R.string.boggart_prefs_key)) },
                    singleLine = true,
                    // 처음부터 "비어 있음"을 빨갛게 보이면 시끄러워, 이미 있는 이름만 오류로 보인다.
                    isError = keyError == PrefKeyError.Exists,
                    supportingText = if (keyError == PrefKeyError.Exists) ({ Text(stringResource(R.string.boggart_prefs_error_key_exists)) }) else null,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
                ChoiceRow(types, type, label = { it }, onSelect = {
                    type = it
                    text = if (it == "boolean") "false" else ""
                })
                PrefValueInput(like, text, parsed, onText = { text = it })
            }
        },
        confirmButton = {
            TextButton(
                onClick = { (parsed as? PrefInputs.Result.Ok)?.let { onAdd(key, it.value) } },
                enabled = keyError == null && parsed is PrefInputs.Result.Ok,
            ) { Text(stringResource(R.string.boggart_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.boggart_cancel)) } },
    )
}

/** [like] 타입에 맞는 값 입력. boolean은 칩, 숫자는 숫자 키보드 한 줄, 문자열·stringSet은 여러 줄. */
@Composable
private fun PrefValueInput(like: PrefValue, text: String, parsed: PrefInputs.Result, onText: (String) -> Unit) {
    if (like is PrefValue.BooleanValue) {
        ChoiceRow(listOf(true, false), text.toBooleanStrictOrNull(), label = { it.toString() }, onSelect = { onText(it.toString()) })
        return
    }
    val error = (parsed as? PrefInputs.Result.Invalid)?.error
    OutlinedTextField(
        value = text,
        onValueChange = onText,
        label = { Text(stringResource(R.string.boggart_prefs_value)) },
        singleLine = like.isNumber,
        maxLines = if (like.isNumber) 1 else MAX_LINES,
        isError = error != null && text.isNotEmpty(),
        supportingText = when {
            error != null && text.isNotEmpty() -> ({ Text(error.message()) })
            like is PrefValue.StringSetValue -> ({ Text(stringResource(R.string.boggart_prefs_set_hint)) })
            else -> null
        },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(
            keyboardType = when (like) {
                is PrefValue.IntValue, is PrefValue.LongValue -> KeyboardType.Number
                is PrefValue.FloatValue, is PrefValue.DoubleValue -> KeyboardType.Decimal
                else -> KeyboardType.Text
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun TypeLabel(typeName: String) {
    Text(
        typeName,
        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val MAX_LINES = 8

@Composable
private fun kindLabel(kind: String): String = stringResource(
    when (kind) {
        StorageKind.DATA_STORE -> R.string.boggart_kind_data_store
        else -> R.string.boggart_prefs_title
    },
)

private val PrefValue.isNumber: Boolean
    get() = this is PrefValue.IntValue || this is PrefValue.LongValue || this is PrefValue.FloatValue || this is PrefValue.DoubleValue

@Composable
private fun PrefInputError.message(): String = stringResource(
    when (this) {
        PrefInputError.NotInt -> R.string.boggart_prefs_error_int
        PrefInputError.NotLong -> R.string.boggart_prefs_error_long
        PrefInputError.NotFloat -> R.string.boggart_prefs_error_float
    },
)

/** 목록 위 안내 띠. 모드 안내 띠와 같은 옅은 모래색을 쓴다. [action]이 있으면 오른쪽에 버튼을 둔다. */
@Composable
internal fun Notice(text: String, action: Pair<String, () -> Unit>? = null, menu: List<Pair<String, () -> Unit>> = emptyList()) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(start = 16.dp, end = if (action == null && menu.isEmpty()) 16.dp else 4.dp, top = 2.dp, bottom = 2.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        action?.let { (label, onClick) -> TextButton(onClick = onClick) { Text(label) } }
        if (menu.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.boggart_more), tint = MaterialTheme.colorScheme.onTertiaryContainer)
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    menu.forEach { (label, onClick) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            open = false
                            onClick()
                        })
                    }
                }
            }
        }
    }
}

@Composable
internal fun EmptyMessage(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 48.dp),
    )
}

/** 저장소 탭의 저장 방식 섹션 제목. 호출 목록의 엔드포인트 묶음 제목과 같은 모양이다. */
@Composable
internal fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    )
}
