package io.github.hyunchan.boggart.android.ui.prefs

import io.github.hyunchan.boggart.android.R
import io.github.hyunchan.boggart.android.ui.common.FakeBoggartStore
import io.github.hyunchan.boggart.android.ui.common.MainDispatcherExtension
import io.github.hyunchan.boggart.android.ui.common.UiEffect
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val SP = StorageKind.SHARED_PREFERENCES

@ExtendWith(MainDispatcherExtension::class)
class PrefsViewModelsTest {
    private val store = FakeBoggartStore().apply {
        prefsFiles["settings"] = mutableMapOf("dark" to PrefValue.BooleanValue(false), "launches" to PrefValue.IntValue(3))
        prefsFiles["secure"] = mutableMapOf(
            "__androidx_security_crypto_encrypted_prefs_key_keyset__" to PrefValue.StringValue("k"),
            "AX3f" to PrefValue.StringValue("c"),
        )
    }

    private suspend fun PrefsFileViewModel.nextMessage() = (effects.first() as UiEffect.Message).message.res

    @Test
    fun `list shows files with key and change counts`() = runTest {
        val vm = StorageViewModel(store)
        assertTrue(vm.state.value.loading)
        vm.onIntent(StorageIntent.Refresh)
        assertEquals(
            listOf(PrefsFileRow("secure", 2, 0, encrypted = true), PrefsFileRow("settings", 2, 0, encrypted = false)),
            vm.state.value.sections.single().files,
        )

        store.writeValue(SP, "settings", "launches", PrefValue.IntValue(0))
        store.writeValue(SP, "settings", "dark", null)
        vm.onIntent(StorageIntent.Refresh)
        assertEquals(2, vm.state.value.changedCount)
        assertEquals(PrefsFileRow("settings", 1, 2, encrypted = false), vm.state.value.sections.single().files[1])
    }

    @Test
    fun `turned off shows nothing`() = runTest {
        store.prefsEnabled = false
        val vm = StorageViewModel(store)
        vm.onIntent(StorageIntent.Refresh)
        assertFalse(vm.state.value.loading)
        assertEquals(emptyList(), vm.state.value.sections)
    }

    @Test
    fun `saving marks the key as changed with its original value`() = runTest {
        val vm = PrefsFileViewModel(SP, "settings", store)
        vm.onIntent(PrefsFileIntent.Refresh)
        assertEquals(listOf("dark", "launches"), vm.state.value.entries.map { it.key })
        assertFalse(vm.state.value.encrypted)

        vm.onIntent(PrefsFileIntent.Save("launches", PrefValue.IntValue(99)))
        assertEquals(R.string.boggart_prefs_saved_hint, vm.nextMessage())
        assertEquals(PrefEntry("launches", PrefValue.IntValue(99), changed = true, original = PrefValue.IntValue(3)), vm.state.value.entries[1])

        // 시작 때만 읽는 값 안내는 한 번만.
        vm.onIntent(PrefsFileIntent.Save("dark", PrefValue.BooleanValue(true)))
        assertEquals(R.string.boggart_prefs_saved, vm.nextMessage())
        assertEquals(PrefValue.BooleanValue(true), store.prefsFiles.getValue("settings")["dark"])

        // 원래 값으로 되돌리면 바뀐 표시가 사라진다.
        vm.onIntent(PrefsFileIntent.Save("launches", PrefValue.IntValue(3)))
        vm.nextMessage()
        assertFalse(vm.state.value.entries[1].changed)
    }

    @Test
    fun `delete removes the key but keeps a row to restore it`() = runTest {
        val vm = PrefsFileViewModel(SP, "settings", store)
        vm.onIntent(PrefsFileIntent.Delete("dark"))
        assertEquals(R.string.boggart_prefs_deleted, vm.nextMessage())
        assertEquals(PrefEntry("dark", null, changed = true, original = PrefValue.BooleanValue(false)), vm.state.value.entries[0])
        assertEquals(mapOf<String, PrefValue>("launches" to PrefValue.IntValue(3)), store.prefsFiles.getValue("settings"))
    }

