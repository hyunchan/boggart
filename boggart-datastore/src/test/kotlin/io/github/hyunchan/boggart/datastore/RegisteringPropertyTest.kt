package io.github.hyunchan.boggart.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlin.properties.ReadOnlyProperty
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class RegisteringPropertyTest {
    private object FakeStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flowOf(emptyPreferences())

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = transform(emptyPreferences())
    }

    private val registered = mutableListOf<Pair<String, DataStore<Preferences>>>()
    private val source = ReadOnlyProperty<Any, DataStore<Preferences>> { _, _ -> FakeStore }

    private val Any.settings by RegisteringProperty(source, null) { name, store -> registered += name to store }
    private val Any.session by RegisteringProperty(source, "user_session") { name, store -> registered += name to store }

    @Test
    fun `registers once on first read with the property name by default`() {
        assertSame(FakeStore, Unit.settings)
        Unit.settings
        "other receiver".settings
        assertEquals(listOf("settings" to FakeStore), registered.map { it.first to it.second })
    }

    @Test
    fun `an explicit name wins`() {
        Unit.session
        assertEquals(listOf("user_session"), registered.map { it.first })
    }
}
