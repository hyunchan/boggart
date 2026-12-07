package io.github.hyunchan.boggart.android.ui.db

import io.github.hyunchan.boggart.android.R
import io.github.hyunchan.boggart.android.ui.common.FakeBoggartStore
import io.github.hyunchan.boggart.android.ui.common.MainDispatcherExtension
import io.github.hyunchan.boggart.android.ui.common.UiEffect
import io.github.hyunchan.boggart.android.ui.prefs.DatabaseRow
import io.github.hyunchan.boggart.android.ui.prefs.StorageIntent
import io.github.hyunchan.boggart.android.ui.prefs.StorageViewModel
import io.github.hyunchan.boggart.control.DatabaseEditor
import io.github.hyunchan.boggart.control.DbColumn
import io.github.hyunchan.boggart.control.DbValue
import io.github.hyunchan.boggart.control.JdbcDatabaseBackend
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@ExtendWith(MainDispatcherExtension::class)
class DatabaseViewModelsTest {
    private val backend = JdbcDatabaseBackend(listOf("app.db", "cache")).apply {
        exec(
            "app.db",
            "CREATE TABLE user (id INTEGER PRIMARY KEY, name TEXT NOT NULL, score REAL)",
            "CREATE TABLE setting (key TEXT PRIMARY KEY, value TEXT) WITHOUT ROWID",
            "CREATE VIEW named AS SELECT name FROM user",
            "INSERT INTO setting VALUES ('theme', 'dark')",
            "CREATE TABLE log (message TEXT)",
            "INSERT INTO log VALUES ('a')",
        )
        (1..120).forEach { exec("app.db", "INSERT INTO user (name, score) VALUES ('u$it', $it.5)") }
    }
    private val store = FakeBoggartStore().apply { databases = DatabaseEditor(backend) }

    private suspend fun TableViewModel.nextMessage() = (effects.first() as UiEffect.Message).message.res

    private suspend fun names(): String =
        backend.query("app.db", "SELECT group_concat(name) FROM (SELECT name FROM user ORDER BY id LIMIT 3)", emptyList(), 1).rows.toString()

    @Test
    fun `storage tab lists databases and counts the changed ones`() = runTest {
        backend.unavailable = "cache"
        val vm = StorageViewModel(store)
        vm.onIntent(StorageIntent.Refresh)
        assertEquals("app.db", vm.state.value.databases[0].name)
        assertEquals(DatabaseRow("app.db", 4, changed = false), vm.state.value.databases[0])
        assertTrue("can't be opened" in vm.state.value.databases[1].error.orEmpty())
        assertEquals(0, vm.state.value.changedDatabases)

        store.executeSql("app.db", "DELETE FROM user", emptyList())
        vm.onIntent(StorageIntent.Refresh)
        assertEquals(1, vm.state.value.changedDatabases)

        // 모두 되돌리기가 데이터베이스도 되돌린다.
        vm.onIntent(StorageIntent.RestoreAll)
        assertEquals(0, vm.state.value.changedDatabases)
        assertEquals("[[Integer(value=120)]]", backend.query("app.db", "SELECT count(*) FROM user", emptyList(), 1).rows.toString())
    }

    @Test
    fun `database screen lists tables and restores`() = runTest {
        val vm = DatabaseViewModel("app.db", store)
        vm.onIntent(DatabaseIntent.Refresh)
        assertEquals(listOf("log", "named", "setting", "user"), vm.state.value.tables.map { it.name })
        assertFalse(vm.state.value.changed)

        store.executeSql("app.db", "UPDATE setting SET value = 'light'", emptyList())
        vm.onIntent(DatabaseIntent.Refresh)
        assertTrue(vm.state.value.changed)
        vm.onIntent(DatabaseIntent.Restore)
        assertFalse(vm.state.value.changed)
        assertEquals("[[Text(value=dark)]]", backend.query("app.db", "SELECT value FROM setting", emptyList(), 1).rows.toString())

        backend.unavailable = "app.db"
        vm.onIntent(DatabaseIntent.Refresh)
        assertTrue("can't be opened" in vm.state.value.error.orEmpty())
    }

