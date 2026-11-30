package io.github.hyunchan.boggart.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlin.properties.ReadOnlyProperty

/** release용 no-op. 등록하지 않고 같은 인스턴스를 돌려준다. */
@Suppress("UNUSED_PARAMETER")
public fun DataStore<Preferences>.withBoggart(name: String): DataStore<Preferences> = this

/** release용 no-op. 원래 위임을 그대로 돌려준다. */
@Suppress("UNUSED_PARAMETER")
public fun ReadOnlyProperty<Context, DataStore<Preferences>>.withBoggart(name: String? = null): ReadOnlyProperty<Context, DataStore<Preferences>> = this
