package io.github.hyunchan.boggart.android.ui.db

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.hyunchan.boggart.android.R
import io.github.hyunchan.boggart.android.ui.common.BoggartStore
import io.github.hyunchan.boggart.android.ui.common.UiEffect
import io.github.hyunchan.boggart.android.ui.common.UiMessage
import io.github.hyunchan.boggart.control.Databases
import io.github.hyunchan.boggart.control.DbTable
import io.github.hyunchan.boggart.control.DbValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 데이터베이스 하나의 테이블 목록. [changed]면 Boggart가 바꾼 뒤 되돌리지 않았다.
 * [error]는 지금 열 수 없는 이유(등록이 없어졌거나 `setDriver()`로 만든 Room)다.
 */
internal data class DatabaseState(
    val name: String,
    val loading: Boolean = true,
    val tables: List<DbTable> = emptyList(),
    val changed: Boolean = false,
    val error: String? = null,
)

internal sealed interface DatabaseIntent {
    /** 화면에 돌아올 때마다 다시 읽는다. 앱이 그 사이 행을 바꿨을 수 있다. */
    data object Refresh : DatabaseIntent

    /** Boggart가 처음 바꾸기 전으로 되돌린다. */
    data object Restore : DatabaseIntent

    data object RestartApp : DatabaseIntent
}

internal class DatabaseViewModel(private val name: String, private val store: BoggartStore) : ViewModel() {
    private val effectChannel = Channel<UiEffect>(Channel.BUFFERED)
    val effects: Flow<UiEffect> = effectChannel.receiveAsFlow()

    private val mutableState = MutableStateFlow(DatabaseState(name))
    val state: StateFlow<DatabaseState> = mutableState.asStateFlow()

    fun onIntent(intent: DatabaseIntent) {
        when (intent) {
            DatabaseIntent.Refresh -> viewModelScope.launch { load() }
            DatabaseIntent.RestartApp -> store.restartApp()
            DatabaseIntent.Restore -> viewModelScope.launch {
                try {
                    store.restoreDatabase(name)
                    effectChannel.send(UiEffect.Message(UiMessage(R.string.boggart_db_restored)))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    effectChannel.send(UiEffect.Message(UiMessage(R.string.boggart_db_failed, listOf(e.message.orEmpty()))))
                }
                load()
            }
        }
    }

    private suspend fun load() {
        val editor = store.databases
        mutableState.value = try {
            checkNotNull(editor) { "No database is registered" }
            DatabaseState(name, loading = false, tables = Databases.tables(editor.backend, name), changed = editor.changed(name))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 백엔드 약속: 열 수 없으면 IllegalArgumentException, SQL 오류는 DatabaseSqlException. 둘 다 이유를 보인다.
            DatabaseState(name, loading = false, changed = editor?.changed(name) ?: false, error = e.message.orEmpty())
        }
    }
}

/**
 * 테이블 한 페이지. [rowIds]는 rowid가 있는 테이블일 때 행마다의 rowid.
 * [missing]이면 테이블이 없어졌다. [error]는 읽지 못한 이유다.
 */
internal data class TableState(
    val database: String,
    val table: String,
    val loading: Boolean = true,
    val info: DbTable? = null,
    val offset: Long = 0,
    val columns: List<String> = emptyList(),
    val rows: List<List<DbValue>> = emptyList(),
    val rowIds: List<Long>? = null,
    val missing: Boolean = false,
    val error: String? = null,
) {
    /** 행을 고칠 수 있는지. 뷰는 못 고치고, 행을 가리킬 rowid나 기본 키가 있어야 한다. */
    val editable: Boolean get() = info != null && !info.view && (rowIds != null || info.columns.any { it.primaryKey > 0 })

    val total: Long get() = info?.rows ?: rows.size.toLong()

    /**
     * 표에 rowid 칸을 둘지. `INTEGER PRIMARY KEY` 열 하나가 기본 키면 그 열이 곧 rowid라 값이 겹치므로 두지 않는다.
     * 행은 그래도 rowid로 가리킨다.
     */
    val showsRowId: Boolean
        get() {
            if (rowIds == null) return false
            val keys = info?.columns.orEmpty().filter { it.primaryKey > 0 }
            return !(keys.size == 1 && keys.single().type.equals("INTEGER", ignoreCase = true))
        }
}

internal sealed interface TableIntent {
    data object Refresh : TableIntent
    data object NextPage : TableIntent
    data object PreviousPage : TableIntent

    /** [index]번째 행의 [values](열 이름 → 새 값)를 쓴다. 바뀐 열만 넘긴다. */
    data class SaveRow(val index: Int, val values: Map<String, DbValue>) : TableIntent
    data class DeleteRow(val index: Int) : TableIntent
}

