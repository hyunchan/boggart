package io.github.hyunchan.boggart.control

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DatabasesTest {
    private val backend = JdbcDatabaseBackend(listOf("app")).apply {
        exec(
            "app",
            "CREATE TABLE todo (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0, score REAL, icon BLOB)",
            "CREATE TABLE tag (todo_id INTEGER NOT NULL, name TEXT NOT NULL, PRIMARY KEY (todo_id, name)) WITHOUT ROWID",
            "CREATE TABLE odd (rowid TEXT, oid TEXT)",
            "CREATE VIEW open_todo AS SELECT id, title FROM todo WHERE done = 0",
            "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
            "CREATE TABLE android_metadata (locale TEXT)",
            "INSERT INTO todo (title, done, score, icon) VALUES ('Buy milk', 0, 1.5, x'0102'), ('Walk', 1, NULL, NULL), ('Read', 0, NULL, NULL)",
            "INSERT INTO tag VALUES (1, 'home')",
            "INSERT INTO odd VALUES ('a', 'b')",
        )
    }

    @Test
    fun `lists user tables and views with columns and row counts`() = runTest {
        val tables = Databases.tables(backend, "app")
        // sqlite_sequence(AUTOINCREMENT), room_master_table, android_metadata는 빠진다.
        assertEquals(listOf("odd", "open_todo", "tag", "todo"), tables.map { it.name })
        val todo = tables.single { it.name == "todo" }
        assertEquals(3L, todo.rows)
        assertEquals(
            listOf(
                DbColumn("id", "INTEGER", notNull = false, primaryKey = 1, defaultValue = null),
                DbColumn("title", "TEXT", notNull = true, primaryKey = 0, defaultValue = null),
                DbColumn("done", "INTEGER", notNull = true, primaryKey = 0, defaultValue = "0"),
                DbColumn("score", "REAL", notNull = false, primaryKey = 0, defaultValue = null),
                DbColumn("icon", "BLOB", notNull = false, primaryKey = 0, defaultValue = null),
            ),
            todo.columns,
        )
        val view = tables.single { it.name == "open_todo" }
        assertTrue(view.view)
        assertNull(view.rows)
        val tag = tables.single { it.name == "tag" }
        assertTrue(tag.withoutRowId)
        assertEquals(listOf(1, 2), tag.columns.map { it.primaryKey })
        assertNull(Databases.table(backend, "app", "room_master_table"))
    }

    @Test
    fun `pages rows in rowid order with their rowids`() = runTest {
        val first = Databases.rows(backend, "app", "todo", limit = 2, offset = 0)
        assertEquals(listOf("id", "title", "done", "score", "icon"), first.columns)
        assertEquals(listOf(1L, 2L), first.rowIds)
        assertEquals(
            listOf(DbValue.Integer(1), DbValue.Text("Buy milk"), DbValue.Integer(0), DbValue.Real(1.5), DbValue.Blob(byteArrayOf(1, 2))),
            first.rows[0],
        )
        val second = Databases.rows(backend, "app", "todo", limit = 2, offset = 2)
        assertEquals(listOf(3L), second.rowIds)
        assertEquals(DbValue.Text("Read"), second.rows.single()[1])

        assertNull(Databases.rows(backend, "app", "tag", 10, 0).rowIds)
        assertNull(Databases.rows(backend, "app", "open_todo", 10, 0).rowIds)
        // rowid·oid라는 열이 있으면 _rowid_로 읽는다.
        val odd = Databases.rows(backend, "app", "odd", 10, 0)
        assertEquals(listOf("rowid", "oid"), odd.columns)
        assertEquals(listOf(1L), odd.rowIds)
        assertEquals(listOf(DbValue.Text("a"), DbValue.Text("b")), odd.rows.single())

        assertFailsWith<NoSuchElementException> { Databases.rows(backend, "app", "missing", 10, 0) }
    }

    @Test
    fun `finds the single statement and its first keyword`() {
        assertEquals("SELECT", SqlText.singleStatementKeyword("  select * from todo;  "))
        assertEquals("WITH", SqlText.singleStatementKeyword("-- note\n/* c */ WITH x AS (SELECT 1) SELECT * FROM x"))
        assertEquals("SELECT", SqlText.singleStatementKeyword("SELECT 'a;b', \"c;\", [d;], `e;` -- ; trailing"))
        assertEquals("SELECT", SqlText.singleStatementKeyword("SELECT 'it''s; fine'"))
        assertEquals("", SqlText.singleStatementKeyword("(SELECT 1)"))
        assertNull(SqlText.singleStatementKeyword(" ; -- nothing"))
        assertFailsWith<IllegalArgumentException> { SqlText.singleStatementKeyword("SELECT 1; DELETE FROM todo") }
    }

    @Test
    fun `converts values to and from JSON`() {
        assertEquals(JsonPrimitive(7), DbJson.value(DbValue.Integer(7)))
        assertEquals(JsonPrimitive("Infinity"), DbJson.value(DbValue.Real(Double.POSITIVE_INFINITY)))
        assertEquals(buildJsonObject { put("blob", "AQI=") }, DbJson.value(DbValue.Blob(byteArrayOf(1, 2))))
        assertEquals(JsonNull, DbJson.value(DbValue.Null))

        assertEquals(DbValue.Integer(3), DbJson.arg(JsonPrimitive(3)))
        assertEquals(DbValue.Real(2.5), DbJson.arg(JsonPrimitive(2.5)))
        assertEquals(DbValue.Integer(1), DbJson.arg(JsonPrimitive(true)))
        assertEquals(DbValue.Text("3"), DbJson.arg(JsonPrimitive("3")))
        assertEquals(DbValue.Null, DbJson.arg(JsonNull))
        assertEquals(DbValue.Blob(byteArrayOf(1, 2)), DbJson.arg(buildJsonObject { put("blob", "AQI=") }))
        assertFailsWith<IllegalArgumentException> { DbJson.arg(buildJsonObject { put("x", 1) }) }
    }
}
