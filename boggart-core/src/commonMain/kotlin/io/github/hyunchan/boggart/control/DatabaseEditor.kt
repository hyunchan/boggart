package io.github.hyunchan.boggart.control

import io.github.hyunchan.boggart.control.Databases.text
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/** 데이터베이스마다 스냅숏(Boggart가 처음 쓰기 전 데이터) 하나를 두는 곳. 플랫폼 모듈이 파일로 구현한다. */
public interface DatabaseSnapshotStore {
    public suspend fun exists(database: String): Boolean

    public suspend fun read(database: String): String?

    /** [text]를 [database]의 스냅숏으로 둔다. null이면 지운다. */
    public suspend fun write(database: String, text: String?)
}

/** 메모리에만 두는 스냅숏. 앱이 끝나면 사라진다. */
public class MemoryDatabaseSnapshots : DatabaseSnapshotStore {
    private val snapshots = MutableStateFlow<Map<String, String>>(emptyMap())

    override suspend fun exists(database: String): Boolean = database in snapshots.value

    override suspend fun read(database: String): String? = snapshots.value[database]

    override suspend fun write(database: String, text: String?) {
        snapshots.update { if (text == null) it - database else it + (database to text) }
    }
}

/** [DatabaseEditor.restoreAll]의 결과. [failed]는 되돌리지 못한 데이터베이스와 이유이며 스냅숏은 남는다. */
public data class DatabaseRestore(
    public val restored: List<String>,
    public val failed: Map<String, String>,
)

/**
 * [backend]에 쓰면서 데이터베이스마다 Boggart가 처음 쓰기 직전의 데이터를 스냅숏으로 남기고, [restore]로 되돌린다.
 *
 * 스냅숏은 사용자 테이블의 모든 행(rowid 포함)과 AUTOINCREMENT 번호(`sqlite_sequence`)다. 되돌리기는 한 트랜잭션에서
 * 그 테이블들을 비우고 스냅숏의 행을 다시 넣으므로, Boggart가 쓴 뒤 앱이 쓴 행도 원래대로 돌아간다(저장소 되돌리기와
 * 같은 의미). Room 내부 테이블, 가상 테이블(FTS)과 그 보조 테이블은 넣지 않는다. 외부 콘텐츠 FTS는 콘텐츠 테이블의
 * 트리거로 따라온다.
 *
 * 원격 제어와 화면이 같은 인스턴스를 써야 스냅숏이 하나로 모인다.
 */
public class DatabaseEditor(
    public val backend: DatabaseBackend,
    private val snapshots: DatabaseSnapshotStore = MemoryDatabaseSnapshots(),
) {
    private val mutex = Mutex()

    /** [execute]의 결과. [snapshotTaken]이면 이 실행 직전에 스냅숏을 새로 떴다. */
    public data class Executed(public val changedRows: Long, public val snapshotTaken: Boolean)

    /**
     * [sql]을 실행한다. 이 데이터베이스의 스냅숏이 없으면 먼저 뜬다. 실행이 실패하면 새로 뜬 스냅숏은 지운다.
     *
     * @throws IllegalArgumentException 모르는 데이터베이스이거나 지금 열 수 없을 때.
     * @throws DatabaseSqlException SQL이 실행되지 못했을 때.
     */
    public suspend fun execute(database: String, sql: String, args: List<DbValue>): Executed = mutex.withLock {
        val taken = !snapshots.exists(database)
        if (taken) snapshots.write(database, backend.write(database, DatabaseSnapshot::capture))
        try {
            Executed(backend.write(database) { it.execute(sql, args) }, taken)
        } catch (e: Throwable) {
            if (taken) snapshots.write(database, null)
            throw e
        }
    }

    /** Boggart가 바꾼 뒤 되돌리지 않은 데이터베이스인지(스냅숏이 있는지). */
    public suspend fun changed(database: String): Boolean = snapshots.exists(database)

    /**
     * [database]를 스냅숏으로 되돌리고 스냅숏을 지운다. 스냅숏이 없으면 false.
     *
     * @throws IllegalArgumentException 지금 열 수 없을 때.
     * @throws DatabaseSqlException 스키마가 바뀌어 다시 넣지 못할 때. 스냅숏은 남는다.
     */
    public suspend fun restore(database: String): Boolean = mutex.withLock { restoreLocked(database) }

    /** 등록한 데이터베이스 중 바꾼 것을 모두 되돌린다. 하나가 실패해도 나머지는 되돌린다. */
    public suspend fun restoreAll(): DatabaseRestore = mutex.withLock {
        val restored = ArrayList<String>()
        val failed = LinkedHashMap<String, String>()
        backend.databases().sorted().forEach { name ->
            try {
                if (restoreLocked(name)) restored += name
            } catch (e: IllegalArgumentException) {
                failed[name] = e.message.orEmpty()
            } catch (e: DatabaseSqlException) {
                failed[name] = e.message.orEmpty()
            }
        }
        DatabaseRestore(restored, failed)
    }

    private suspend fun restoreLocked(database: String): Boolean {
        val text = snapshots.read(database) ?: return false
        val snapshot = DatabaseSnapshot.parse(text)
        backend.write(database) { DatabaseSnapshot.restore(it, snapshot) }
        snapshots.write(database, null)
        return true
    }
}

