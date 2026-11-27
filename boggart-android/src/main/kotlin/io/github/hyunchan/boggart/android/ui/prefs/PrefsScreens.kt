@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.hyunchan.boggart.android.ui.prefs

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
    PrefsListContent(state, snackbar = snackbar, onBack = onBack, onOpenFile = onOpenFile)
}

@Composable
internal fun PrefsListContent(
    state: PrefsListState,
    onBack: () -> Unit,
    onOpenFile: (String) -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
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
                Notice(pluralStringResource(R.plurals.boggart_prefs_changed_banner, state.changedCount, state.changedCount))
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
        onSave = { key, value -> viewModel.onIntent(PrefsFileIntent.Save(key, value)) },
        onDelete = { viewModel.onIntent(PrefsFileIntent.Delete(it)) },
    )
}

@Composable
internal fun PrefsFileContent(
    state: PrefsFileState,
    onBack: () -> Unit,
    onSave: (String, PrefValue) -> Unit,
    onDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                title = { Text(state.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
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
                        onToggle = { onSave(entry.key, PrefValue.BooleanValue(it)) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
    val entry = state.entries.firstOrNull { it.key == editing }
    if (entry != null && !state.encrypted) {
        PrefEditDialog(
            entry = entry,
            onSave = {
                onSave(entry.key, it)
                editing = null
            },
            onDelete = {
                onDelete(entry.key)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun EntryRow(entry: PrefEntry, editable: Boolean, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = editable, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(entry.key, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(
                    entry.value.typeName,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ValuePill(PrefInputs.preview(entry.value), isChanged = entry.changed)
            if (entry.changed) {
                Text(
                    entry.original?.let { stringResource(R.string.boggart_prefs_original, PrefInputs.preview(it)) }
                        ?: stringResource(R.string.boggart_prefs_original_none),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val value = entry.value
        if (value is PrefValue.BooleanValue) Switch(checked = value.value, onCheckedChange = onToggle, enabled = editable)
    }
}

/** 값 편집. 키의 타입은 바꾸지 않는다(앱이 다른 타입으로 읽으면 죽는다). */
@Composable
private fun PrefEditDialog(entry: PrefEntry, onSave: (PrefValue) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val value = entry.value
    var text by rememberSaveable(entry.key) { mutableStateOf(PrefInputs.text(value)) }
    val parsed = PrefInputs.parse(value, text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.key, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    value.typeName,
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (value is PrefValue.BooleanValue) {
                    ChoiceRow(listOf(true, false), text.toBooleanStrictOrNull(), label = { it.toString() }, onSelect = { text = it.toString() })
                } else {
                    val error = (parsed as? PrefInputs.Result.Invalid)?.error
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.boggart_prefs_value)) },
                        singleLine = value.isNumber,
                        maxLines = if (value.isNumber) 1 else MAX_LINES,
                        isError = error != null,
                        supportingText = when {
                            error != null -> ({ Text(error.message()) })
                            value is PrefValue.StringSetValue -> ({ Text(stringResource(R.string.boggart_prefs_set_hint)) })
                            else -> null
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = when (value) {
                                is PrefValue.IntValue, is PrefValue.LongValue -> KeyboardType.Number
                                is PrefValue.FloatValue -> KeyboardType.Decimal
                                else -> KeyboardType.Text
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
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

/** 목록 위 안내 띠. 모드 안내 띠와 같은 옅은 모래색을 쓴다. */
@Composable
private fun Notice(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 16.dp, vertical = 10.dp),
    )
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