    @Test
    fun `encrypted files are marked`() = runTest {
        val vm = PrefsFileViewModel(SP, "secure", store)
        vm.onIntent(PrefsFileIntent.Refresh)
        assertTrue(vm.state.value.encrypted)
    }

    @Test
    fun `a key deleted by Boggart stays listed and can be restored`() = runTest {
        val vm = PrefsFileViewModel(SP, "settings", store)
        vm.onIntent(PrefsFileIntent.Delete("launches"))
        vm.nextMessage()
        assertEquals(PrefEntry("launches", null, changed = true, original = PrefValue.IntValue(3)), vm.state.value.entries[1])

        vm.onIntent(PrefsFileIntent.Restore("launches"))
        assertEquals(R.string.boggart_prefs_restored, vm.nextMessage())
        assertEquals(PrefEntry("launches", PrefValue.IntValue(3)), vm.state.value.entries[1])
    }

    @Test
    fun `add a key and clear the file`() = runTest {
        val vm = PrefsFileViewModel(SP, "settings", store)
        vm.onIntent(PrefsFileIntent.Add("token", PrefValue.StringValue("expired")))
        vm.nextMessage()
        assertEquals(PrefEntry("token", PrefValue.StringValue("expired"), changed = true, original = null), vm.state.value.entries[2])

        vm.onIntent(PrefsFileIntent.Clear)
        assertEquals(R.string.boggart_prefs_cleared, vm.nextMessage())
        // 원래 있던 두 키는 지움으로 남고, Boggart가 만든 키는 사라진다.
        assertEquals(listOf("dark", "launches"), vm.state.value.entries.map { it.key })
        assertTrue(vm.state.value.entries.all { it.value == null })
        assertTrue(store.prefsFiles.getValue("settings").isEmpty())
    }

    @Test
    fun `restore all puts every file back`() = runTest {
        store.writeValue(SP, "settings", "launches", PrefValue.IntValue(0))
        store.clearFile(SP, "settings")
        val vm = StorageViewModel(store)
        vm.onIntent(StorageIntent.Refresh)
        assertEquals(2, vm.state.value.changedCount)

        vm.onIntent(StorageIntent.RestoreAll)
        assertEquals(R.string.boggart_riddikulus_done, (vm.effects.first() as UiEffect.Message).message.res)
        assertEquals(0, vm.state.value.changedCount)
        assertEquals(
            mapOf<String, PrefValue>("dark" to PrefValue.BooleanValue(false), "launches" to PrefValue.IntValue(3)),
            store.prefsFiles.getValue("settings"),
        )
    }

    @Test
    fun `datastore gets its own section and file screen`() = runTest {
        store.dataStoreRegistered = true
        store.dataStoreFiles["userPrefs"] = mutableMapOf("ratio" to PrefValue.DoubleValue(0.5), "avatar" to PrefValue.BytesValue(byteArrayOf(1)))
        val list = StorageViewModel(store)
        list.onIntent(StorageIntent.Refresh)
        assertEquals(listOf(SP, StorageKind.DATA_STORE), list.state.value.sections.map { it.kind })

        val vm = PrefsFileViewModel(StorageKind.DATA_STORE, "userPrefs", store)
        vm.onIntent(PrefsFileIntent.Save("ratio", PrefValue.DoubleValue(1.5)))
        vm.nextMessage()
        assertEquals(PrefValue.DoubleValue(1.5), store.dataStoreFiles.getValue("userPrefs")["ratio"])
        // 같은 이름의 SharedPreferences 파일은 건드리지 않는다.
        assertEquals(null, store.prefsFiles["userPrefs"])

        list.onIntent(StorageIntent.RestoreAll)
        list.effects.first()
        assertEquals(PrefValue.DoubleValue(0.5), store.dataStoreFiles.getValue("userPrefs")["ratio"])
    }

