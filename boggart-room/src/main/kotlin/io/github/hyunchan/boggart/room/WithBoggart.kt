package io.github.hyunchan.boggart.room

import androidx.room.RoomDatabase
import io.github.hyunchan.boggart.android.BoggartAndroid
import io.github.hyunchan.boggart.android.InternalBoggartApi

/**
 * 이 Room 데이터베이스를 Boggart에 등록하고 같은 인스턴스를 돌려준다. 원격 제어(`/db`)와 MCP에서 테이블을 보고
 * SQL로 조회할 수 있게 된다. 앱의 읽기·쓰기 경로에는 끼어들지 않는다.
 *
 * ```
 * val db = Room.databaseBuilder(context, AppDatabase::class.java, "app.db").build().withBoggart()
 * ```
 *
 * `setDriver()`로 만든 데이터베이스는 아직 지원하지 않는다(목록에 이유가 보인다).
 *
 * @param name 원격 제어에 보일 이름. 생략하면 데이터베이스 파일 이름(위 예에서 `app.db`)이다. 파일이 없는
 *   인메모리 데이터베이스는 이름을 넘겨야 한다. 같은 이름을 다시 등록하면 새 인스턴스로 바꾼다.
 * @throws IllegalArgumentException [name]을 생략했는데 파일 이름을 알 수 없을 때.
 */
public fun <T : RoomDatabase> T.withBoggart(name: String? = null): T = apply {
    BoggartDatabases.register(name ?: requireNotNull(fileName(fileNameOrNull())) { NO_NAME }, this)
}

private const val NO_NAME = "This Room database has no file name (in-memory, or built with setDriver()). Pass one: withBoggart(\"name\")."

/** 드라이버 모드는 SupportSQLite 창구가 없어 IllegalStateException을 던진다. */
private fun RoomDatabase.fileNameOrNull(): String? = try {
    openHelper.databaseName
} catch (_: IllegalStateException) {
    null
}

/** 경로로 만든 데이터베이스도 원격 제어 경로에 들어가게 파일 이름만 쓴다. */
internal fun fileName(path: String?): String? = path?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }

/** 프로세스의 데이터베이스 등록부. 처음 등록할 때 Boggart에 붙인다. */
internal object BoggartDatabases {
    private val backend = RoomDatabaseBackend()

    @Volatile
    private var attached = false

    @OptIn(InternalBoggartApi::class)
    fun register(name: String, database: RoomDatabase) {
        backend.register(name, database)
        if (!attached) {
            synchronized(this) {
                if (!attached) {
                    BoggartAndroid.registerDatabases(backend)
                    attached = true
                }
            }
        }
    }
}
