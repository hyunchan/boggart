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

/**
 * 앱의 키-값 저장소(SharedPreferences, DataStore Preferences) 하나를 읽고 쓰는 창구. 플랫폼 모듈이 구현한다.
 *
 * 파일 이름은 SharedPreferences면 `getSharedPreferences`에 넘기는 이름(확장자 없음), DataStore면 등록한 이름이다.
 * 지금 열 수 없는 파일(아직 등록되지 않은 DataStore)이면 [read]·[write]·[clear]는 [IllegalArgumentException]을 던진다.
 * 되돌리기 기록은 그 파일이 다시 열릴 때까지 남는다.
 */
public interface StorageBackend {
    /** 저장된 파일 이름. 한 번도 쓰지 않은 파일은 없다. */
    public suspend fun files(): List<String>

    /** [file]의 모든 값. 파일이 없으면 빈 맵. 지원하지 않는 타입의 값은 뺀다. */
    public suspend fun read(file: String): Map<String, PrefValue>

    /** [key]에 [value]를 쓴다. null이면 키를 지운다. 파일이 없으면 만든다. */
    public suspend fun write(file: String, key: String, value: PrefValue?)

    /** [file]의 모든 키를 지운다. */
    public suspend fun clear(file: String)
}

/** 저장 방식 이름. 원격 제어 경로의 `{kind}`이자 화면의 섹션 구분이다. */
public object StorageKind {
    public const val SHARED_PREFERENCES: String = "sharedPreferences"
    public const val DATA_STORE: String = "dataStore"
    public val ALL: List<String> = listOf(SHARED_PREFERENCES, DATA_STORE)

    /** [kind]에 새로 쓸 수 있는 값 타입. SharedPreferences에는 double이 없다. byteArray는 어디서도 새로 쓰지 않는다. */
    public fun writableTypes(kind: String): List<String> =
        if (kind == SHARED_PREFERENCES) PrefValue.TYPE_NAMES - "double" else PrefValue.TYPE_NAMES
}

/** SharedPreferences가 담을 수 있는 값. [typeName]은 원격 제어 JSON의 `type`이다. */
public sealed interface PrefValue {
    public val typeName: String

    public data class StringValue(public val value: String) : PrefValue {
        override val typeName: String get() = "string"
    }

    public data class IntValue(public val value: Int) : PrefValue {
        override val typeName: String get() = "int"
    }

    public data class LongValue(public val value: Long) : PrefValue {
        override val typeName: String get() = "long"
    }

    public data class FloatValue(public val value: Float) : PrefValue {
        override val typeName: String get() = "float"
    }

    public data class DoubleValue(public val value: Double) : PrefValue {
        override val typeName: String get() = "double"
    }

    public data class BooleanValue(public val value: Boolean) : PrefValue {
        override val typeName: String get() = "boolean"
    }

    public data class StringSetValue(public val value: Set<String>) : PrefValue {
        override val typeName: String get() = "stringSet"
    }

    /** DataStore의 바이트 배열. 보여 주고 되돌리기만 하고, 새 값으로 고치지는 않는다(잘못 쓰면 앱이 바로 깨진다). */
    public class BytesValue(public val value: ByteArray) : PrefValue {
        override val typeName: String get() = "byteArray"

        override fun equals(other: Any?): Boolean = other is BytesValue && value.contentEquals(other.value)

        override fun hashCode(): Int = value.contentHashCode()

        override fun toString(): String = "BytesValue(${value.size} bytes)"
    }

    public companion object {
        /** `type`으로 새로 쓸 수 있는 이름. byteArray는 읽기 전용이라 없다. 저장 방식별로는 [StorageKind.writableTypes]. */
        public val TYPE_NAMES: List<String> = listOf("string", "int", "long", "float", "double", "boolean", "stringSet")
    }
}

