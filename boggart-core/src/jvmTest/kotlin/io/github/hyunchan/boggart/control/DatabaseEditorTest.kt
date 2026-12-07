package io.github.hyunchan.boggart.control

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DatabaseEditorTest {
    private val backend = JdbcDatabaseBackend(listOf("app.db", "other.db")).apply {
        exec(
            "app.db",
            "PRAGMA foreign_keys = ON",
            "CREATE TABLE user (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, score REAL, avatar BLOB)",
            "CREATE TABLE post (id INTEGER PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES user(id) ON DELETE CASCADE, title TEXT)",
            "CREATE TABLE setting (key TEXT PRIMARY KEY, value TEXT) WITHOUT ROWID",
            "CREATE TABLE log (message TEXT)",
            "CREATE VIRTUAL TABLE search USING fts4(title)",
            "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
            "INSERT INTO user (name, score, avatar) VALUES ('ann', 1.0, x'0102'), ('bob', 2.5, NULL), ('cy', NULL, NULL)",
            "DELETE FROM user WHERE name = 'cy'",
            "INSERT INTO post VALUES (10, 1, 'hello'), (11, 2, 'world')",
            "INSERT INTO setting VALUES ('theme', 'dark')",
            "INSERT INTO log VALUES ('a'), ('b')",
            "DELETE FROM log WHERE message = 'a'",
            "INSERT INTO search (title) VALUES ('hello')",
            "INSERT INTO room_master_table VALUES (42, 'hash')",
        )
    }
    private val snapshots = MemoryDatabaseSnapshots()
    private val editor = DatabaseEditor(backend, snapshots)

    private suspend fun rows(sql: String): String = backend.query("app.db", sql, emptyList(), Int.MAX_VALUE).rows.map(DbJson::row).toString()

    private suspend fun everything(): List<String> = listOf(
        rows("SELECT rowid, * FROM user"),
        rows("SELECT rowid, * FROM post"),
        rows("SELECT * FROM setting"),
        rows("SELECT rowid, * FROM log"),
        rows("SELECT * FROM sqlite_sequence"),
        rows("SELECT * FROM room_master_table"),
    )

    @Test
    fun `restores every table, rowids and autoincrement numbers after any change`() = runTest {
        val before = everything()

        val first = editor.execute("app.db", "UPDATE user SET name = ?, avatar = ? WHERE id = 1", listOf(DbValue.Text("zed"), DbValue.Blob(byteArrayOf(9))))
        assertEquals(DatabaseEditor.Executed(1, snapshotTaken = true), first)
        // 두 번째 쓰기는 스냅숏을 다시 뜨지 않는다.
        assertEquals(DatabaseEditor.Executed(2, snapshotTaken = false), editor.execute("app.db", "INSERT INTO user (name) VALUES ('d'), ('e')", emptyList()))
        // CASCADE로 post도 지워진다.
        editor.execute("app.db", "DELETE FROM user WHERE id = 2", emptyList())
        editor.execute("app.db", "UPDATE setting SET value = 'light'", emptyList())
        editor.execute("app.db", "DELETE FROM log", emptyList())
        // Boggart가 바꾼 뒤 앱이 쓴 행도 되돌린다.
        backend.exec("app.db", "INSERT INTO log VALUES ('app')")
        assertTrue(editor.changed("app.db"))
        assertEquals("[[1]]", rows("SELECT count(*) FROM post"))

        assertTrue(editor.restore("app.db"))
        assertEquals(before, everything())
        assertFalse(editor.changed("app.db"))
        assertFalse(editor.restore("app.db"))
        // 가상 테이블은 스냅숏에 넣지 않아도 그대로다.
        assertEquals("""[["hello"]]""", rows("SELECT title FROM search"))
    }

    @Test
    fun `a failed statement leaves no snapshot behind`() = runTest {
        assertFailsWith<DatabaseSqlException> { editor.execute("app.db", "UPDATE nope SET x = 1", emptyList()) }
        assertFalse(editor.changed("app.db"))

        editor.execute("app.db", "DELETE FROM log", emptyList())
        assertFailsWith<DatabaseSqlException> { editor.execute("app.db", "INSERT INTO user (name) VALUES (NULL)", emptyList()) }
        // 앞선 쓰기의 스냅숏은 남는다.
        assertTrue(editor.changed("app.db"))
    }

    @Test
    fun `restores every changed database and keeps the ones it can't open`() = runTest {
        backend.exec("other.db", "CREATE TABLE t (v INTEGER)", "INSERT INTO t VALUES (1)")
        editor.execute("app.db", "DELETE FROM log", emptyList())
        editor.execute("other.db", "UPDATE t SET v = 2", emptyList())

        backend.unavailable = "other.db"
        val partial = editor.restoreAll()
        assertEquals(listOf("app.db"), partial.restored)
        assertTrue("can't be opened" in partial.failed.getValue("other.db"))
        assertTrue(editor.changed("other.db"))

        backend.unavailable = null
        assertEquals(DatabaseRestore(listOf("other.db"), emptyMap()), editor.restoreAll())
        assertEquals("[[1]]", backend.query("other.db", "SELECT v FROM t", emptyList(), 1).rows.map(DbJson::row).toString())
    }

    @Test
    fun `snapshot JSON keeps integers, reals, text, blobs and nulls apart`() {
        val snapshot = DatabaseSnapshot.Snapshot(
            listOf(
                DatabaseSnapshot.Table(
                    "t",
                    "rowid",
                    listOf("a"),
                    listOf(
                        listOf(DbValue.Integer(1), DbValue.Real(1.0)),
                        listOf(DbValue.Integer(2), DbValue.Real(Double.POSITIVE_INFINITY)),
                        listOf(DbValue.Integer(3), DbValue.Text("1.0")),
                        listOf(DbValue.Integer(4), DbValue.Blob(byteArrayOf(1, 2))),
                        listOf(DbValue.Integer(5), DbValue.Null),
                        listOf(DbValue.Integer(6), DbValue.Real(1e300)),
                    ),
                ),
            ),
            sequence = null,
        )
        val parsed = DatabaseSnapshot.parse(DatabaseSnapshot.encode(snapshot))
        assertEquals(snapshot.tables.single().rows, parsed.tables.single().rows)
        assertEquals("rowid", parsed.tables.single().rowId)
        assertFailsWith<IllegalArgumentException> { DatabaseSnapshot.parse("{}") }
    }
}
