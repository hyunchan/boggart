package io.github.hyunchan.boggart.control

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Boggart가 바꾼 키 하나. [original]은 Boggart가 처음 바꾸기 전 값, [current]는 지금 값이다(null이면 키가 없다). */
public data class PrefChange(
    public val file: String,
    public val key: String,
    public val original: PrefValue?,
    public val current: PrefValue?,
)

/**
 * [store]를 고치면서 키마다 Boggart가 처음 바꾸기 전 값을 기록하고, [restore]로 되돌린다.
 *
 * 기록은 [saveJournal]로 남긴다. 앱이 시작할 때만 읽는 값은 바꾼 뒤 앱을 다시 시작해야 보이므로,
 * 재시작 뒤에도 되돌릴 수 있게 플랫폼 모듈이 파일에 저장한다. 값을 원래대로 다시 쓰면 그 키의 기록은 지운다.
 * 되돌리기는 기록한 값을 다시 쓰므로, Boggart가 바꾼 뒤 앱이 같은 키에 쓴 값도 원래 값으로 돌아간다.
 *
 * 원격 제어와 화면이 같은 인스턴스를 써야 기록이 하나로 모인다.
 */
public class StorageEditor(
    private val store: StorageBackend,
    private val loadJournal: suspend () -> String? = { null },
    private val saveJournal: suspend (String?) -> Unit = {},
) {
    private val mutex = Mutex()
    private var originals: LinkedHashMap<Pair<String, String>, PrefValue?>? = null

    public suspend fun files(): List<String> = store.files()

    public suspend fun read(file: String): Map<String, PrefValue> = store.read(file)

    /** [key]에 [value]를 쓴다. null이면 지운다. */
    public suspend fun write(file: String, key: String, value: PrefValue?): Unit = mutex.withLock {
        val journal = journal()
        val id = file to key
        if (id !in journal) {
            val current = store.read(file)[key]
            if (current == value) return@withLock
            // 쓰다가 죽어도 되돌릴 수 있게 기록을 먼저 남긴다.
            journal[id] = current
            persist(journal)
            store.write(file, key, value)
        } else {
            store.write(file, key, value)
            if (journal[id] == value) {
                journal.remove(id)
                persist(journal)
            }
        }
    }

    /** [file]의 모든 키를 지운다. */
    public suspend fun clear(file: String): Unit = mutex.withLock {
        val journal = journal()
        val current = store.read(file)
        // putIfAbsent는 값이 null(원래 없던 키)인 기록을 비어 있다고 보고 덮어쓰므로 키로 확인한다.
        current.forEach { (key, value) -> if ((file to key) !in journal) journal[file to key] = value }
        persist(journal)
        store.clear(file)
        // 원래 없던 키는 지운 지금이 원래 상태다.
        if (journal.entries.removeAll { (id, original) -> id.first == file && original == null }) persist(journal)
    }

    /** 바꾼 키를 기록 순서대로. 지금 열 수 없는 파일(아직 등록되지 않은 DataStore)의 기록은 빼고, 지우지 않고 남긴다. */
    public suspend fun changes(): List<PrefChange> = mutex.withLock {
        val journal = journal()
        val values = journal.keys.map { it.first }.distinct().mapNotNull { file -> readOrNull(file)?.let { file to it } }.toMap()
        journal.mapNotNull { (id, original) -> values[id.first]?.let { PrefChange(id.first, id.second, original, it[id.second]) } }
    }

    /**
     * 바꾼 키를 모두 원래 값으로 되돌리고 그 기록을 지운다. 되돌린 키를 돌려준다(current는 되돌리기 전 값).
     * 지금 열 수 없는 파일의 기록은 남겨 두었다가 그 파일이 열리면(DataStore가 등록되면) 되돌린다.
     */
    public suspend fun restore(): List<PrefChange> = mutex.withLock {
        val journal = journal()
        val restored = ArrayList<PrefChange>()
        val iterator = journal.entries.iterator()
        try {
            while (iterator.hasNext()) {
                val (id, original) = iterator.next()
                val current = (readOrNull(id.first) ?: continue)[id.second]
                if (current != original) store.write(id.first, id.second, original)
                restored += PrefChange(id.first, id.second, original, current)
                iterator.remove()
            }
        } finally {
            // 중간에 실패해도 되돌린 키는 기록에서 빠지고 남은 키는 다음에 되돌릴 수 있다.
            persist(journal)
        }
        restored
    }

    /** 키 하나를 원래 값으로 되돌리고 그 기록을 지운다. Boggart가 바꾸지 않은 키면 null. */
    public suspend fun restore(file: String, key: String): PrefChange? = mutex.withLock {
        val journal = journal()
        val id = file to key
        if (id !in journal) return@withLock null
        val original = journal.getValue(id)
        val current = store.read(file)[key]
        if (current != original) store.write(file, key, original)
        journal.remove(id)
        persist(journal)
        PrefChange(file, key, original, current)
    }

    /** [StorageBackend] 약속대로 지금 열 수 없는 파일이면 null. */
    private suspend fun readOrNull(file: String): Map<String, PrefValue>? = try {
        store.read(file)
    } catch (_: IllegalArgumentException) {
        null
    }

    private suspend fun journal(): LinkedHashMap<Pair<String, String>, PrefValue?> =
        originals ?: decode(loadJournal()).also { originals = it }

    private suspend fun persist(journal: Map<Pair<String, String>, PrefValue?>) {
        saveJournal(if (journal.isEmpty()) null else encode(journal))
    }

    private fun encode(journal: Map<Pair<String, String>, PrefValue?>): String = buildJsonObject {
        put("version", JOURNAL_VERSION)
        put(
            "originals",
            JsonArray(
                journal.map { (id, original) ->
                    buildJsonObject {
                        put("file", id.first)
                        put("key", id.second)
                        put("original", original?.let(PrefsJson::value) ?: JsonNull)
                    }
                },
            ),
        )
    }.toString()

    /** 읽을 수 없는 기록은 버린다. 되돌리기는 편의 기능이라 앱이나 원격 제어를 막지 않는다. */
    private fun decode(text: String?): LinkedHashMap<Pair<String, String>, PrefValue?> {
        val journal = LinkedHashMap<Pair<String, String>, PrefValue?>()
        if (text.isNullOrBlank()) return journal
        try {
            val root = ControlJson.strict.parseToJsonElement(text).jsonObject
            if (root.getValue("version").jsonPrimitive.int != JOURNAL_VERSION) return journal
            for (entry in root.getValue("originals").jsonArray) {
                val item = entry.jsonObject
                val original = (item.getValue("original") as? JsonObject)?.let {
                    PrefsJson.parse(it.getValue("type").jsonPrimitive.content, it.getValue("value"), allowBytes = true)
                }
                journal[item.getValue("file").jsonPrimitive.content to item.getValue("key").jsonPrimitive.content] = original
            }
        } catch (_: SerializationException) {
            journal.clear()
        } catch (_: IllegalArgumentException) {
            journal.clear()
        } catch (_: NoSuchElementException) {
            journal.clear()
        }
        return journal
    }

    public companion object {
        private const val JOURNAL_VERSION = 1

        /** EncryptedSharedPreferences가 쓴 파일이면 true. 키와 값이 암호문이라 고치면 앱이 읽지 못한다. */
        public fun isEncrypted(values: Map<String, PrefValue>): Boolean = PrefsJson.isEncrypted(values)
    }
}

internal fun PrefChange.toJson(kind: String): JsonObject = buildJsonObject {
    put("kind", kind)
    put("file", file)
    put("key", key)
    put("original", original?.let(PrefsJson::value) ?: JsonNull)
    put("current", current?.let(PrefsJson::value) ?: JsonNull)
}
