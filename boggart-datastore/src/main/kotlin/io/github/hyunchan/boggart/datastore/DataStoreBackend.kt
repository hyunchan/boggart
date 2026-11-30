package io.github.hyunchan.boggart.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageBackend
import kotlinx.coroutines.flow.first
import java.util.concurrent.ConcurrentHashMap

/**
 * 앱이 등록한 Preferences DataStore들. 파일 이름은 등록한 이름이다.
 *
 * 앱이 쓰는 그 인스턴스의 `edit`로 고치므로 앱의 `data` 흐름이 바로 새 값을 내보낸다. 파일을 직접 고치면
 * 인스턴스의 캐시와 어긋나므로 하지 않는다.
 */
internal class DataStoreBackend : StorageBackend {
    private val stores = ConcurrentHashMap<String, DataStore<Preferences>>()

    /** 같은 이름을 다시 등록하면 새 인스턴스로 바꾼다. */
    fun register(name: String, store: DataStore<Preferences>) {
        stores[name] = store
    }

    override suspend fun files(): List<String> = stores.keys.sorted()

    override suspend fun read(file: String): Map<String, PrefValue> =
        store(file).data.first().asMap().mapNotNull { (key, value) -> value.toPrefValue()?.let { key.name to it } }.toMap()

    override suspend fun write(file: String, key: String, value: PrefValue?) {
        store(file).edit { prefs ->
            // 타입을 모르는 채로 지울 수 있게 이름으로 찾는다(키는 이름으로만 같은지 본다).
            prefs.asMap().keys.firstOrNull { it.name == key }?.let { prefs.remove(it) }
            if (value != null) prefs.put(key, value)
        }
    }

    override suspend fun clear(file: String) {
        store(file).edit { it.clear() }
    }

    private fun store(file: String): DataStore<Preferences> =
        stores[file] ?: throw IllegalArgumentException("No DataStore is registered as '$file'")

    private fun MutablePreferences.put(key: String, value: PrefValue) {
        when (value) {
            is PrefValue.StringValue -> this[stringPreferencesKey(key)] = value.value
            is PrefValue.IntValue -> this[intPreferencesKey(key)] = value.value
            is PrefValue.LongValue -> this[longPreferencesKey(key)] = value.value
            is PrefValue.FloatValue -> this[floatPreferencesKey(key)] = value.value
            is PrefValue.DoubleValue -> this[doublePreferencesKey(key)] = value.value
            is PrefValue.BooleanValue -> this[booleanPreferencesKey(key)] = value.value
            is PrefValue.StringSetValue -> this[stringSetPreferencesKey(key)] = value.value
            is PrefValue.BytesValue -> this[byteArrayPreferencesKey(key)] = value.value
        }
    }

    private fun Any?.toPrefValue(): PrefValue? = when (this) {
        is String -> PrefValue.StringValue(this)
        is Int -> PrefValue.IntValue(this)
        is Long -> PrefValue.LongValue(this)
        is Float -> PrefValue.FloatValue(this)
        is Double -> PrefValue.DoubleValue(this)
        is Boolean -> PrefValue.BooleanValue(this)
        is Set<*> -> PrefValue.StringSetValue(filterIsInstance<String>().toSet())
        is ByteArray -> PrefValue.BytesValue(copyOf())
        else -> null
    }
}
