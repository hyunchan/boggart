package io.github.hyunchan.boggart.control

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * 저장 값 묶음. 빌드에 넣은 `storage.json`의 항목 하나로, 한 번에 적용해 앱 상태(첫 실행, 로그아웃 등)를 만든다.
 * 규칙 프리셋과 달리 켜 두는 것이 아니라 한 번 쓰는 것이다. 적용한 뒤에는 앱이 값을 덮어쓸 수 있다.
 */
public data class StoragePreset(
    public val id: String,
    public val name: String,
    public val description: String?,
    public val values: List<StoragePresetValue>,
)

/** 프리셋이 바꿀 것 하나. [key]가 null이면 [file]을 비우고, [value]가 null이면 [key]를 지운다. */
public data class StoragePresetValue(
    public val kind: String,
    public val file: String,
    public val key: String?,
    public val value: PrefValue?,
)

/** 프리셋을 적용해 실제로 바뀐 키 하나. [value]가 null이면 지워졌다. */
public data class StoragePresetChange(
    public val kind: String,
    public val file: String,
    public val key: String,
    public val previous: PrefValue?,
    public val value: PrefValue?,
)

/** 프리셋을 적용할 수 없는 이유. 하나라도 있으면 아무것도 쓰지 않는다. */
public class StoragePresetException(public val problems: List<String>) : IllegalStateException(problems.joinToString(" "))

/**
 * [preset]을 [storage]에 적용하고 바뀐 키를 돌려준다. 같은 값이면 바뀐 것으로 치지 않는다.
 *
 * 저장소를 여럿 한꺼번에 원자적으로 쓸 수는 없으므로, 먼저 모든 값을 검사하고 하나라도 걸리면 아무것도 쓰지 않는다.
 * 검사는 꺼진 저장 방식, 열 수 없는 파일(DataStore는 등록한 이름만), 암호화 파일, 기존 키와 다른 타입이다.
 * 쓰기는 [StorageEditor]를 거치므로 원래 값이 기록되어 되돌릴 수 있다.
 *
 * @throws StoragePresetException 검사에 걸리면.
 */
public suspend fun StoragePreset.applyTo(storage: Map<String, StorageEditor>): List<StoragePresetChange> {
    val problems = ArrayList<String>()
    val current = HashMap<Pair<String, String>, Map<String, PrefValue>>()
    for ((kind, file) in values.map { it.kind to it.file }.distinct()) {
        val editor = storage[kind]
        if (editor == null) {
            problems += if (kind == StorageKind.SHARED_PREFERENCES) {
                "SharedPreferences access is turned off in this app."
            } else {
                "No DataStore is registered in this app, so '$file' can't be changed."
            }
            continue
        }
        if (kind != StorageKind.SHARED_PREFERENCES && file !in editor.files()) {
            problems += "The $kind file '$file' isn't open yet. Open a screen of the app that uses it, then try again."
            continue
        }
        val read = try {
            editor.read(file)
        } catch (_: IllegalArgumentException) {
            problems += "The $kind file '$file' isn't open yet. Open a screen of the app that uses it, then try again."
            continue
        }
        if (PrefsJson.isEncrypted(read)) {
            problems += "'$file' is written with EncryptedSharedPreferences and can't be changed."
            continue
        }
        current[kind to file] = read
    }
    for (item in values) {
        val existing = current[item.kind to item.file]?.get(item.key ?: continue) ?: continue
        val value = item.value ?: continue
        if (existing.typeName != value.typeName) {
            problems += "'${item.key}' in '${item.file}' is stored as ${existing.typeName}, not ${value.typeName}; the app would fail to read it."
        }
    }
    if (problems.isNotEmpty()) throw StoragePresetException(problems.distinct())

    val changes = ArrayList<StoragePresetChange>()
    for (item in values) {
        val editor = storage.getValue(item.kind)
        if (item.key == null) {
            val before = editor.read(item.file)
            if (before.isEmpty()) continue
            editor.clear(item.file)
            before.toSortedMap().forEach { (key, previous) -> changes += StoragePresetChange(item.kind, item.file, key, previous, null) }
        } else {
            val previous = editor.read(item.file)[item.key]
            if (previous == item.value) continue
            editor.write(item.file, item.key, item.value)
            changes += StoragePresetChange(item.kind, item.file, item.key, previous, item.value)
        }
    }
    return changes
}

/**
 * `storage.json` 읽기. 형식이 틀리면 고칠 곳을 담은 [IllegalArgumentException]을 던진다.
 *
 * ```json
 * {"version": 1, "presets": [{"id": "first-launch", "name": "First launch", "description": "…",
 *   "values": {"sharedPreferences": {"settings": {"launch_count": {"type": "int", "value": 0}, "token": null}, "session": null}}}]}
 * ```
 *
 * 값은 `GET /storage`가 보여 주는 `{"type", "value"}` 모양 그대로이고 `type`은 생략할 수 없다(키가 없을 때 타입을 정할 수 없다).
 * 키를 null로 두면 지우고, 파일을 null로 두면 비운다.
 */
