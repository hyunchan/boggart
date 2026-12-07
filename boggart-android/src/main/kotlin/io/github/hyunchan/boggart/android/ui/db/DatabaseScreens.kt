@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.hyunchan.boggart.android.ui.db

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.hyunchan.boggart.android.R
import io.github.hyunchan.boggart.android.ui.common.BackButton
import io.github.hyunchan.boggart.android.ui.common.ChoiceRow
import io.github.hyunchan.boggart.android.ui.common.CollectEffects
import io.github.hyunchan.boggart.android.ui.common.storeViewModel
import io.github.hyunchan.boggart.android.ui.prefs.EmptyMessage
import io.github.hyunchan.boggart.android.ui.prefs.Notice
import io.github.hyunchan.boggart.android.ui.prefs.RestartAppDialog
import io.github.hyunchan.boggart.control.DbColumn
import io.github.hyunchan.boggart.control.DbTable
import io.github.hyunchan.boggart.control.DbValue

/** 등록한 데이터베이스 하나의 테이블 목록. 화면에 돌아올 때마다 다시 읽는다. */
@Composable
internal fun DatabaseScreen(
    name: String,
    onBack: () -> Unit,
    onOpenTable: (String) -> Unit,
    viewModel: DatabaseViewModel = storeViewModel { DatabaseViewModel(name, it) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    CollectEffects(viewModel.effects, snackbar)
    LifecycleResumeEffect(viewModel) {
        viewModel.onIntent(DatabaseIntent.Refresh)
        onPauseOrDispose {}
    }
    DatabaseContent(state, onBack = onBack, onOpenTable = onOpenTable, onIntent = viewModel::onIntent, snackbar = snackbar)
}

/** 테이블 목록의 모양. 바뀐 데이터베이스면 위에 되돌리기 띠를 둔다(저장소 탭의 띠와 같은 모양). */
@Composable
internal fun DatabaseContent(
    state: DatabaseState,
    onBack: () -> Unit,
    onOpenTable: (String) -> Unit,
    onIntent: (DatabaseIntent) -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmRestore by rememberSaveable { mutableStateOf(false) }
    var confirmRestart by rememberSaveable { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                scrollBehavior = scrollBehavior,
                title = { Text(state.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    OverflowMenu(
                        listOf(stringResource(R.string.boggart_restart_app) to { confirmRestart = true }),
                    )
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (state.changed) {
                Notice(
                    stringResource(R.string.boggart_db_changed_notice),
                    action = stringResource(R.string.boggart_prefs_restore) to { confirmRestore = true },
                )
            }
            state.error?.let {
                Notice(stringResource(R.string.boggart_db_unavailable, it))
                return@Column
            }
            if (!state.loading && state.tables.isEmpty()) {
                EmptyMessage(stringResource(R.string.boggart_db_empty))
                return@Column
            }
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.tables, key = { it.name }) { table ->
                    TableRowItem(table, onClick = { onOpenTable(table.name) })
                    HorizontalDivider()
                }
            }
        }
    }
    if (confirmRestore) {
        AlertDialog(
            onDismissRequest = { confirmRestore = false },
            title = { Text(stringResource(R.string.boggart_riddikulus)) },
            text = { Text(stringResource(R.string.boggart_db_restore_message, state.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = false
                    onIntent(DatabaseIntent.Restore)
                }) { Text(stringResource(R.string.boggart_ok)) }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text(stringResource(R.string.boggart_cancel)) } },
        )
    }
    if (confirmRestart) {
        RestartAppDialog(
            onConfirm = {
                confirmRestart = false
                onIntent(DatabaseIntent.RestartApp)
            },
            onDismiss = { confirmRestart = false },
        )
    }
}

@Composable
private fun TableRowItem(table: DbTable, onClick: () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Text(table.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val muted = MaterialTheme.typography.labelMedium
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            table.rows?.let { Text(pluralStringResource(R.plurals.boggart_db_rows, it.toCountInt(), it), style = muted, color = color) }
            if (table.view) Text(stringResource(R.string.boggart_db_view), style = muted, color = color)
            Text(pluralStringResource(R.plurals.boggart_db_columns, table.columns.size, table.columns.size), style = muted, color = color)
        }
    }
}