/** 스냅숏 뜨기·되돌리기와 그 JSON 형식. */
internal object DatabaseSnapshot {
    class Table(val name: String, val rowId: String?, val columns: List<String>, val rows: List<List<DbValue>>)

    class Snapshot(val tables: List<Table>, val sequence: List<List<DbValue>>?)

    /** 지금 데이터를 JSON으로. [DatabaseBackend.write] 안에서 불러 테이블 사이가 어긋나지 않게 읽는다. */
    fun capture(writer: DbWriter): String {
        val (tables, hasSequence) = userTables(writer)
        val captured = tables.map { (name, createSql) ->
            val columns = writer.query("PRAGMA table_info(${Databases.quote(name)})", emptyList(), Int.MAX_VALUE).rows.map { it[1].text().orEmpty() }
            val rowId = if (Databases.isWithoutRowId(createSql)) null else Databases.rowIdAlias(columns)
            val select = "SELECT ${if (rowId != null) "$rowId, " else ""}* FROM ${Databases.quote(name)}"
            val result = writer.query(select, emptyList(), Int.MAX_VALUE)
            Table(name, rowId, if (rowId != null) result.columns.drop(1) else result.columns, result.rows)
        }
        val sequence = if (hasSequence) writer.query("SELECT name, seq FROM sqlite_sequence", emptyList(), Int.MAX_VALUE).rows else null
        return encode(Snapshot(captured, sequence))
    }

    /**
     * 스냅숏의 테이블을 비우고 행을 다시 넣는다. 외래 키는 확정할 때 검사하므로 넣는 순서가 상관없다.
     * 지금 없는 테이블은 건너뛴다.
     */
    fun restore(writer: DbWriter, snapshot: Snapshot) {
        val (current, hasSequence) = userTables(writer)
        val existing = current.mapTo(HashSet()) { it.first }
        val tables = snapshot.tables.filter { it.name in existing }
        writer.execute("PRAGMA defer_foreign_keys = ON", emptyList())
        // 모두 비운 뒤에 넣는다. 테이블마다 비우고 넣으면 다른 테이블을 비울 때 CASCADE가 넣은 행을 지운다.
        tables.forEach { writer.execute("DELETE FROM ${Databases.quote(it.name)}", emptyList()) }
        tables.forEach { table ->
            if (table.rows.isEmpty()) return@forEach
            val names = listOfNotNull(table.rowId) + table.columns.map(Databases::quote)
            val sql = "INSERT INTO ${Databases.quote(table.name)} (${names.joinToString()}) VALUES (${names.joinToString { "?" }})"
            writer.executeEach(sql, table.rows)
        }
        // rowid를 넣으면 AUTOINCREMENT 번호가 따라 올라가므로 마지막에 원래 번호로 맞춘다.
        if (hasSequence && snapshot.sequence != null) {
            writer.execute("DELETE FROM sqlite_sequence", emptyList())
            writer.executeEach("INSERT INTO sqlite_sequence (name, seq) VALUES (?, ?)", snapshot.sequence)
        }
    }