    @Test
    fun `table pages through rows`() = runTest {
        val vm = TableViewModel("app.db", "user", store)
        vm.onIntent(TableIntent.Refresh)
        assertEquals(120, vm.state.value.total)
        assertEquals(50, vm.state.value.rows.size)
        vm.onIntent(TableIntent.PreviousPage)
        assertEquals(0, vm.state.value.offset)
        vm.onIntent(TableIntent.NextPage)
        vm.onIntent(TableIntent.NextPage)
        assertEquals(100, vm.state.value.offset)
        assertEquals(20, vm.state.value.rows.size)
        vm.onIntent(TableIntent.NextPage)
        assertEquals(100, vm.state.value.offset)
        assertEquals(101L, vm.state.value.rowIds?.first())
        // id가 INTEGER PRIMARY KEY라 rowid와 같으므로 rowid 칸을 따로 두지 않는다.
        assertFalse(vm.state.value.showsRowId)
    }

    @Test
    fun `saves and deletes a row by rowid`() = runTest {
        val vm = TableViewModel("app.db", "user", store)
        vm.onIntent(TableIntent.Refresh)
        assertTrue(vm.state.value.editable)

        vm.onIntent(TableIntent.SaveRow(1, mapOf("name" to DbValue.Text("zed"), "score" to DbValue.Null)))
        assertEquals(R.string.boggart_db_row_saved, vm.nextMessage())
        assertEquals(listOf(DbValue.Integer(2), DbValue.Text("zed"), DbValue.Null), vm.state.value.rows[1])

        vm.onIntent(TableIntent.DeleteRow(0))
        assertEquals(R.string.boggart_db_row_deleted, vm.nextMessage())
        assertEquals(119, vm.state.value.total)
        assertEquals("[[Text(value=zed,u3,u4)]]", names())
        assertTrue(store.databases!!.changed("app.db"))

        val failed = TableViewModel("app.db", "user", store).apply { onIntent(TableIntent.Refresh) }
        failed.onIntent(TableIntent.SaveRow(0, mapOf("name" to DbValue.Null)))
        assertEquals(R.string.boggart_db_failed, failed.nextMessage())
    }

    @Test
    fun `finds rows of a WITHOUT ROWID table by primary key and leaves views read-only`() = runTest {
        val setting = TableViewModel("app.db", "setting", store)
        setting.onIntent(TableIntent.Refresh)
        assertNull(setting.state.value.rowIds)
        assertTrue(setting.state.value.editable)
        assertEquals("\"key\" IS ?" to listOf(DbValue.Text("theme")), TableViewModel.rowKey(setting.state.value, 0))
        setting.onIntent(TableIntent.SaveRow(0, mapOf("value" to DbValue.Text("light"))))
        assertEquals(R.string.boggart_db_row_saved, setting.nextMessage())
        assertEquals(DbValue.Text("light"), setting.state.value.rows[0][1])

        val log = TableViewModel("app.db", "log", store)
        log.onIntent(TableIntent.Refresh)
        assertTrue(log.state.value.showsRowId)

        val view = TableViewModel("app.db", "named", store)
        view.onIntent(TableIntent.Refresh)
        assertFalse(view.state.value.editable)

        val missing = TableViewModel("app.db", "nope", store)
        missing.onIntent(TableIntent.Refresh)
        assertTrue(missing.state.value.missing)
    }

    @Test
    fun `cell inputs follow the stored class and the declared type`() {
        val text = DbColumn("name", "VARCHAR(20)", notNull = true, primaryKey = 0, defaultValue = null)
        val count = DbColumn("count", "BIGINT", notNull = false, primaryKey = 0, defaultValue = null)
        assertEquals(CellType.Text, CellInputs.initialType(DbValue.Null, text))
        assertEquals(CellType.Integer, CellInputs.initialType(DbValue.Null, count))
        assertEquals(CellType.Real, CellInputs.initialType(DbValue.Real(1.0), count))
        assertNull(CellInputs.initialType(DbValue.Blob(byteArrayOf(1)), count))
        assertFalse(CellType.Null in CellInputs.types(text))
        assertTrue(CellType.Null in CellInputs.types(count))
        assertEquals(DbValue.Integer(42), CellInputs.parse(CellType.Integer, " 42 "))
        assertNull(CellInputs.parse(CellType.Integer, "4.2"))
        assertEquals(DbValue.Real(4.2), CellInputs.parse(CellType.Real, "4.2"))
        assertNull(CellInputs.parse(CellType.Real, "NaN"))
        assertEquals(DbValue.Text(" a "), CellInputs.parse(CellType.Text, " a "))
    }
}
