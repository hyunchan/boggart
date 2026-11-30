package io.github.hyunchan.boggart.datastore

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageEditor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DataStoreBackendTest {
    @TempDir
    lateinit var dir: File

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy { PreferenceDataStoreFactory.create(scope = scope) { File(dir, "settings.preferences_pb") } }
    private val backend by lazy { DataStoreBackend().apply { register("settings", store) } }

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `reads every preference type and writes through the app's instance`() = runBlocking {
        store.edit {
            it[intPreferencesKey("launches")] = 3
            it[doublePreferencesKey("ratio")] = 0.5
            it[byteArrayPreferencesKey("avatar")] = byteArrayOf(1, 2)
        }
        assertEquals(
            mapOf("launches" to PrefValue.IntValue(3), "ratio" to PrefValue.DoubleValue(0.5), "avatar" to PrefValue.BytesValue(byteArrayOf(1, 2))),
            backend.read("settings"),
        )

        backend.write("settings", "launches", PrefValue.IntValue(0))
        backend.write("settings", "token", PrefValue.StringValue("expired"))
        // 앱이 보는 흐름에 바로 반영된다.
        val data = store.data.first()
        assertEquals(0, data[intPreferencesKey("launches")])
        assertEquals("expired", data[stringPreferencesKey("token")])

        backend.write("settings", "avatar", null)
        assertEquals(setOf("launches", "ratio", "token"), backend.read("settings").keys)
        assertEquals(listOf("settings"), backend.files())
        assertFailsWith<IllegalArgumentException> { backend.read("other") }
    }

    @Test
    fun `the editor restores a cleared store including bytes`() = runBlocking {
        store.edit {
            it[intPreferencesKey("launches")] = 3
            it[byteArrayPreferencesKey("avatar")] = byteArrayOf(9)
        }
        val editor = StorageEditor(backend)
        editor.write("settings", "token", PrefValue.StringValue("x"))
        editor.clear("settings")
        assertEquals(emptyMap(), backend.read("settings"))

        editor.restore()
        assertEquals(mapOf("launches" to PrefValue.IntValue(3), "avatar" to PrefValue.BytesValue(byteArrayOf(9))), backend.read("settings"))
    }
}
