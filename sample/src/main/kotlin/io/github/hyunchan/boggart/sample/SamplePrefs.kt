package io.github.hyunchan.boggart.sample

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.hyunchan.boggart.datastore.withBoggart
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map

/**
 * 샘플의 설정. 앱이 SharedPreferences를 읽는 흔한 두 방식을 하나씩 둔다. 둘 다 Boggart 설정 없이 원격 제어로 바꿀 수 있다.
 * DataStore 예시는 [userPrefs]에 있다.
 *
 * - [hideCompleted]: 변경 리스너로 지켜본다. `curl -X PUT localhost:8765/storage/sharedPreferences/settings/hide_completed -d '{"value":true}'`면 목록이 바로 바뀐다.
 * - [launchCount]: 프로세스가 시작할 때 한 번만 읽는다. 바꾸면 앱을 다시 시작해야 보인다.
 */
object SamplePrefs {
    const val FILE = "settings"
    const val HIDE_COMPLETED = "hide_completed"
    const val LAUNCH_COUNT = "launch_count"

    @Volatile
    private var launches: Int? = null

    private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun hideCompleted(context: Context): Flow<Boolean> = callbackFlow {
        val prefs = prefs(context)
        // SharedPreferences는 리스너를 약한 참조로 들고 있으므로 수집하는 동안 이 변수가 붙잡아 둔다.
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { changed, key ->
            if (key == HIDE_COMPLETED || key == null) trySend(changed.getBoolean(HIDE_COMPLETED, false))
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(prefs.getBoolean(HIDE_COMPLETED, false))
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun setHideCompleted(context: Context, hide: Boolean) {
        prefs(context).edit().putBoolean(HIDE_COMPLETED, hide).apply()
    }

    /** 이번 프로세스가 몇 번째 실행인지. 처음 부를 때 저장된 값에 1을 더해 저장하고, 이후로는 다시 읽지 않는다. */
    fun launchCount(context: Context): Int = launches ?: synchronized(this) {
        launches ?: (prefs(context).getInt(LAUNCH_COUNT, 0) + 1).also { count ->
            prefs(context).edit().putInt(LAUNCH_COUNT, count).apply()
            launches = count
        }
    }
}

/**
 * Preferences DataStore 예시. 만드는 자리에서 `withBoggart()`로 등록하면 Boggart 저장소 탭에 "userPrefs"(프로퍼티 이름)로 보인다.
 * release는 boggart-noop의 같은 함수가 아무것도 하지 않는다.
 *
 * `show_ids`(기본 true)는 목록의 `#번호` 표시를 정한다. 앱은 `data` 흐름으로 지켜보므로 Boggart에서 바꾸면 바로 반영된다.
 */
val Context.userPrefs: DataStore<Preferences> by preferencesDataStore("user_prefs").withBoggart()

object UserPrefs {
    val SHOW_IDS = booleanPreferencesKey("show_ids")

    fun showIds(context: Context): Flow<Boolean> = context.userPrefs.data.map { it[SHOW_IDS] ?: true }
}
