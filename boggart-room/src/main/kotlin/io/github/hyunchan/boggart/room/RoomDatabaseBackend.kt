package io.github.hyunchan.boggart.room

import android.database.Cursor
import android.database.SQLException
import androidx.room.RoomDatabase
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.hyunchan.boggart.control.DatabaseBackend
import io.github.hyunchan.boggart.control.DatabaseSqlException
import io.github.hyunchan.boggart.control.DbResult
import io.github.hyunchan.boggart.control.DbValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 앱이 등록한 Room 데이터베이스들. 이름은 등록한 이름이다.
 *
 * 파일을 따로 열지 않고 앱 인스턴스의 연결(`openHelper`)을 쓴다. 따로 연 연결로 고치면 Room의 무효화 추적이 몰라
 * 앱의 Flow가 새 값을 내지 않고, 앱과 잠금을 다툰다.
 */
internal class RoomDatabaseBackend : DatabaseBackend {
    private val databases = ConcurrentHashMap<String, RoomDatabase>()

    fun register(name: String, database: RoomDatabase) {
        databases[name] = database
    }

    override suspend fun databases(): List<String> = databases.keys.sorted()

    override suspend fun query(database: String, sql: String, args: List<DbValue>, maxRows: Int): DbResult = withContext(Dispatchers.IO) {
        val db = open(database)
        // 조회만 하도록 트랜잭션 안에서 읽고 늘 되돌린다(WITH … DELETE 같은 문장도 남지 않는다).
        db.beginTransactionNonExclusive()
        try {
            db.query(SimpleSQLiteQuery(sql, args.map(::bindArg).toTypedArray())).use { cursor -> read(cursor, maxRows) }
        } catch (e: SQLException) {
            throw DatabaseSqlException(e.message.orEmpty())
        } finally {
            db.endTransaction()
        }
    }

    private fun open(database: String): SupportSQLiteDatabase {
        val room = databases[database] ?: throw IllegalArgumentException("No database '$database' is registered.")
        return try {
            room.openHelper.writableDatabase
        } catch (e: IllegalStateException) {
            // setDriver()로 만든 Room은 SupportSQLite 창구가 없다.
            throw IllegalArgumentException("'$database' can't be opened: Room databases built with setDriver() aren't supported yet. (${e.message})", e)
        } catch (e: SQLException) {
            throw IllegalArgumentException("'$database' can't be opened: ${e.message}", e)
        }
    }

    private fun read(cursor: Cursor, maxRows: Int): DbResult {
        val columns = cursor.columnNames.toList()
        val rows = ArrayList<List<DbValue>>()
        var truncated = false
        while (cursor.moveToNext()) {
            if (rows.size == maxRows) {
                truncated = true
                break
            }
            rows += columns.indices.map { i ->
                when (cursor.getType(i)) {
                    Cursor.FIELD_TYPE_INTEGER -> DbValue.Integer(cursor.getLong(i))
                    Cursor.FIELD_TYPE_FLOAT -> DbValue.Real(cursor.getDouble(i))
                    Cursor.FIELD_TYPE_STRING -> DbValue.Text(cursor.getString(i))
                    Cursor.FIELD_TYPE_BLOB -> DbValue.Blob(cursor.getBlob(i))
                    else -> DbValue.Null
                }
            }
        }
        return DbResult(columns, rows, truncated)
    }

    private fun bindArg(value: DbValue): Any? = when (value) {
        is DbValue.Integer -> value.value
        is DbValue.Real -> value.value
        is DbValue.Text -> value.value
        is DbValue.Blob -> value.value
        DbValue.Null -> null
    }
}