public object StoragePresetsJson {
    public const val FILE_NAME: String = "storage.json"
    private const val VERSION = 1

    public fun parse(text: String): List<StoragePreset> {
        val root = try {
            ControlJson.strict.parseToJsonElement(text)
        } catch (e: SerializationException) {
            invalid("isn't valid JSON: ${e.message}")
        }
        val obj = root as? JsonObject ?: invalid("must be a JSON object with 'version' and 'presets'.")
        onlyKeys(obj, "the top level", "version", "presets")
        val version = (obj["version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        if (version != VERSION) invalid("needs \"version\": $VERSION.")
        val presets = obj["presets"] as? JsonArray ?: invalid("needs a 'presets' array.")
        val parsed = presets.mapIndexed { index, element -> preset(element, "presets[$index]") }
        parsed.groupBy { it.id }.filterValues { it.size > 1 }.keys.firstOrNull()?.let { invalid("has more than one preset with id '$it'.") }
        return parsed
    }

    private fun preset(element: JsonElement, at: String): StoragePreset {
        val obj = element as? JsonObject ?: invalid("$at must be an object.")
        onlyKeys(obj, at, "id", "name", "description", "values")
        val id = string(obj, "id", at)?.takeIf { it.isNotBlank() } ?: invalid("$at needs an 'id'.")
        val name = string(obj, "name", at) ?: id
        val description = string(obj, "description", at)
        val kinds = obj["values"] as? JsonObject ?: invalid("'$id' needs a 'values' object: {kind: {file: {key: {\"type\", \"value\"}}}}.")
        val values = ArrayList<StoragePresetValue>()
        for ((kind, files) in kinds) {
            if (kind !in StorageKind.ALL) invalid("'$id' has an unknown storage kind '$kind'. Use ${StorageKind.ALL.joinToString(" or ")}.")
            val fileMap = files as? JsonObject ?: invalid("'$id' → $kind must be an object of files.")
            for ((file, keys) in fileMap) {
                if (file.isEmpty() || '/' in file) invalid("'$id' → $kind has an invalid file name '$file'.")
                when (keys) {
                    JsonNull -> values += StoragePresetValue(kind, file, null, null)
                    is JsonObject -> keys.forEach { (key, value) -> values += StoragePresetValue(kind, file, key, value(value, kind, "'$id' → $file → $key")) }
                    else -> invalid("'$id' → $kind → $file must be an object of keys, or null to clear the file.")
                }
            }
        }
        if (values.isEmpty()) invalid("'$id' doesn't change any value.")
        return StoragePreset(id, name, description, values)
    }

    private fun value(element: JsonElement, kind: String, at: String): PrefValue? {
        if (element is JsonNull) return null
        val obj = element as? JsonObject ?: invalid("$at must be {\"type\", \"value\"}, or null to delete the key.")
        onlyKeys(obj, at, "type", "value")
        val type = (obj["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid("$at needs a 'type'.")
        val writable = StorageKind.writableTypes(kind)
        if (type in PrefValue.TYPE_NAMES && type !in writable) invalid("$at: $kind can't store $type. Use one of ${writable.joinToString()}.")
        return try {
            PrefsJson.parse(type, obj["value"] ?: invalid("$at needs a 'value'."))
        } catch (e: IllegalArgumentException) {
            invalid("$at: ${e.message}")
        }
    }

    private fun string(obj: JsonObject, key: String, at: String): String? {
        val element = obj[key] ?: return null
        return (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalid("$at → '$key' must be a string.")
    }

    private fun onlyKeys(obj: JsonObject, at: String, vararg keys: String) {
        val unknown = obj.keys - keys.toSet()
        if (unknown.isNotEmpty()) invalid("$at has unknown ${unknown.joinToString { "'$it'" }}. Known: ${keys.joinToString()}.")
    }

    private fun invalid(message: String): Nothing = throw IllegalArgumentException("${FILE_NAME} $message")
}

internal fun StoragePreset.summaryJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("name", name)
    put("description", description?.let(::JsonPrimitive) ?: JsonNull)
    put("count", values.size)
}

internal fun StoragePresetChange.toJson(): JsonObject = buildJsonObject {
    put("kind", kind)
    put("file", file)
    put("key", key)
    put("previous", previous?.let(PrefsJson::value) ?: JsonNull)
    put("value", value?.let(PrefsJson::value) ?: JsonNull)
}
