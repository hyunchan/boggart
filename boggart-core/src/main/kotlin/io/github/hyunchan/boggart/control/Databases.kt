package io.github.hyunchan.boggart.control

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/** SQLite 값 하나. SQLite의 저장 클래스(INTEGER·REAL·TEXT·BLOB·NULL)와 같다. */
public sealed interface DbValue {
    public data class Integer(public val value: Long) : DbValue

    public data class Real(public val value: Double) : DbValue

    public data class Text(public val value: String) : DbValue

    public class Blob(public val value: ByteArray) : DbValue {
        override fun equals(other: Any?): Boolean = other is Blob && value.contentEquals(other.value)

        override fun hashCode(): Int = value.contentHashCode()

        override fun toString(): String = "Blob(${value.size} bytes)"
    }

    public data object Null : DbValue
}

/** 조회 결과. [truncated]면 행 수 상한에 걸려 [rows] 뒤에 행이 더 있다. */
public data class DbResult(
    public val columns: List<String>,
    public val rows: List<List<DbValue>>,
    public val truncated: Boolean,
)

/** SQL이 실행되지 못한 이유(문법 오류, 없는 테이블 등). 메시지는 SQLite의 것이다. */
public class DatabaseSqlException(message: String) : RuntimeException(message)

/**
 * 앱의 데이터베이스(Room 등)를 읽고 쓰는 창구. 플랫폼 모듈이 앱이 등록한 인스턴스로 구현한다.
 * 데이터베이스 이름은 등록한 이름이다. 되돌릴 수 있게 쓰려면 [DatabaseEditor]를 거친다.
 */
public interface DatabaseBackend {
    /** 등록한 데이터베이스 이름. */
    public suspend fun databases(): List<String>

    /**
     * [database]에서 [sql]을 [args]로 실행해 [maxRows]행까지 돌려준다. 무엇을 실행하든 데이터를 바꾸지 않는다
     * (트랜잭션 안에서 읽고 되돌린다).
     *
     * @throws IllegalArgumentException 모르는 데이터베이스이거나 지금 열 수 없을 때. 메시지는 사람이 읽을 이유다.
     * @throws DatabaseSqlException SQL이 실행되지 못했을 때.
     */
    public suspend fun query(database: String, sql: String, args: List<DbValue>, maxRows: Int): DbResult

    /**
     * [block]을 [database]의 쓰기 트랜잭션 하나에서 실행한다. 예외 없이 끝나면 확정하고 앱에 바뀐 것을 알린다
     * (Room이면 Flow·LiveData가 새 값을 낸다). 예외면 모두 되돌린다.
     *
     * @throws IllegalArgumentException 모르는 데이터베이스이거나 지금 열 수 없을 때.
     * @throws DatabaseSqlException SQL이 실행되지 못했을 때.
     */
    public suspend fun <T> write(database: String, block: (DbWriter) -> T): T
}

/** [DatabaseBackend.write]의 트랜잭션 안에서 쓰는 연결. */
public interface DbWriter {
    /** 문장 하나를 실행하고 바뀐 행 수를 돌려준다. 행을 돌려주는 문장은 실패한다. @throws DatabaseSqlException */
    public fun execute(sql: String, args: List<DbValue>): Long

    /** 같은 문장을 [rows]의 인자마다 실행한다. 구현은 문장을 한 번만 컴파일해도 된다. @throws DatabaseSqlException */
    public fun executeEach(sql: String, rows: List<List<DbValue>>) {
        rows.forEach { execute(sql, it) }
    }

    /** [DatabaseBackend.query]와 같지만 이 트랜잭션 안에서 읽는다. @throws DatabaseSqlException */
    public fun query(sql: String, args: List<DbValue>, maxRows: Int): DbResult
}

/** 테이블 또는 뷰 하나. [rows]는 뷰면 null(세려면 뷰의 쿼리를 다 돌려야 한다). */
public data class DbTable(
    public val name: String,
    public val view: Boolean,
    public val withoutRowId: Boolean,
    public val columns: List<DbColumn>,
    public val rows: Long?,
)

/** 열 하나. [primaryKey]는 기본 키 안의 순서(1부터), 기본 키가 아니면 0. [type]은 선언한 타입(없으면 빈 문자열). */
public data class DbColumn(
    public val name: String,
    public val type: String,
    public val notNull: Boolean,
    public val primaryKey: Int,
    public val defaultValue: String?,
)

/** 테이블 한 페이지. [rowIds]는 rowid가 있는 테이블일 때 행마다의 rowid. */
public data class DbRows(
    public val table: DbTable,
    public val offset: Long,
    public val columns: List<String>,
    public val rows: List<List<DbValue>>,
    public val rowIds: List<Long>?,
)

