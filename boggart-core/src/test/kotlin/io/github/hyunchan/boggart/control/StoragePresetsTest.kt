package io.github.hyunchan.boggart.control

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoragePresetsTest {
    private class MemoryBackend(private val registeredOnly: Boolean = false) : StorageBackend {
        val files = sortedMapOf<String, MutableMap<String, PrefValue>>()

        override suspend fun files(): List<String> = files.keys.toList()

        override suspend fun read(file: String): Map<String, PrefValue> {
            require(!registeredOnly || file in files) { "not registered" }
            return files[file].orEmpty().toMap()
        }

        override suspend fun write(file: String, key: String, value: PrefValue?) {
            val values = files.getOrPut(file) { mutableMapOf() }
            if (value == null) values.remove(key) else values[key] = value
        }

        override suspend fun clear(file: String) {
            files[file]?.clear()
        }
    }

    private val prefs = MemoryBackend().apply {
        files["settings"] = mutableMapOf("launch_count" to PrefValue.IntValue(7), "seen" to PrefValue.StringValue("1.0"))
        files["session"] = mutableMapOf("token" to PrefValue.StringValue("abc"), "user" to PrefValue.LongValue(42))
    }
    private val dataStore = MemoryBackend(registeredOnly = true).apply {
        files["userPrefs"] = mutableMapOf("show_ids" to PrefValue.BooleanValue(false))
    }
    private var journal: String? = null
    private val prefsEditor = StorageEditor(prefs, loadJournal = { journal }, saveJournal = { journal = it })
    private val dataStoreEditor = StorageEditor(dataStore)
    private val storage = mapOf(StorageKind.SHARED_PREFERENCES to prefsEditor, StorageKind.DATA_STORE to dataStoreEditor)

    private fun preset(values: String) = StoragePresetsJson.parse("""{"version":1,"presets":[{"id":"p","values":$values}]}""").single()

    @Test
    fun `parses names, values, deletes and clears`() {
        val presets = StoragePresetsJson.parse(
            """
            {"version": 1, "presets": [
              {"id": "first-launch", "name": "First launch", "description": "Fresh install",
               "values": {
                 "sharedPreferences": {"settings": {"launch_count": {"type": "int", "value": 0}, "seen": null}, "session": null},
                 "dataStore": {"userPrefs": {"show_ids": {"type": "boolean", "value": true}, "ratio": {"type": "double", "value": 0.5}}}
               }},
              {"id": "plain", "values": {"sharedPreferences": {"settings": {"tags": {"type": "stringSet", "value": ["a", "b"]}}}}}
            ]}
            """.trimIndent(),
        )
        assertEquals(listOf("first-launch", "plain"), presets.map { it.id })
        val first = presets[0]
        assertEquals("First launch", first.name)
        assertEquals("Fresh install", first.description)
        assertEquals(
            listOf(
                StoragePresetValue(StorageKind.SHARED_PREFERENCES, "settings", "launch_count", PrefValue.IntValue(0)),
                StoragePresetValue(StorageKind.SHARED_PREFERENCES, "settings", "seen", null),
                StoragePresetValue(StorageKind.SHARED_PREFERENCES, "session", null, null),
                StoragePresetValue(StorageKind.DATA_STORE, "userPrefs", "show_ids", PrefValue.BooleanValue(true)),
                StoragePresetValue(StorageKind.DATA_STORE, "userPrefs", "ratio", PrefValue.DoubleValue(0.5)),
            ),
            first.values,
        )
        assertEquals("plain", presets[1].name)
        assertNull(presets[1].description)
    }

    @Test
    fun `explains what is wrong with the file`() {
        fun reason(text: String) = assertFailsWith<IllegalArgumentException> { StoragePresetsJson.parse(text) }.message.orEmpty()

        assertTrue("valid JSON" in reason("{"))
        assertTrue("version" in reason("""{"presets":[]}"""))
        assertTrue("'id'" in reason("""{"version":1,"presets":[{"values":{}}]}"""))
        assertTrue("more than one" in reason("""{"version":1,"presets":[{"id":"a","values":{"sharedPreferences":{"f":null}}},{"id":"a","values":{"sharedPreferences":{"f":null}}}]}"""))
        assertTrue("doesn't change" in reason("""{"version":1,"presets":[{"id":"a","values":{}}]}"""))
        assertTrue("unknown storage kind 'room'" in reason("""{"version":1,"presets":[{"id":"a","values":{"room":{}}}]}"""))
        assertTrue("needs a 'type'" in reason("""{"version":1,"presets":[{"id":"a","values":{"sharedPreferences":{"f":{"k":{"value":1}}}}}]}"""))
        assertTrue("can't store double" in reason("""{"version":1,"presets":[{"id":"a","values":{"sharedPreferences":{"f":{"k":{"type":"double","value":1}}}}}]}"""))
        assertTrue("whole number" in reason("""{"version":1,"presets":[{"id":"a","values":{"sharedPreferences":{"f":{"k":{"type":"int","value":"1"}}}}}]}"""))
        assertTrue("byteArray" in reason("""{"version":1,"presets":[{"id":"a","values":{"dataStore":{"f":{"k":{"type":"byteArray","value":"AQ=="}}}}}]}"""))
        assertTrue("unknown 'enabled'" in reason("""{"version":1,"presets":[{"id":"a","enabled":true,"values":{"sharedPreferences":{"f":null}}}]}"""))
        assertTrue(reason("{}").startsWith("storage.json "))
    }

    @Test
    fun `applies values, deletes and clears and records them for restore`() = runTest {
        val changes = preset(
            """{"sharedPreferences":{"settings":{"launch_count":{"type":"int","value":0},"seen":null,"fresh":{"type":"boolean","value":true}},"session":null},
               "dataStore":{"userPrefs":{"show_ids":{"type":"boolean","value":true}}}}""",
        ).applyTo(storage)

        assertEquals(
            listOf(
                StoragePresetChange(StorageKind.SHARED_PREFERENCES, "settings", "launch_count", PrefValue.IntValue(7), PrefValue.IntValue(0)),
                StoragePresetChange(StorageKind.SHARED_PREFERENCES, "settings", "seen", PrefValue.StringValue("1.0"), null),
                StoragePresetChange(StorageKind.SHARED_PREFERENCES, "settings", "fresh", null, PrefValue.BooleanValue(true)),
                StoragePresetChange(StorageKind.SHARED_PREFERENCES, "session", "token", PrefValue.StringValue("abc"), null),
                StoragePresetChange(StorageKind.SHARED_PREFERENCES, "session", "user", PrefValue.LongValue(42), null),
                StoragePresetChange(StorageKind.DATA_STORE, "userPrefs", "show_ids", PrefValue.BooleanValue(false), PrefValue.BooleanValue(true)),
            ),
            changes,
        )
        assertEquals(mapOf("launch_count" to PrefValue.IntValue(0), "fresh" to PrefValue.BooleanValue(true)), prefs.files.getValue("settings").toMap())
        assertEquals(emptyMap<String, PrefValue>(), prefs.files.getValue("session").toMap())

        prefsEditor.restore()
        dataStoreEditor.restore()
        assertEquals(mapOf("launch_count" to PrefValue.IntValue(7), "seen" to PrefValue.StringValue("1.0")), prefs.files.getValue("settings").toMap())
        assertEquals(mapOf("token" to PrefValue.StringValue("abc"), "user" to PrefValue.LongValue(42)), prefs.files.getValue("session").toMap())
        assertEquals(mapOf("show_ids" to PrefValue.BooleanValue(false)), dataStore.files.getValue("userPrefs").toMap())
    }

    @Test
    fun `a value that is already there is not a change`() = runTest {
        val changes = preset("""{"sharedPreferences":{"settings":{"launch_count":{"type":"int","value":7},"missing":null}}}""").applyTo(storage)
        assertEquals(emptyList<StoragePresetChange>(), changes)
        assertNull(journal)
    }

    @Test
    fun `nothing is written when any value can't be`() = runTest {
        val bad = preset(
            """{"sharedPreferences":{"settings":{"launch_count":{"type":"long","value":0}},"session":{"token":{"type":"string","value":"x"}}},
               "dataStore":{"other":{"k":{"type":"boolean","value":true}}}}""",
        )
        val problems = assertFailsWith<StoragePresetException> { bad.applyTo(storage) }.problems
        assertEquals(2, problems.size)
        assertTrue("stored as int, not long" in problems[1], problems.toString())
        assertTrue("'other' isn't open yet" in problems[0], problems.toString())
        assertEquals(PrefValue.StringValue("abc"), prefs.files.getValue("session")["token"])

        val turnedOff = preset("""{"dataStore":{"userPrefs":{"show_ids":{"type":"boolean","value":true}}}}""")
        val off = assertFailsWith<StoragePresetException> { turnedOff.applyTo(mapOf(StorageKind.SHARED_PREFERENCES to prefsEditor)) }
        assertTrue("No DataStore is registered" in off.message.orEmpty())
    }

    @Test
    fun `encrypted files are refused`() = runTest {
        prefs.files["secure"] = mutableMapOf("__androidx_security_crypto_encrypted_prefs_key_keyset__" to PrefValue.StringValue("x"))
        val problems = assertFailsWith<StoragePresetException> { preset("""{"sharedPreferences":{"secure":null}}""").applyTo(storage) }.problems
        assertTrue("EncryptedSharedPreferences" in problems.single())
    }
}