/** [PrefValue]와 원격 제어 JSON(`{"type", "value"}`) 사이의 변환. */
internal object PrefsJson {
    /**
     * EncryptedSharedPreferences(androidx.security)가 파일에 두는 키. 이 키가 있으면 키와 값이 암호문이라
     * 쓰면 앱이 읽지 못하는 값이 된다.
     */
    private val ENCRYPTED_KEYSETS = setOf(
        "__androidx_security_crypto_encrypted_prefs_key_keyset__",
        "__androidx_security_crypto_encrypted_prefs_value_keyset__",
    )

    fun isEncrypted(values: Map<String, PrefValue>): Boolean = values.keys.any { it in ENCRYPTED_KEYSETS }

    fun file(name: String, values: Map<String, PrefValue>): JsonObject = buildJsonObject {
        put("name", name)
        put("encrypted", isEncrypted(values))
        put("values", JsonObject(values.toSortedMap().mapValues { (_, value) -> value(value) }))
    }

    fun value(value: PrefValue): JsonObject = buildJsonObject {
        put("type", value.typeName)
        put(
            "value",
            when (value) {
                is PrefValue.StringValue -> JsonPrimitive(value.value)
                is PrefValue.IntValue -> JsonPrimitive(value.value)
                is PrefValue.LongValue -> JsonPrimitive(value.value)
                is PrefValue.FloatValue -> JsonPrimitive(value.value)
                is PrefValue.DoubleValue -> JsonPrimitive(value.value)
                is PrefValue.BooleanValue -> JsonPrimitive(value.value)
                is PrefValue.StringSetValue -> JsonArray(value.value.sorted().map(::JsonPrimitive))
                is PrefValue.BytesValue -> JsonPrimitive(Base64.encode(value.value))
            },
        )
    }

    /**
     * [type] 타입으로 [element]를 읽는다. 맞지 않으면 사람이 읽을 이유를 담은 [IllegalArgumentException].
     * byteArray는 [allowBytes]일 때만(되돌리기 기록을 읽을 때) base64 문자열로 받는다.
     */
    fun parse(type: String, element: JsonElement, allowBytes: Boolean = false): PrefValue {
        val primitive = element as? JsonPrimitive
        fun fail(expected: String): Nothing = throw IllegalArgumentException("A $type value must be $expected, not $element.")
        if (element is JsonNull) throw IllegalArgumentException("'value' can't be null. Delete the key instead.")
        return when (type) {
            "string" -> PrefValue.StringValue(primitive?.takeIf { it.isString }?.content ?: fail("a JSON string"))
            "int" -> PrefValue.IntValue(primitive?.takeIf { !it.isString }?.content?.toIntOrNull() ?: fail("a whole number from ${Int.MIN_VALUE} to ${Int.MAX_VALUE}"))
            "long" -> PrefValue.LongValue(primitive?.takeIf { !it.isString }?.content?.toLongOrNull() ?: fail("a whole number"))
            "float" -> PrefValue.FloatValue(
                primitive?.takeIf { !it.isString }?.content?.toFloatOrNull()?.takeIf { it.isFinite() } ?: fail("a finite number"),
            )
            "double" -> PrefValue.DoubleValue(
                primitive?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: fail("a finite number"),
            )
            "boolean" -> PrefValue.BooleanValue(primitive?.takeIf { !it.isString }?.booleanOrNull ?: fail("true or false"))
            "byteArray" -> if (allowBytes) {
                PrefValue.BytesValue(Base64.decode(primitive?.takeIf { it.isString }?.content ?: fail("a base64 string")))
            } else {
                throw IllegalArgumentException("byteArray values can't be changed here. Delete the key instead, or restore it.")
            }
            "stringSet" -> {
                val array = element as? JsonArray ?: fail("an array of strings")
                PrefValue.StringSetValue(
                    array.mapTo(LinkedHashSet()) { item -> (item as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("an array of strings") },
                )
            }
            else -> throw IllegalArgumentException("Unknown type '$type'. Use one of ${PrefValue.TYPE_NAMES.joinToString()}.")
        }
    }
}