/** 데이터베이스 구조 읽기. SQL만 쓰므로 백엔드는 [DatabaseBackend.query] 하나면 된다. */
public object Databases {
    /** SQLite·Room·안드로이드가 쓰는 테이블. 목록과 되돌리기에서 뺀다. */
    public fun isInternal(table: String): Boolean =
        table.startsWith("sqlite_") || table.startsWith("room_") || table == "android_metadata"

    /** 사용자 테이블과 뷰(이름순). 내부 테이블은 뺀다. */
    public suspend fun tables(backend: DatabaseBackend, database: String): List<DbTable> =
        backend.query(database, "$MASTER ORDER BY name", emptyList(), Int.MAX_VALUE).rows
            .filterNot { isInternal(it[1].text().orEmpty()) }
            .map { describe(backend, database, it) }

    /** 테이블 또는 뷰 하나. 없거나 내부 테이블이면 null. */
    public suspend fun table(backend: DatabaseBackend, database: String, name: String): DbTable? {
        if (isInternal(name)) return null
        val row = backend.query(database, "$MASTER AND name = ?", listOf(DbValue.Text(name)), 1).rows.firstOrNull() ?: return null
        return describe(backend, database, row)
    }

    /** sqlite_master의 한 줄(type, name, sql)을 열과 행 수까지 채운다. */
    private suspend fun describe(backend: DatabaseBackend, database: String, row: List<DbValue>): DbTable {
        val name = row[1].text().orEmpty()
        val view = row[0].text() == "view"
        return DbTable(
            name = name,
            view = view,
            withoutRowId = !view && isWithoutRowId(row[2].text().orEmpty()),
            columns = columns(backend, database, name),
            rows = if (view) null else (backend.query(database, "SELECT count(*) FROM ${quote(name)}", emptyList(), 1).rows.single().single() as DbValue.Integer).value,
        )
    }

    /**
     * [table]의 [offset]번째 행부터 [limit]행. rowid가 있는 테이블은 rowid 순서라 페이지가 어긋나지 않는다.
     *
     * @throws NoSuchElementException 그런 테이블이 없을 때.
     */
    public suspend fun rows(backend: DatabaseBackend, database: String, table: String, limit: Int, offset: Long): DbRows {
        val info = table(backend, database, table) ?: throw NoSuchElementException("No table '$table' in '$database'.")
        // 열 이름이 rowid를 가리면 다른 별칭을 쓴다.
        val rowId = if (info.view || info.withoutRowId) null else rowIdAlias(info.columns.map { it.name })
        val sql = buildString {
            append("SELECT ")
            if (rowId != null) append("$rowId, ")
            append("* FROM ${quote(table)}")
            if (rowId != null) append(" ORDER BY $rowId")
            append(" LIMIT ? OFFSET ?")
        }
        val result = backend.query(database, sql, listOf(DbValue.Integer(limit.toLong()), DbValue.Integer(offset)), limit)
        return DbRows(
            table = info,
            offset = offset,
            columns = if (rowId != null) result.columns.drop(1) else result.columns,
            rows = if (rowId != null) result.rows.map { it.drop(1) } else result.rows,
            rowIds = rowId?.let { result.rows.map { row -> (row.first() as DbValue.Integer).value } },
        )
    }

    /** SQL 식별자로 감싼다. */
    public fun quote(identifier: String): String = "\"" + identifier.replace("\"", "\"\"") + "\""

    private suspend fun columns(backend: DatabaseBackend, database: String, table: String): List<DbColumn> =
        // PRAGMA table_info: cid, name, type, notnull, dflt_value, pk
        backend.query(database, "PRAGMA table_info(${quote(table)})", emptyList(), Int.MAX_VALUE).rows.map { row ->
            DbColumn(
                name = row[1].text().orEmpty(),
                type = row[2].text().orEmpty(),
                notNull = (row[3] as? DbValue.Integer)?.value == 1L,
                primaryKey = ((row[5] as? DbValue.Integer)?.value ?: 0).toInt(),
                defaultValue = row[4].text(),
            )
        }

    /** CREATE TABLE 문이 WITHOUT ROWID 테이블을 만드는지. */
    internal fun isWithoutRowId(createSql: String): Boolean = WITHOUT_ROWID.containsMatchIn(createSql)

    /** 열 이름이 가리지 않은 rowid 별칭. 셋 다 가려지면 null(rowid를 읽을 수 없다). */
    internal fun rowIdAlias(columns: List<String>): String? {
        val names = columns.mapTo(HashSet()) { it.lowercase() }
        return ROWID_ALIASES.firstOrNull { it !in names }
    }

    internal fun DbValue.text(): String? = (this as? DbValue.Text)?.value

