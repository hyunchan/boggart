package io.github.hyunchan.boggart.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import io.github.hyunchan.boggart.android.BoggartAndroid
import io.github.hyunchan.boggart.android.InternalBoggartApi
import io.github.hyunchan.boggart.control.StorageKind
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

/**
 * 이 DataStore를 Boggart에 등록하고 같은 인스턴스를 돌려준다. Boggart 화면의 저장소 탭과 원격 제어
 * (`/storage/dataStore/{name}`)에서 보고, 고치고, 되돌릴 수 있게 된다. 앱의 읽기·쓰기 경로에는 끼어들지 않는다.
 *
 * ```
 * val settings = PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }.withBoggart("settings")
 * ```
 *
 * @param name 화면과 원격 제어에 보일 이름. 같은 이름을 다시 등록하면 새 인스턴스로 바꾼다.
 */
public fun DataStore<Preferences>.withBoggart(name: String): DataStore<Preferences> = apply { BoggartDataStores.register(name, this) }

/**
 * `preferencesDataStore` 위임 프로퍼티를 Boggart에 등록한다. 처음 읽을 때 등록한다.
 *
 * ```
 * val Context.settings by preferencesDataStore("settings").withBoggart()
 * ```
 *
 * @param name 화면과 원격 제어에 보일 이름. 생략하면 프로퍼티 이름(위 예에서 `settings`)이다.
 */
public fun ReadOnlyProperty<Context, DataStore<Preferences>>.withBoggart(name: String? = null): ReadOnlyProperty<Context, DataStore<Preferences>> =
    RegisteringProperty(this, name, BoggartDataStores::register)

/** 처음 읽을 때 한 번 등록하는 위임. 수신 타입은 테스트에서 Context 없이 쓰려고 일반화했다. */
internal class RegisteringProperty<T>(
    private val delegate: ReadOnlyProperty<T, DataStore<Preferences>>,
    private val name: String?,
    private val register: (String, DataStore<Preferences>) -> Unit,
) : ReadOnlyProperty<T, DataStore<Preferences>> {
    @Volatile
    private var registered = false

    override fun getValue(thisRef: T, property: KProperty<*>): DataStore<Preferences> {
        val store = delegate.getValue(thisRef, property)
        if (!registered) {
            synchronized(this) {
                if (!registered) {
                    register(name ?: property.name, store)
                    registered = true
                }
            }
        }
        return store
    }
}

/** 프로세스의 DataStore 등록부. 처음 등록할 때 Boggart에 저장 방식 하나로 더한다. */
internal object BoggartDataStores {
    private val backend = DataStoreBackend()

    @Volatile
    private var attached = false

    @OptIn(InternalBoggartApi::class)
    fun register(name: String, store: DataStore<Preferences>) {
        backend.register(name, store)
        if (!attached) {
            synchronized(this) {
                if (!attached) {
                    BoggartAndroid.registerStorage(StorageKind.DATA_STORE, backend)
                    attached = true
                }
            }
        }
    }
}
