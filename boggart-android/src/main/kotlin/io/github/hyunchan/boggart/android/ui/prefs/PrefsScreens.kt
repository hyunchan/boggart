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
import androidx.compose.foundation.text.KeyboardOptions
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

/** SharedPreferences 파일 목록 화면. 화면이 보일 때마다 다시 읽는다. */
@Composable
internal fun PrefsListScreen(
    onBack: () -> Unit,
    onOpenFile: (String) -> Unit,
    viewModel: PrefsListViewModel = storeViewModel(::PrefsListViewModel),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    CollectEffects(viewModel.effects, snackbar)
    LifecycleResumeEffect(viewModel) {
        viewModel.onIntent(PrefsListIntent.Refresh)
        onPauseOrDispose {}
    }
    PrefsListContent(
        state,
        snackbar = snackbar,
        onBack = onBack,
        onOpenFile = onOpenFile,
        onRestoreAll = { viewModel.onIntent(PrefsListIntent.RestoreAll) },
    )
}

@Composable
internal fun PrefsListContent(
    state: PrefsListState,
    onBack: () -> Unit,
    onOpenFile: (String) -> Unit,
    onRestoreAll: () -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmRestore by remember { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                title = { Text(stringResource(R.string.boggart_prefs_title)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (state.changedCount > 0) {
                Notice(
                    pluralStringResource(R.plurals.boggart_prefs_changed_banner, state.changedCount, state.changedCount),
                    action = stringResource(R.string.boggart_prefs_restore_all) to { confirmRestore = true },
                )
            }
            if (!state.loading && state.files.isEmpty()) {
                EmptyMessage(stringResource(R.string.boggart_prefs_empty))
                return@Column
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.files, key = { it.name }) { file ->
                    FileRow(file, onClick = { onOpenFile(file.name) })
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
            text = { Text(pluralStringResource(R.plurals.boggart_prefs_restore_all_message, state.changedCount, state.changedCount)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    onRestoreAll()
                }) { Text(stringResource(R.string.boggart_ok)) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text(stringResource(R.string.boggart_cancel)) } },
        )
    }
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
    name: String,
    onBack: () -> Unit,
    viewModel: PrefsFileViewModel = storeViewModel { PrefsFileViewModel(name, it) },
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
                    if (!state.encrypted) FileMenu(canClear = presentCount > 0, onAdd = { adding = true }, onClear = { confirmClear = true })
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (state.encrypted) Notice(stringResource(R.string.boggart_prefs_encrypted_notice))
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
}

@Composable
private fun FileMenu(canClear: Boolean, onAdd: () -> Unit, onClear: () -> Unit) {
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
                PrefValueInput(value, text, parsed, onText = { text = it })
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
            TextButton(onClick = { (parsed as? PrefInputs.Result.Ok)?.let { onSave(it.value) } }, enabled = parsed is PrefInputs.Result.Ok) {
                Text(stringResource(R.string.boggart_save))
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
private fun PrefAddDialog(existing: List<String>, onAdd: (String, PrefValue) -> Unit, onDismiss: () -> Unit) {
    var key by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(PrefValue.TYPE_NAMES.first()) }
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
                ChoiceRow(PrefValue.TYPE_NAMES, type, label = { it }, onSelect = {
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
                is PrefValue.FloatValue -> KeyboardType.Decimal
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

private val PrefValue.isNumber: Boolean get() = this is PrefValue.IntValue || this is PrefValue.LongValue || this is PrefValue.FloatValue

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
private fun Notice(text: String, action: Pair<String, () -> Unit>? = null) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(start = 16.dp, end = if (action == null) 16.dp else 4.dp, top = 2.dp, bottom = 2.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.weight(1f).padding(vertical = 8.dp),
        )
        action?.let { (label, onClick) -> TextButton(onClick = onClick) { Text(label) } }
    }
}

@Composable
private fun EmptyMessage(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 48.dp),
    )
}
