package io.github.hyunchan.boggart.control

import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.SQLException
import java.sql.Types

/** 테스트용 [DatabaseBackend]. 데이터베이스마다 메모리 SQLite 연결 하나를 두고, 안드로이드 구현처럼 조회를 트랜잭션 안에서 되돌리고 쓰기는 트랜잭션 하나로 확정한다. */
internal class JdbcDatabaseBackend(names: List<String>) : DatabaseBackend {
    val connections: Map<String, Connection> = names.associateWith { DriverManager.getConnection("jdbc:sqlite::memory:") }

    /** 이 이름은 목록에 있지만 열 수 없다(드라이버 모드 Room처럼). */
    var unavailable: String? = null

    fun exec(database: String, vararg statements: String) {
        connections.getValue(database).createStatement().use { statement -> statements.forEach(statement::executeUpdate) }
    }

    override suspend fun databases(): List<String> = connections.keys.toList()

    /** [write]가 끝날 때마다 늘어난다. 안드로이드 구현이 Room에 바뀐 것을 알리는 자리다. */
    var commits: Int = 0

    override suspend fun query(database: String, sql: String, args: List<DbValue>, maxRows: Int): DbResult {
        val connection = open(database)
        connection.autoCommit = false
        try {
            return read(connection, sql, args, maxRows)
        } finally {
            connection.rollback()
            connection.autoCommit = true
        }
    }

    override suspend fun <T> write(database: String, block: (DbWriter) -> T): T {
        val connection = open(database)
        connection.autoCommit = false
        try {
            val result = block(
                object : DbWriter {
                    override fun execute(sql: String, args: List<DbValue>): Long = try {
                        connection.prepareStatement(sql).use { statement ->
                            bind(statement, args)
                            statement.executeUpdate().toLong()
                        }
                    } catch (e: SQLException) {
                        throw DatabaseSqlException(e.message.orEmpty())
                    }

                    override fun query(sql: String, args: List<DbValue>, maxRows: Int): DbResult = read(connection, sql, args, maxRows)
                },
            )
            connection.commit()
            commits++
            return result
        } catch (e: Throwable) {
            connection.rollback()
            throw e
        } finally {
            connection.autoCommit = true
        }
    }

    private fun open(database: String): Connection {
        require(database != unavailable) { "'$database' can't be opened." }
        return connections[database] ?: throw IllegalArgumentException("No database '$database'.")
    }

    private fun bind(statement: PreparedStatement, args: List<DbValue>) {
        args.forEachIndexed { index, value ->
            when (value) {
                is DbValue.Integer -> statement.setLong(index + 1, value.value)
                is DbValue.Real -> statement.setDouble(index + 1, value.value)
                is DbValue.Text -> statement.setString(index + 1, value.value)
                is DbValue.Blob -> statement.setBytes(index + 1, value.value)
                DbValue.Null -> statement.setNull(index + 1, Types.NULL)
            }
        }
    }

    private fun read(connection: Connection, sql: String, args: List<DbValue>, maxRows: Int): DbResult {
        try {
            connection.prepareStatement(sql).use { statement ->
                bind(statement, args)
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
        }
    }
}
