package io.github.hyunchan.boggart.android

import io.github.hyunchan.boggart.control.DatabaseSnapshotStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLEncoder

/** 데이터베이스마다 [dir] 아래 JSON 파일 하나에 스냅숏을 둔다. 이름에 `/` 등이 있어도 되게 파일 이름은 인코딩한다. */
internal class FileDatabaseSnapshots(private val dir: File) : DatabaseSnapshotStore {
    override suspend fun exists(database: String): Boolean = withContext(Dispatchers.IO) { file(database).exists() }

    override suspend fun read(database: String): String? = withContext(Dispatchers.IO) { AtomicFile.readText(file(database)) }

    override suspend fun write(database: String, text: String?) {
        withContext(Dispatchers.IO) {
            if (text == null) file(database).delete() else AtomicFile.writeText(file(database), text)
        }
    }

    private fun file(database: String) = File(dir, URLEncoder.encode(database, "UTF-8") + ".json")
}
