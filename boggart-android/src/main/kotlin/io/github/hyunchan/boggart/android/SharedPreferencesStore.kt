package io.github.hyunchan.boggart.android

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * 앱의 SharedPreferences를 읽고 쓴다.
 *
 * 파일을 직접 고치지 않고 `getSharedPreferences(name)`로 앱이 쓰는 것과 같은 인스턴스를 얻어 편집한다.
 * 그래서 앱의 메모리 캐시와 어긋나지 않고, 앱이 등록한 변경 리스너가 불리며, 앱을 다시 시작하지 않아도 된다.
 * 같은 프로세스의 인스턴스만 바뀌므로 다른 프로세스가 연 파일은 그 프로세스가 다시 읽을 때 반영된다.
 *
 * 타입을 Context로 두면 린트가 StaticFieldLeak로 경고하므로 프로세스와 수명이 같은 [Application]을 받는다.
 */
internal class SharedPreferencesStore(private val app: Application) : StorageBackend {
    private val dir: File get() = File(app.dataDir, PREFS_DIR)

    override suspend fun files(): List<String> = withContext(Dispatchers.IO) {
        dir.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(XML) }
            .map { it.name.removeSuffix(XML) }
            .sorted()
    }

    override suspend fun read(file: String): Map<String, PrefValue> = withContext(Dispatchers.IO) {
        prefs(file).all.mapNotNull { (key, value) -> value.toPrefValue()?.let { key to it } }.toMap()
    }

    override suspend fun write(file: String, key: String, value: PrefValue?) = withContext(Dispatchers.IO) {
        commit(file) {
            when (value) {
                null -> remove(key)
                is PrefValue.StringValue -> putString(key, value.value)
                is PrefValue.IntValue -> putInt(key, value.value)
                is PrefValue.LongValue -> putLong(key, value.value)
                is PrefValue.FloatValue -> putFloat(key, value.value)
                is PrefValue.BooleanValue -> putBoolean(key, value.value)
                is PrefValue.StringSetValue -> putStringSet(key, value.value)
                // 원격 제어가 저장 방식별 타입을 먼저 거르므로 여기까지 오지 않는다.
                is PrefValue.DoubleValue, is PrefValue.BytesValue -> throw IllegalArgumentException("SharedPreferences can't store ${value.typeName}")
            }
        }
    }

    override suspend fun clear(file: String) = withContext(Dispatchers.IO) {
        commit(file) { clear() }
    }

    private fun prefs(file: String): SharedPreferences = app.getSharedPreferences(file, Context.MODE_PRIVATE)

    /** 디스크에 쓴 뒤 돌아온다. 원격 제어 응답이 나간 뒤 앱을 바로 끝내도 값이 남아야 한다. */
    private fun commit(file: String, edit: SharedPreferences.Editor.() -> Unit) {
        if (!prefs(file).edit().apply(edit).commit()) throw IOException("Couldn't write SharedPreferences '$file'")
    }

    private fun Any?.toPrefValue(): PrefValue? = when (this) {
        is String -> PrefValue.StringValue(this)
        is Int -> PrefValue.IntValue(this)
        is Long -> PrefValue.LongValue(this)
        is Float -> PrefValue.FloatValue(this)
        is Boolean -> PrefValue.BooleanValue(this)
        is Set<*> -> PrefValue.StringSetValue(filterIsInstance<String>().toSet())
        else -> null
    }

    private companion object {
        const val PREFS_DIR = "shared_prefs"
        const val XML = ".xml"
    }
}