    /** 스냅숏에 넣을 테이블(이름, CREATE 문)과 `sqlite_sequence`가 있는지. */
    private fun userTables(writer: DbWriter): Pair<List<Pair<String, String>>, Boolean> {
        val master = writer.query("SELECT name, sql FROM sqlite_master WHERE type = 'table'", emptyList(), Int.MAX_VALUE).rows
            .map { it[0].text().orEmpty() to it[1].text().orEmpty() }
        val virtual = master.filter { VIRTUAL.containsMatchIn(it.second) }.map { it.first }
        val tables = master.filter { (name, _) ->
            !Databases.isInternal(name) && name !in virtual && virtual.none { name.startsWith("${it}_") }
        }
        return tables to master.any { it.first == "sqlite_sequence" }
    }

    private val VIRTUAL = Regex("""^\s*CREATE\s+VIRTUAL\s+TABLE""", RegexOption.IGNORE_CASE)

    // ---- JSON ----
    // 정수와 실수를 구분해 되살린다: 실수는 늘 소수점이나 지수를 쓰고, 무한대는 {"real": "Infinity"}다.

    fun encode(snapshot: Snapshot): String = buildJsonObject {
        put("version", 1)
        put(
            "tables",
            JsonArray(
                snapshot.tables.map { table ->
                    buildJsonObject {
                        put("name", table.name)
                        table.rowId?.let { put("rowid", it) }
                        put("columns", JsonArray(table.columns.map(::JsonPrimitive)))
                        put("rows", rows(table.rows))
                    }
                },
            ),
        )
        snapshot.sequence?.let { put("sequence", rows(it)) }
    }.toString()

    /** @throws IllegalArgumentException 형식이 틀렸을 때. */
    fun parse(text: String): Snapshot = try {
        val root = ControlJson.strict.parseToJsonElement(text).jsonObject
        require(root.getValue("version").jsonPrimitive.int == 1) { "Unknown snapshot version." }
        Snapshot(
            tables = root.getValue("tables").jsonArray.map { element ->
                val table = element.jsonObject
                Table(
                    name = table.getValue("name").jsonPrimitive.content,
                    rowId = table["rowid"]?.jsonPrimitive?.content,
                    columns = table.getValue("columns").jsonArray.map { it.jsonPrimitive.content },
                    rows = parseRows(table.getValue("rows")),
                )
            },
            sequence = root["sequence"]?.let(::parseRows),
        )
    } catch (e: SerializationException) {
        throw IllegalArgumentException("The database snapshot is damaged: ${e.message}", e)
    } catch (e: NoSuchElementException) {
        throw IllegalArgumentException("The database snapshot is damaged: ${e.message}", e)
    }

    private fun rows(rows: List<List<DbValue>>): JsonArray = JsonArray(rows.map { row -> JsonArray(row.map(::value)) })

    private fun parseRows(element: JsonElement): List<List<DbValue>> = element.jsonArray.map { row -> row.jsonArray.map(::parseValue) }

    private fun value(value: DbValue): JsonElement = when (value) {
        is DbValue.Integer -> JsonPrimitive(value.value)
        is DbValue.Real -> if (value.value.isFinite()) JsonPrimitive(value.value) else buildJsonObject { put("real", value.value.toString()) }
        is DbValue.Text -> JsonPrimitive(value.value)
        is DbValue.Blob -> buildJsonObject { put("blob", Base64.encode(value.value)) }
        DbValue.Null -> JsonNull
    }

    private fun parseValue(element: JsonElement): DbValue = when (element) {
        is JsonNull -> DbValue.Null
        is JsonObject -> element["blob"]?.let { DbValue.Blob(Base64.decode(it.jsonPrimitive.content)) }
            ?: DbValue.Real(element.getValue("real").jsonPrimitive.content.toDouble())
        is JsonPrimitive -> when {
            element.isString -> DbValue.Text(element.content)
            element.content.any { it == '.' || it == 'e' || it == 'E' } -> DbValue.Real(element.content.toDouble())
            else -> DbValue.Integer(element.content.toLong())
        }
        else -> throw IllegalArgumentException("Unexpected value $element.")
    }
}