/** 테이블 한 페이지의 행 표. 행을 누르면 열마다 고치는 다이얼로그를 연다. */
@Composable
internal fun TableScreen(
    database: String,
    table: String,
    onBack: () -> Unit,
    viewModel: TableViewModel = storeViewModel { TableViewModel(database, table, it) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    CollectEffects(viewModel.effects, snackbar)
    LifecycleResumeEffect(viewModel) {
        viewModel.onIntent(TableIntent.Refresh)
        onPauseOrDispose {}
    }
    TableContent(state, onBack = onBack, onIntent = viewModel::onIntent, snackbar = snackbar)
}

/**
 * 행 표의 모양. 열이 많아도 읽을 수 있게 표 전체가 가로로 스크롤한다. rowid가 다른 열과 겹치지 않으면 첫 칸에 둔다.
 * 아래에 페이지 이동 줄을 둔다.
 */
@Composable
internal fun TableContent(
    state: TableState,
    onBack: () -> Unit,
    onIntent: (TableIntent) -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(state.table, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            state.database,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = { BackButton(onBack) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                state.missing -> return@Column EmptyMessage(stringResource(R.string.boggart_db_table_missing))
                state.error != null -> return@Column Notice(stringResource(R.string.boggart_db_unavailable, state.error))
                state.info?.view == true -> Notice(stringResource(R.string.boggart_db_view_readonly))
                state.info != null && !state.editable -> Notice(stringResource(R.string.boggart_db_no_key))
            }
            if (!state.loading && state.rows.isEmpty()) {
                EmptyMessage(stringResource(R.string.boggart_db_table_empty))
                return@Column
            }
            RowGrid(state, onRow = { if (state.editable) editing = it }, modifier = Modifier.weight(1f))
            if (state.total > TableViewModel.PAGE_ROWS) Pager(state, onIntent)
        }
    }
    val index = editing
    val row = index?.let { state.rows.getOrNull(it) }
    if (index != null && row != null && state.editable) {
        RowEditDialog(
            title = rowTitle(state, index),
            columns = state.columns,
            info = state.info?.columns.orEmpty(),
            row = row,
            onSave = {
                onIntent(TableIntent.SaveRow(index, it))
                editing = null
            },
            onDelete = {
                onIntent(TableIntent.DeleteRow(index))
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun RowGrid(state: TableState, onRow: (Int) -> Unit, modifier: Modifier = Modifier) {
    val rowIdWidth = if (state.showsRowId) ROWID_WIDTH else 0.dp
    val width = rowIdWidth + CELL_WIDTH * state.columns.size
    // 열이 적어 화면보다 좁아도 머리 줄 배경과 구분선이 끝까지 가게 화면 너비 이상으로 둔다.
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val tableWidth = maxOf(width, maxWidth)
        Box(modifier = Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            TableRows(state, onRow, Modifier.width(tableWidth))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TableRows(state: TableState, onRow: (Int) -> Unit, modifier: Modifier = Modifier) {
    LazyColumn(modifier = modifier.fillMaxHeight()) {
        stickyHeader(key = "header") {
            Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
                if (state.showsRowId) HeaderCell("rowid", ROWID_WIDTH)
                state.columns.forEach { HeaderCell(it, CELL_WIDTH) }
            }
            HorizontalDivider()
        }
        itemsIndexed(state.rows, key = { index, _ -> state.rowIds?.getOrNull(index) ?: "${state.offset + index}" }) { index, row ->
            Row(modifier = Modifier.fillMaxWidth().clickable(enabled = state.editable) { onRow(index) }) {
                state.rowIds?.takeIf { state.showsRowId }?.let { ids -> Cell(DbValue.Integer(ids[index]), ROWID_WIDTH, muted = true) }
                row.forEach { Cell(it, CELL_WIDTH) }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun HeaderCell(text: String, width: androidx.compose.ui.unit.Dp) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.width(width).padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
private fun Cell(value: DbValue, width: androidx.compose.ui.unit.Dp, muted: Boolean = false) {
    val dim = muted || value is DbValue.Null || value is DbValue.Blob
    Text(
        cellText(value),
        style = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            fontStyle = if (value is DbValue.Null) FontStyle.Italic else FontStyle.Normal,
        ),
        color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.width(width).padding(horizontal = 12.dp, vertical = 12.dp),
    )
}

@Composable
private fun cellText(value: DbValue): String = when (value) {
    DbValue.Null -> "NULL"
    is DbValue.Blob -> pluralStringResource(R.plurals.boggart_db_blob, value.value.size, value.value.size)
    // 줄바꿈이 있으면 한 줄 칸에서 잘려 보이지 않으므로 기호로 보인다.
    else -> CellInputs.text(value).replace('\n', '⏎')
}

@Composable
private fun Pager(state: TableState, onIntent: (TableIntent) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(horizontal = 8.dp),
    ) {
        TextButton(onClick = { onIntent(TableIntent.PreviousPage) }, enabled = state.offset > 0) {
            Text(stringResource(R.string.boggart_db_previous))
        }
        Text(
            stringResource(R.string.boggart_db_page, state.offset + 1, state.offset + state.rows.size, state.total),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        TextButton(onClick = { onIntent(TableIntent.NextPage) }, enabled = state.offset + state.rows.size < state.total) {
            Text(stringResource(R.string.boggart_db_next))
        }
    }
}

/** 다이얼로그 제목. rowid가 있으면 rowid, 없으면 기본 키 값이다. */
@Composable
private fun rowTitle(state: TableState, index: Int): String {
    val key = state.rowIds?.getOrNull(index)?.toString()
        ?: state.info?.columns.orEmpty().filter { it.primaryKey > 0 }.sortedBy { it.primaryKey }
            .joinToString(", ") { CellInputs.text(state.rows[index][state.columns.indexOf(it.name)]) }
    return stringResource(R.string.boggart_db_row_title, key)
}

/**
 * 행 하나의 열마다 값과 타입(저장 클래스)을 고친다. BLOB 칸은 고치지 않는다.
 * 저장하면 바뀐 열만 넘긴다.
 */
@Composable
private fun RowEditDialog(
    title: String,
    columns: List<String>,
    info: List<DbColumn>,
    row: List<DbValue>,
    onSave: (Map<String, DbValue>) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val byName = remember(info) { info.associateBy { it.name } }
    val types = remember(row) { mutableStateListOf(*row.mapIndexed { i, v -> CellInputs.initialType(v, byName[columns[i]]) }.toTypedArray()) }
    val texts = remember(row) { mutableStateListOf(*row.map(CellInputs::text).toTypedArray()) }
    val parsed = columns.indices.map { i -> types[i]?.let { CellInputs.parse(it, texts[i]) } }
    val valid = columns.indices.all { i -> types[i] == null || parsed[i] != null }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                columns.forEachIndexed { i, name ->
                    val column = byName[name]
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(name, style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
                            Text(
                                listOfNotNull(column?.type?.ifEmpty { null }, "PK".takeIf { (column?.primaryKey ?: 0) > 0 }).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val type = types[i]
                        if (type == null) {
                            Text(stringResource(R.string.boggart_db_blob_readonly), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            ChoiceRow(CellInputs.types(column), type, label = { it.label() }, onSelect = { types[i] = it })
                            if (type != CellType.Null) {
                                val error = parsed[i] == null
                                OutlinedTextField(
                                    value = texts[i],
                                    onValueChange = { texts[i] = it },
                                    singleLine = type != CellType.Text,
                                    maxLines = if (type == CellType.Text) MAX_LINES else 1,
                                    isError = error,
                                    supportingText = if (error) ({ Text(stringResource(if (type == CellType.Integer) R.string.boggart_db_error_integer else R.string.boggart_db_error_real)) }) else null,
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = when (type) {
                                            CellType.Integer -> KeyboardType.Number
                                            CellType.Real -> KeyboardType.Decimal
                                            else -> KeyboardType.Text
                                        },
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val changed = columns.indices.mapNotNull { i -> parsed[i]?.takeIf { it != row[i] }?.let { columns[i] to it } }.toMap()
                    if (changed.isEmpty()) onDismiss() else onSave(changed)
                },
            ) { Text(stringResource(R.string.boggart_save)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.boggart_db_delete_row), color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.boggart_cancel)) }
            }
        },
    )
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.boggart_db_delete_row)) },
            text = { Text(stringResource(R.string.boggart_db_delete_row_message, title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(stringResource(R.string.boggart_db_delete_row), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.boggart_cancel)) } },
        )
    }
}

private fun CellType.label(): String = when (this) {
    CellType.Integer -> "INTEGER"
    CellType.Real -> "REAL"
    CellType.Text -> "TEXT"
    CellType.Null -> "NULL"
}

@Composable
private fun OverflowMenu(items: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.boggart_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { (label, onClick) ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    open = false
                    onClick()
                })
            }
        }
    }
}

/** plurals 수량. 아주 큰 테이블도 문구는 고를 수 있게 Int 범위로 자른다. */
private fun Long.toCountInt(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

private val ROWID_WIDTH = 72.dp
private val CELL_WIDTH = 160.dp
private const val MAX_LINES = 6