    private const val MASTER = "SELECT type, name, sql FROM sqlite_master WHERE type IN ('table', 'view')"
    private val WITHOUT_ROWID = Regex("""\)\s*WITHOUT\s+ROWID\s*;?\s*$""", RegexOption.IGNORE_CASE)
    private val ROWID_ALIASES = listOf("rowid", "_rowid_", "oid")
}

/**
 * 원격 제어가 받는 SQL의 모양 검사. SQLite 파서를 대신하지 않고, 문장 수와 첫 키워드만 본다.
 * 따옴표·주석 안의 `;`와 키워드는 건너뛴다.
 */
internal object SqlText {
    /** 실행할 문장 하나만 있으면 그 문장의 첫 키워드(대문자). 비었으면 null. 문장이 둘 이상이면 [IllegalArgumentException]. */
    fun singleStatementKeyword(sql: String): String? {
        var keyword: String? = null
        var ended = false
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            when {
                c.isWhitespace() -> i++
                c == '-' && sql.startsWith("--", i) -> i = sql.indexOf('\n', i).let { if (it < 0) sql.length else it + 1 }
                c == '/' && sql.startsWith("/*", i) -> i = sql.indexOf("*/", i + 2).let { if (it < 0) sql.length else it + 2 }
                c == ';' -> {
                    ended = keyword != null
                    i++
                }
                else -> {
                    require(!ended) { "Send one SQL statement at a time." }
                    if (keyword == null && c.isLetter()) {
                        val end = (i until sql.length).firstOrNull { !sql[it].isLetter() } ?: sql.length
                        keyword = sql.substring(i, end).uppercase()
                        i = end
                    } else {
                        if (keyword == null) keyword = ""
                        i = skipToken(sql, i)
                    }
                }
            }
        }
        return keyword
    }

    /** 따옴표로 묶인 문자열·식별자는 통째로, 그 밖은 한 글자를 건너뛴다. */
    private fun skipToken(sql: String, start: Int): Int {
        val close = when (sql[start]) {
            '\'' -> '\''
            '"' -> '"'
            '`' -> '`'
            '[' -> ']'
            else -> return start + 1
        }
        var i = start + 1
        while (i < sql.length) {
            if (sql[i] == close) {
                // 같은 따옴표 두 개는 이스케이프다('it''s').
                if (close != ']' && i + 1 < sql.length && sql[i + 1] == close) i += 2 else return i + 1
            } else {
                i++
            }
        }
        return sql.length
    }
}

/** [DbValue]와 원격 제어 JSON 사이의 변환. 정수·실수·문자열·null은 JSON 그대로, BLOB은 `{"blob": base64}`. */
internal object DbJson {
    fun value(value: DbValue): JsonElement = when (value) {
        is DbValue.Integer -> JsonPrimitive(value.value)
        // JSON에는 무한대·NaN이 없다.
        is DbValue.Real -> if (value.value.isFinite()) JsonPrimitive(value.value) else JsonPrimitive(value.value.toString())
        is DbValue.Text -> JsonPrimitive(value.value)
        is DbValue.Blob -> buildJsonObject { put("blob", Base64.encode(value.value)) }
        DbValue.Null -> JsonNull
    }

    fun row(values: List<DbValue>): JsonArray = JsonArray(values.map(::value))

    /** SQL 인자 하나. true/false는 SQLite처럼 1/0이다. 맞지 않으면 [IllegalArgumentException]. */
    fun arg(element: JsonElement): DbValue {
        if (element is JsonNull) return DbValue.Null
        if (element is JsonObject) {
            val blob = (element["blob"] as? JsonPrimitive)?.takeIf { it.isString && element.size == 1 }
                ?: throw IllegalArgumentException("An object argument must be {\"blob\": \"<base64>\"}, not $element.")
            return DbValue.Blob(Base64.decode(blob.content))
        }
        val primitive = element as? JsonPrimitive ?: throw IllegalArgumentException("An argument must be a string, a number, true/false, null or {\"blob\"}, not $element.")
        if (primitive.isString) return DbValue.Text(primitive.content)
        primitive.booleanOrNull?.let { return DbValue.Integer(if (it) 1 else 0) }
        primitive.content.toLongOrNull()?.let { return DbValue.Integer(it) }
        return DbValue.Real(primitive.content.toDouble())
    }

    fun table(table: DbTable): JsonObject = buildJsonObject {
        put("name", table.name)
        put("type", if (table.view) "view" else "table")
        if (table.withoutRowId) put("withoutRowId", true)
        table.rows?.let { put("rows", it) }
        put(
            "columns",
            JsonArray(
                table.columns.map { column ->
                    buildJsonObject {
                        put("name", column.name)
                        put("type", column.type)
                        put("notNull", column.notNull)
                        put("primaryKey", column.primaryKey)
                        column.defaultValue?.let { put("default", it) }
                    }
                },
            ),
        )
    }
}
