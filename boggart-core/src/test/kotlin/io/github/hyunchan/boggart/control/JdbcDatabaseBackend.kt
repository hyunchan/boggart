package io.github.hyunchan.boggart.control

import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import java.sql.Types

/** 테스트용 [DatabaseBackend]. 데이터베이스마다 메모리 SQLite 연결 하나를 두고, 안드로이드 구현처럼 조회를 트랜잭션 안에서 되돌린다. */
internal class JdbcDatabaseBackend(names: List<String>) : DatabaseBackend {
    val connections: Map<String, Connection> = names.associateWith { DriverManager.getConnection("jdbc:sqlite::memory:") }

    /** 이 이름은 목록에 있지만 열 수 없다(드라이버 모드 Room처럼). */
    var unavailable: String? = null

    fun exec(database: String, vararg statements: String) {
        connections.getValue(database).createStatement().use { statement -> statements.forEach(statement::executeUpdate) }
    }

    override suspend fun databases(): List<String> = connections.keys.toList()

    override suspend fun query(database: String, sql: String, args: List<DbValue>, maxRows: Int): DbResult {
        require(database != unavailable) { "'$database' can't be opened." }
        val connection = connections[database] ?: throw IllegalArgumentException("No database '$database'.")
        connection.autoCommit = false
        try {
            connection.prepareStatement(sql).use { statement ->
                args.forEachIndexed { index, value ->
                    when (value) {
                        is DbValue.Integer -> statement.setLong(index + 1, value.value)
                        is DbValue.Real -> statement.setDouble(index + 1, value.value)
                        is DbValue.Text -> statement.setString(index + 1, value.value)
                        is DbValue.Blob -> statement.setBytes(index + 1, value.value)
                        DbValue.Null -> statement.setNull(index + 1, Types.NULL)
                    }
                }
                if (!statement.execute()) return DbResult(emptyList(), emptyList(), false)
                statement.resultSet.use { result ->
                    val meta = result.metaData
                    val columns = (1..meta.columnCount).map(meta::getColumnLabel)
                    val rows = ArrayList<List<DbValue>>()
                    var truncated = false
                    while (result.next()) {
                        if (rows.size == maxRows) {
                            truncated = true
                            break
                        }
                        rows += columns.indices.map { i ->
                            when (val value = result.getObject(i + 1)) {
                                null -> DbValue.Null
                                is Int -> DbValue.Integer(value.toLong())
                                is Long -> DbValue.Integer(value)
                                is Double -> DbValue.Real(value)
                                is Float -> DbValue.Real(value.toDouble())
                                is String -> DbValue.Text(value)
                                is ByteArray -> DbValue.Blob(value)
                                else -> DbValue.Text(value.toString())
                            }
                        }
                    }
                    return DbResult(columns, rows, truncated)
                }
            }
        } catch (e: SQLException) {
            throw DatabaseSqlException(e.message.orEmpty())
        } finally {
            connection.rollback()
            connection.autoCommit = true
        }
    }
}