/** 테이블의 행 표와 행 편집. 쓰기는 원격 제어의 execute와 같은 길(스냅숏, 앱에 바로 알림)이다. */
internal class TableViewModel(private val database: String, private val table: String, private val store: BoggartStore) : ViewModel() {
    private val effectChannel = Channel<UiEffect>(Channel.BUFFERED)
    val effects: Flow<UiEffect> = effectChannel.receiveAsFlow()

    private val mutableState = MutableStateFlow(TableState(database, table))
    val state: StateFlow<TableState> = mutableState.asStateFlow()

    fun onIntent(intent: TableIntent) {
        val current = state.value
        when (intent) {
            TableIntent.Refresh -> viewModelScope.launch { load(current.offset) }
            TableIntent.NextPage -> if (current.offset + PAGE_ROWS < current.total) viewModelScope.launch { load(current.offset + PAGE_ROWS) }
            TableIntent.PreviousPage -> if (current.offset > 0) viewModelScope.launch { load((current.offset - PAGE_ROWS).coerceAtLeast(0)) }
            is TableIntent.SaveRow -> {
                if (intent.values.isEmpty()) return
                val set = intent.values.keys.joinToString { "${Databases.quote(it)} = ?" }
                write(intent.index, R.string.boggart_db_row_saved) { where, args ->
                    "UPDATE ${Databases.quote(table)} SET $set WHERE $where" to intent.values.values.toList() + args
                }
            }
            is TableIntent.DeleteRow -> write(intent.index, R.string.boggart_db_row_deleted) { where, args ->
                "DELETE FROM ${Databases.quote(table)} WHERE $where" to args
            }
        }
    }

    /** [index]번째 행을 가리키는 조건으로 [statement]를 만들어 실행한다. 그 행이 없으면(그 사이 바뀜) 알리고 다시 읽는다. */
    private fun write(index: Int, done: Int, statement: (where: String, args: List<DbValue>) -> Pair<String, List<DbValue>>) {
        val (where, args) = rowKey(state.value, index) ?: return
        val (sql, allArgs) = statement(where, args)
        viewModelScope.launch {
            try {
                val changed = store.executeSql(database, sql, allArgs)
                effectChannel.send(UiEffect.Message(UiMessage(if (changed == 0L) R.string.boggart_db_row_gone else done)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                effectChannel.send(UiEffect.Message(UiMessage(R.string.boggart_db_failed, listOf(e.message.orEmpty()))))
            }
            load(state.value.offset)
        }
    }

    private suspend fun load(offset: Long) {
        val editor = store.databases
        mutableState.value = try {
            checkNotNull(editor) { "No database is registered" }
            val page = Databases.rows(editor.backend, database, table, PAGE_ROWS, offset)
            // 행이 줄어 이 페이지가 비면 마지막 페이지로 간다.
            if (page.rows.isEmpty() && offset > 0) return load(((page.table.rows ?: 0) - 1).coerceAtLeast(0) / PAGE_ROWS * PAGE_ROWS)
            TableState(database, table, loading = false, info = page.table, offset = offset, columns = page.columns, rows = page.rows, rowIds = page.rowIds)
        } catch (e: CancellationException) {
            throw e
        } catch (_: NoSuchElementException) {
            TableState(database, table, loading = false, missing = true)
        } catch (e: Exception) {
            // 열 수 없는 데이터베이스(IllegalArgumentException)와 SQL 오류(DatabaseSqlException) 모두 이유를 보인다.
            TableState(database, table, loading = false, error = e.message.orEmpty())
        }
    }

    companion object {
        const val PAGE_ROWS = 50

        /**
         * [index]번째 행을 가리키는 WHERE 조건과 인자. rowid가 있으면 rowid, 없으면 기본 키 열(NULL도 맞게 `IS`)로 가리킨다.
         * 가리킬 수 없으면 null.
         */
        fun rowKey(state: TableState, index: Int): Pair<String, List<DbValue>>? {
            val row = state.rows.getOrNull(index) ?: return null
            val rowId = state.rowIds?.getOrNull(index)
            if (rowId != null) {
                val alias = Databases.rowIdAlias(state.columns) ?: return null
                return "$alias = ?" to listOf(DbValue.Integer(rowId))
            }
            val keys = state.info?.columns.orEmpty().filter { it.primaryKey > 0 }.sortedBy { it.primaryKey }
            if (keys.isEmpty()) return null
            return keys.joinToString(" AND ") { "${Databases.quote(it.name)} IS ?" } to keys.map { row[state.columns.indexOf(it.name)] }
        }
    }
}