    @Test
    fun `unregistered data store file is unavailable until the app opens it`() = runTest {
        val vm = PrefsFileViewModel(StorageKind.DATA_STORE, "userPrefs", store)
        vm.onIntent(PrefsFileIntent.Refresh)
        assertTrue(vm.state.value.unavailable)
        assertFalse(vm.state.value.loading)

        // 앱이 다른 DataStore만 연 상태: 이 파일은 여전히 열 수 없다.
        store.dataStoreRegistered = true
        store.dataStoreFiles["session"] = mutableMapOf()
        vm.onIntent(PrefsFileIntent.Refresh)
        assertTrue(vm.state.value.unavailable)

        store.dataStoreFiles["userPrefs"] = mutableMapOf("show_ids" to PrefValue.BooleanValue(true))
        vm.onIntent(PrefsFileIntent.Refresh)
        assertFalse(vm.state.value.unavailable)
        assertEquals(listOf("show_ids"), vm.state.value.entries.map { it.key })
    }

    @Test
    fun `restart app goes to the store from both screens`() = runTest {
        StorageViewModel(store).onIntent(StorageIntent.RestartApp)
        PrefsFileViewModel(SP, "settings", store).onIntent(PrefsFileIntent.RestartApp)
        assertEquals(2, store.restarts)
    }

    @Test
    fun `presets are listed and applied, then restored with the rest`() = runTest {
        store.presetsText = """{"version":1,"presets":[{"id":"fresh","name":"Fresh","values":
            {"sharedPreferences":{"settings":{"launches":{"type":"int","value":0},"dark":null}}}}]}"""
        val vm = StorageViewModel(store)
        vm.onIntent(StorageIntent.Refresh)
        val preset = vm.state.value.presets.single()
        assertEquals("Fresh", preset.name)

        vm.onIntent(StorageIntent.OpenPreset(preset))
        assertEquals(preset, vm.state.value.confirming)
        vm.onIntent(StorageIntent.ApplyPreset(restart = false))
        val message = (vm.effects.first() as UiEffect.Message).message
        assertEquals(R.plurals.boggart_preset_applied, message.res)
        assertEquals(2, message.plural)
        assertEquals(null, vm.state.value.confirming)
        assertEquals(2, vm.state.value.changedCount)
        assertEquals(mapOf<String, PrefValue>("launches" to PrefValue.IntValue(0)), store.prefsFiles.getValue("settings"))
        assertEquals(0, store.restarts)

        vm.onIntent(StorageIntent.RestoreAll)
        vm.effects.first()
        assertEquals(PrefValue.IntValue(3), store.prefsFiles.getValue("settings")["launches"])
    }

    @Test
    fun `apply and restart restarts only after the values are written`() = runTest {
        store.presetsText = """{"version":1,"presets":[
            {"id":"ok","values":{"sharedPreferences":{"settings":{"launches":{"type":"int","value":9}}}}},
            {"id":"bad","values":{"sharedPreferences":{"settings":{"launches":{"type":"string","value":"9"}}}}}]}"""
        val vm = StorageViewModel(store)
        vm.onIntent(StorageIntent.Refresh)
        val (ok, bad) = vm.state.value.presets

        vm.onIntent(StorageIntent.OpenPreset(bad))
        vm.onIntent(StorageIntent.ApplyPreset(restart = true))
        assertEquals(bad, vm.state.value.confirming)
        assertTrue("stored as int" in vm.state.value.presetProblems.single())
        assertEquals(0, store.restarts)
        assertEquals(PrefValue.IntValue(3), store.prefsFiles.getValue("settings")["launches"])

        vm.onIntent(StorageIntent.DismissPreset)
        assertEquals(emptyList(), vm.state.value.presetProblems)
        vm.onIntent(StorageIntent.OpenPreset(ok))
        vm.onIntent(StorageIntent.ApplyPreset(restart = true))
        assertEquals(1, store.restarts)
        assertEquals(PrefValue.IntValue(9), store.prefsFiles.getValue("settings")["launches"])
    }

    @Test
    fun `a broken presets file shows why`() = runTest {
        store.presetsText = "{"
        val vm = StorageViewModel(store)
        vm.onIntent(StorageIntent.Refresh)
        assertEquals(emptyList(), vm.state.value.presets)
        assertTrue(vm.state.value.presetsError.orEmpty().startsWith("storage.json"))
        assertEquals(2, vm.state.value.sections.single().files.size)
    }
}
