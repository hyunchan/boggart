package io.github.hyunchan.boggart.control

import io.github.hyunchan.boggart.BoggartEngine
import io.github.hyunchan.boggart.RuleRepository
import io.github.hyunchan.boggart.TemporaryRuleSource
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoggartControlDatabaseTest {
    private val backend = JdbcDatabaseBackend(listOf("todos.db", "cache")).apply {
        exec(
            "todos.db",
            "CREATE TABLE star (todo_id INTEGER PRIMARY KEY, starred_at INTEGER NOT NULL, note TEXT)",
            "CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)",
            "INSERT INTO star VALUES (1, 100, 'first'), (2, 200, NULL), (5, 500, 'x')",
        )
    }
    private val editor = DatabaseEditor(backend)
    private var registered = true
    private val temporary = TemporaryRuleSource()
    private val control = BoggartControl(
        BoggartEngine(RuleRepository(listOf(temporary))),
        temporary,
        databases = { editor.takeIf { registered } },
    )

    private suspend fun call(method: String, target: String, body: String? = null): Pair<Int, JsonObject> =
        control.handle(ControlRequest(method, target, body)).let { it.status to it.body }

    private fun JsonObject.errorCode(): String = getValue("error").jsonObject.getValue("code").jsonPrimitive.content

    @Test
    fun `lists databases with tables, columns and counts`() = runTest {
        backend.unavailable = "cache"
        val (status, body) = call("GET", "/db")
        assertEquals(200, status)
        val databases = body.getValue("databases").jsonArray.map { it.jsonObject }
        assertEquals(listOf("cache", "todos.db"), databases.map { it.getValue("name").jsonPrimitive.content })
        assertTrue("can't be opened" in databases[0].getValue("error").jsonPrimitive.content)
        val star = databases[1].getValue("tables").jsonArray.single().jsonObject
        assertEquals("star", star.getValue("name").jsonPrimitive.content)
        assertEquals("table", star.getValue("type").jsonPrimitive.content)
        assertEquals(3, star.getValue("rows").jsonPrimitive.long)
        assertEquals(
            """{"name":"todo_id","type":"INTEGER","notNull":false,"primaryKey":1}""",
            star.getValue("columns").jsonArray[0].toString(),
        )

        registered = false
        assertEquals("""{"databases":[]}""", call("GET", "/db").second.toString())
    }

    @Test
    fun `pages a table`() = runTest {
        val (status, body) = call("GET", "/db/todos.db/tables/star?limit=2&offset=1")
        assertEquals(200, status, body.toString())
        assertEquals(3, body.getValue("total").jsonPrimitive.long)
        assertEquals("""["todo_id","starred_at","note"]""", body.getValue("columns").toString())
        assertEquals("""[[2,200,null],[5,500,"x"]]""", body.getValue("rows").toString())
        assertEquals("[2,5]", body.getValue("rowids").toString())

        assertEquals("TABLE_NOT_FOUND", call("GET", "/db/todos.db/tables/room_master_table").second.errorCode())
        assertEquals(400, call("GET", "/db/todos.db/tables/star?limit=0").first)
        assertEquals(400, call("GET", "/db/todos.db/tables/star?offset=-1").first)
    }

    @Test
    fun `runs a read-only query with arguments and a row limit`() = runTest {
        val (status, body) = call("POST", "/db/todos.db/query", """{"sql":"SELECT todo_id, note FROM star WHERE starred_at >= ? ORDER BY todo_id","args":[200],"limit":1}""")
        assertEquals(200, status, body.toString())
        assertEquals("""["todo_id","note"]""", body.getValue("columns").toString())
        assertEquals("[[2,null]]", body.getValue("rows").toString())
        assertTrue(body.getValue("truncated").jsonPrimitive.boolean)

        val all = call("POST", "/db/todos.db/query", """{"sql":"select count(*) as n from star;"}""").second
        assertEquals("[[3]]", all.getValue("rows").toString())
        assertFalse(all.getValue("truncated").jsonPrimitive.boolean)
    }

    @Test
    fun `query never changes data`() = runTest {
        assertEquals("NOT_A_QUERY", call("POST", "/db/todos.db/query", """{"sql":"DELETE FROM star"}""").second.errorCode())
        assertEquals(400, call("POST", "/db/todos.db/query", """{"sql":"SELECT 1; DELETE FROM star"}""").first)
        // WITH로 시작하는 DELETE는 첫 키워드로 막지 못하지만 트랜잭션을 되돌려 남지 않는다.
        call("POST", "/db/todos.db/query", """{"sql":"WITH x AS (SELECT 1) DELETE FROM star"}""")
        assertEquals("[[3]]", call("POST", "/db/todos.db/query", """{"sql":"SELECT count(*) FROM star"}""").second.getValue("rows").toString())
    }

    @Test
    fun `executes a write, marks the database changed and restores it`() = runTest {
        val (status, body) = call("POST", "/db/todos.db/execute", """{"sql":"UPDATE star SET note = ? WHERE starred_at >= ?","args":["edited",200]}""")
        assertEquals(200, status, body.toString())
        assertEquals("""{"database":"todos.db","changed":2,"snapshotTaken":true}""", body.toString())
        assertEquals(
            """{"database":"todos.db","changed":1,"snapshotTaken":false}""",
            call("POST", "/db/todos.db/execute", """{"sql":"DELETE FROM star WHERE todo_id = 1"}""").second.toString(),
        )
        val changed = call("GET", "/db").second.getValue("databases").jsonArray.associate {
            it.jsonObject.getValue("name").jsonPrimitive.content to it.jsonObject.getValue("changed").jsonPrimitive.boolean
        }
        assertEquals(mapOf("cache" to false, "todos.db" to true), changed)

        val restored = call("POST", "/storage/restore").second
        assertEquals("""{"restored":[],"databases":["todos.db"]}""", restored.toString())
        assertEquals(
            """[[1,"first"],[2,null],[5,"x"]]""",
            call("POST", "/db/todos.db/query", """{"sql":"SELECT todo_id, note FROM star"}""").second.getValue("rows").toString(),
        )
    }

    @Test
    fun `reset restores databases too`() = runTest {
        call("POST", "/db/todos.db/execute", """{"sql":"DELETE FROM star"}""")
        val body = call("POST", "/reset").second
        assertEquals("""["todos.db"]""", body.getValue("databasesRestored").toString())
        assertEquals("[[3]]", call("POST", "/db/todos.db/query", """{"sql":"SELECT count(*) FROM star"}""").second.getValue("rows").toString())

        registered = false
        assertEquals("null", call("POST", "/reset").second.getValue("databasesRestored").toString())
    }

    @Test
    fun `execute only changes rows`() = runTest {
        for (sql in listOf("SELECT * FROM star", "DROP TABLE star", "CREATE TABLE x (a)", "ALTER TABLE star ADD COLUMN y", "PRAGMA user_version = 3", "VACUUM")) {
            assertEquals("NOT_A_WRITE", call("POST", "/db/todos.db/execute", """{"sql":"$sql"}""").second.errorCode(), sql)
        }
        assertEquals(400, call("POST", "/db/todos.db/execute", """{"sql":"DELETE FROM star; DROP TABLE star"}""").first)
        assertEquals(400, call("POST", "/db/todos.db/execute", """{"sql":"DELETE FROM star","limit":1}""").first)
        val sqlError = call("POST", "/db/todos.db/execute", """{"sql":"INSERT INTO star (todo_id) VALUES (9)"}""")
        assertEquals("SQL_ERROR", sqlError.second.errorCode())
        assertFalse(editor.changed("todos.db"))
    }

    @Test
    fun `explains what went wrong`() = runTest {
        val sqlError = call("POST", "/db/todos.db/query", """{"sql":"SELECT * FROM nope"}""")
        assertEquals(400, sqlError.first)
        assertEquals("SQL_ERROR", sqlError.second.errorCode())
        assertEquals("DATABASE_NOT_FOUND", call("POST", "/db/other/query", """{"sql":"SELECT 1"}""").second.errorCode())
        assertEquals(400, call("POST", "/db/todos.db/query", """{"sql":"SELECT ?","args":[[1]]}""").first)
        assertEquals(400, call("POST", "/db/todos.db/query", """{"sql":"SELECT 1","limit":5000}""").first)
        assertEquals(400, call("POST", "/db/todos.db/query", """{"sql":"","args":[]}""").first)
        assertEquals(400, call("POST", "/db/todos.db/query", """{"sql":"SELECT 1","extra":true}""").first)

        backend.unavailable = "cache"
        val unavailable = call("POST", "/db/cache/query", """{"sql":"SELECT 1"}""")
        assertEquals(409, unavailable.first)
        assertEquals("DATABASE_UNAVAILABLE", unavailable.second.errorCode())

        registered = false
        val disabled = call("GET", "/db/todos.db/tables/star")
        assertEquals(409, disabled.first)
        assertEquals("DATABASE_DISABLED", disabled.second.errorCode())
    }
}
