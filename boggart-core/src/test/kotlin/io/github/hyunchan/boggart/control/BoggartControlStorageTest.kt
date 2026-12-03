package io.github.hyunchan.boggart.control

import io.github.hyunchan.boggart.BoggartEngine
import io.github.hyunchan.boggart.RuleRepository
import io.github.hyunchan.boggart.TemporaryRuleSource
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoggartControlStorageTest {
    private class FakePrefs : StorageBackend {
        val files = sortedMapOf<String, MutableMap<String, PrefValue>>()

        override suspend fun files(): List<String> = files.keys.toList()

        override suspend fun read(file: String): Map<String, PrefValue> = files[file].orEmpty().toMap()

        override suspend fun write(file: String, key: String, value: PrefValue?) {
            val values = files.getOrPut(file) { mutableMapOf() }
            if (value == null) values.remove(key) else values[key] = value
        }

        override suspend fun clear(file: String) {
            files[file]?.clear()
        }
    }

    private val prefs = FakePrefs().apply {
        files["settings"] = mutableMapOf(
            "dark" to PrefValue.BooleanValue(true),
            "launches" to PrefValue.IntValue(3),
            "name" to PrefValue.StringValue("Ann"),
        )
        files["cache"] = mutableMapOf("tags" to PrefValue.StringSetValue(setOf("b", "a")))
    }
    private var prefsEnabled = true
    private var dataStoreRegistered = false
    private val dataStore = FakePrefs().apply {
        files["settings"] = mutableMapOf(
            "ratio" to PrefValue.DoubleValue(0.5),
            "avatar" to PrefValue.BytesValue(byteArrayOf(1, 2, 3)),
        )
    }
    private var dataStoreJournal: String? = null
    private val dataStoreEditor = StorageEditor(dataStore, loadJournal = { dataStoreJournal }, saveJournal = { dataStoreJournal = it })
    private var journal: String? = null
    private var editor = newEditor()
    private val temporary = TemporaryRuleSource()
    private var presetsText: String? = null
    private val control = BoggartControl(
        BoggartEngine(RuleRepository(listOf(temporary))),
        temporary,
        storage = {
            buildMap {
                if (prefsEnabled) put(StorageKind.SHARED_PREFERENCES, editor)
                if (dataStoreRegistered) put(StorageKind.DATA_STORE, dataStoreEditor)
            }
        },
        storagePresets = { presetsText?.let(StoragePresetsJson::parse).orEmpty() },
    )

    /** 앱을 다시 시작한 것처럼 기록 파일에서 새로 읽는 편집기. */
    private fun newEditor() = StorageEditor(prefs, loadJournal = { journal }, saveJournal = { journal = it })

    private suspend fun call(method: String, target: String, body: String? = null) = control.handle(ControlRequest(method, target, body))

    private suspend fun ok(method: String, target: String, body: String? = null): JsonObject {
        val response = call(method, target, body)
        assertEquals(200, response.status, response.bodyText())
        return response.body
    }

    private suspend fun failure(status: Int, method: String, target: String, body: String? = null): String {
        val response = call(method, target, body)
        assertEquals(status, response.status, response.bodyText())
        return response.body.getValue("error").jsonObject.getValue("code").jsonPrimitive.content
    }

    @Test
    fun `list shows every file with typed values in name order`() = runTest {
        val storage = ok("GET", "/storage").getValue("storage").jsonArray.single().jsonObject
        assertEquals("sharedPreferences", storage.getValue("kind").jsonPrimitive.content)
        val files = storage.getValue("files").jsonArray.map { it.jsonObject }
        assertEquals(listOf("cache", "settings"), files.map { it.getValue("name").jsonPrimitive.content })
        assertEquals(
            """{"name":"cache","encrypted":false,"values":{"tags":{"type":"stringSet","value":["a","b"]}}}""",
            files[0].toString(),
        )
        val values = files[1].getValue("values").jsonObject
        assertEquals(listOf("dark", "launches", "name"), values.keys.toList())
        assertEquals("""{"type":"int","value":3}""", values.getValue("launches").toString())
    }

    @Test
    fun `get one file and an unknown one`() = runTest {
        val file = ok("GET", "/storage/sharedPreferences/settings").getValue("file").jsonObject
        assertEquals("settings", file.getValue("name").jsonPrimitive.content)
        assertEquals("FILE_NOT_FOUND", failure(404, "GET", "/storage/sharedPreferences/nope"))
    }

    @Test
    fun `put keeps the type of an existing key`() = runTest {
        val result = ok("PUT", "/storage/sharedPreferences/settings/launches", """{"value":0}""")
        assertFalse(result.getValue("created").jsonPrimitive.boolean)
        assertEquals("""{"type":"int","value":3}""", result.getValue("previous").toString())
        assertEquals(PrefValue.IntValue(0), prefs.files.getValue("settings")["launches"])
    }

    @Test
    fun `put creates a key or a file with an explicit type`() = runTest {
        assertEquals("BAD_REQUEST", failure(400, "PUT", "/storage/sharedPreferences/settings/token", """{"value":"x"}"""))
        val result = ok("PUT", "/storage/sharedPreferences/session/token", """{"type":"string","value":"expired"}""")
        assertTrue(result.getValue("created").jsonPrimitive.boolean)
        assertEquals(JsonNull, result["previous"])
        assertEquals(mapOf<String, PrefValue>("token" to PrefValue.StringValue("expired")), prefs.files.getValue("session"))

        ok("PUT", "/storage/sharedPreferences/session/seen", """{"type":"stringSet","value":["x","y"]}""")
        ok("PUT", "/storage/sharedPreferences/session/at", """{"type":"long","value":1700000000000}""")
        ok("PUT", "/storage/sharedPreferences/session/ratio", """{"type":"float","value":2}""")
        val session = prefs.files.getValue("session")
        assertEquals(PrefValue.StringSetValue(setOf("x", "y")), session["seen"])
        assertEquals(PrefValue.LongValue(1_700_000_000_000), session["at"])
        assertEquals(PrefValue.FloatValue(2f), session["ratio"])
    }

    @Test
    fun `put refuses a different type and values that don't fit`() = runTest {
        assertEquals("TYPE_MISMATCH", failure(409, "PUT", "/storage/sharedPreferences/settings/launches", """{"type":"string","value":"3"}"""))
        listOf(
            "launches" to """{"value":1.5}""",
            "launches" to """{"value":3000000000}""",
            "launches" to """{"value":"3"}""",
            "dark" to """{"value":"true"}""",
            "name" to """{"value":7}""",
            "name" to """{"value":null}""",
            "name" to """{"value":"x","extra":1}""",
            "new" to """{"type":"double","value":1}""",
        ).forEach { (key, body) -> assertEquals("BAD_REQUEST", failure(400, "PUT", "/storage/sharedPreferences/settings/$key", body), body) }
        assertEquals(PrefValue.IntValue(3), prefs.files.getValue("settings")["launches"])
    }

    @Test
    fun `delete a key and clear a file`() = runTest {
        val deleted = ok("DELETE", "/storage/sharedPreferences/settings/dark")
        assertEquals("""{"type":"boolean","value":true}""", deleted.getValue("deleted").toString())
        assertFalse("dark" in prefs.files.getValue("settings"))
        assertEquals("KEY_NOT_FOUND", failure(404, "DELETE", "/storage/sharedPreferences/settings/dark"))

        assertEquals(2, ok("DELETE", "/storage/sharedPreferences/settings").getValue("removed").jsonPrimitive.int)
        assertTrue(prefs.files.getValue("settings").isEmpty())
        assertEquals("FILE_NOT_FOUND", failure(404, "DELETE", "/storage/sharedPreferences/nope"))
    }

    @Test
    fun `keys with slashes are percent-encoded`() = runTest {
        ok("PUT", "/storage/sharedPreferences/settings/flags%2Fnew_home", """{"type":"boolean","value":true}""")
        assertEquals(PrefValue.BooleanValue(true), prefs.files.getValue("settings")["flags/new_home"])
        assertEquals("BAD_REQUEST", failure(400, "GET", "/storage/sharedPreferences/a%2Fb"))
    }

    @Test
    fun `encrypted files can be read but not changed`() = runTest {
        prefs.files["secure"] = mutableMapOf(
            "__androidx_security_crypto_encrypted_prefs_key_keyset__" to PrefValue.StringValue("keyset"),
            "AX3f" to PrefValue.StringValue("cipher"),
        )
        val file = ok("GET", "/storage/sharedPreferences/secure").getValue("file").jsonObject
        assertTrue(file.getValue("encrypted").jsonPrimitive.boolean)
        assertEquals("READ_ONLY", failure(409, "PUT", "/storage/sharedPreferences/secure/AX3f", """{"value":"x"}"""))
        assertEquals("READ_ONLY", failure(409, "DELETE", "/storage/sharedPreferences/secure/AX3f"))
        assertEquals("READ_ONLY", failure(409, "DELETE", "/storage/sharedPreferences/secure"))
    }

    @Test
    fun `turned off or not provided`() = runTest {
        prefsEnabled = false
        assertEquals("[]", ok("GET", "/storage").getValue("storage").toString())
        assertEquals("STORAGE_DISABLED", failure(409, "GET", "/storage/sharedPreferences/settings"))
        assertEquals("STORAGE_DISABLED", failure(409, "GET", "/storage/dataStore/settings"))
        assertEquals("BAD_REQUEST", failure(400, "GET", "/storage/files/settings"))
        assertEquals("STORAGE_DISABLED", failure(409, "PUT", "/storage/sharedPreferences/settings/dark", """{"value":false}"""))
    }

    @Test
    fun `restore puts back changed, created, deleted and cleared keys`() = runTest {
        ok("PUT", "/storage/sharedPreferences/settings/launches", """{"value":99}""")
        ok("PUT", "/storage/sharedPreferences/settings/launches", """{"value":100}""")
        ok("PUT", "/storage/sharedPreferences/settings/token", """{"type":"string","value":"expired"}""")
        ok("DELETE", "/storage/sharedPreferences/settings/dark")
        ok("DELETE", "/storage/sharedPreferences/cache")

        val changes = ok("GET", "/storage").getValue("changes").jsonArray.map { it.jsonObject }
        assertEquals(listOf("launches", "token", "dark", "tags"), changes.map { it.getValue("key").jsonPrimitive.content })
        assertEquals(
            """{"kind":"sharedPreferences","file":"settings","key":"launches","original":{"type":"int","value":3},"current":{"type":"int","value":100}}""",
            changes[0].toString(),
        )
        assertEquals(JsonNull, changes[1]["original"])

        val restored = ok("POST", "/storage/restore").getValue("restored").jsonArray
        assertEquals(4, restored.size)
        assertEquals(
            mapOf<String, PrefValue>(
                "dark" to PrefValue.BooleanValue(true),
                "launches" to PrefValue.IntValue(3),
                "name" to PrefValue.StringValue("Ann"),
            ),
            prefs.files.getValue("settings"),
        )
        assertEquals(mapOf<String, PrefValue>("tags" to PrefValue.StringSetValue(setOf("a", "b"))), prefs.files.getValue("cache"))
        assertTrue(ok("GET", "/storage").getValue("changes").jsonArray.isEmpty())
        assertEquals(null, journal)
    }

    @Test
    fun `writing the original value back forgets the change`() = runTest {
        ok("PUT", "/storage/sharedPreferences/settings/launches", """{"value":0}""")
        ok("PUT", "/storage/sharedPreferences/settings/launches", """{"value":3}""")
        ok("PUT", "/storage/sharedPreferences/settings/name", """{"value":"Ann"}""")
        ok("PUT", "/storage/sharedPreferences/session/token", """{"type":"string","value":"x"}""")
        ok("DELETE", "/storage/sharedPreferences/session/token")
        assertTrue(ok("GET", "/storage").getValue("changes").jsonArray.isEmpty())
        assertEquals(null, journal)
    }

    @Test
    fun `changes survive an app restart`() = runTest {
        ok("PUT", "/storage/sharedPreferences/settings/launches", """{"value":99}""")
        prefs.files.getValue("settings")["launches"] = PrefValue.IntValue(100) // 앱이 다시 시작하며 1을 더했다
        editor = newEditor()
        val restored = ok("POST", "/storage/restore").getValue("restored").jsonArray.single().jsonObject
        assertEquals("""{"type":"int","value":100}""", restored.getValue("current").toString())
        assertEquals(PrefValue.IntValue(3), prefs.files.getValue("settings")["launches"])
    }

    @Test
    fun `an unreadable journal is dropped`() = runTest {
        journal = "{not json"
        editor = newEditor()
        assertTrue(ok("GET", "/storage").getValue("changes").jsonArray.isEmpty())
        ok("PUT", "/storage/sharedPreferences/settings/launches", """{"value":0}""")
        assertEquals(1, ok("GET", "/storage").getValue("changes").jsonArray.size)
    }

    @Test
    fun `reset restores prefs`() = runTest {
        ok("PUT", "/storage/sharedPreferences/settings/dark", """{"value":false}""")
        assertEquals(1, ok("POST", "/reset").getValue("storageRestored").jsonPrimitive.int)
        assertEquals(PrefValue.BooleanValue(true), prefs.files.getValue("settings")["dark"])
        prefsEnabled = false
        assertEquals(JsonNull, ok("POST", "/reset")["storageRestored"])
    }

    @Test
    fun `restore one key leaves the others changed`() = runTest {
        ok("PUT", "/storage/sharedPreferences/settings/launches", """{"value":0}""")
        ok("DELETE", "/storage/sharedPreferences/settings/dark")
        assertEquals(PrefChange("settings", "dark", PrefValue.BooleanValue(true), null), editor.restore("settings", "dark"))
        assertEquals(PrefValue.BooleanValue(true), prefs.files.getValue("settings")["dark"])
        assertEquals(listOf("launches"), editor.changes().map { it.key })
        assertEquals(null, editor.restore("settings", "name"))
    }

    @Test
    fun `clearing a file keeps a created key recorded as new`() = runTest {
        ok("PUT", "/storage/sharedPreferences/settings/token", """{"type":"string","value":"x"}""")
        ok("DELETE", "/storage/sharedPreferences/settings")
        // 원래 있던 세 키만 기록에 남고, Boggart가 만든 token은 지운 지금이 원래 상태다.
        assertEquals(setOf("dark", "launches", "name"), editor.changes().map { it.key }.toSet())
        ok("POST", "/storage/restore")
        assertEquals(setOf("dark", "launches", "name"), prefs.files.getValue("settings").keys)
    }

    @Test
    fun `each storage kind is listed and addressed separately`() = runTest {
        dataStoreRegistered = true
        val kinds = ok("GET", "/storage").getValue("storage").jsonArray.map { it.jsonObject.getValue("kind").jsonPrimitive.content }
        assertEquals(listOf("sharedPreferences", "dataStore"), kinds)
        // 같은 파일 이름이어도 저장 방식이 다르면 다른 파일이다.
        val file = ok("GET", "/storage/dataStore/settings").getValue("file").jsonObject.getValue("values").jsonObject
        assertEquals("""{"type":"byteArray","value":"AQID"}""", file.getValue("avatar").toString())

        ok("PUT", "/storage/dataStore/settings/ratio", """{"value":1.25}""")
        assertEquals(PrefValue.DoubleValue(1.25), dataStore.files.getValue("settings")["ratio"])
        assertEquals(PrefValue.IntValue(3), prefs.files.getValue("settings")["launches"])

        val changes = ok("GET", "/storage").getValue("changes").jsonArray.single().jsonObject
        assertEquals("dataStore", changes.getValue("kind").jsonPrimitive.content)
        assertEquals(1, ok("POST", "/reset").getValue("storageRestored").jsonPrimitive.int)
        assertEquals(PrefValue.DoubleValue(0.5), dataStore.files.getValue("settings")["ratio"])
    }

    @Test
    fun `datastore files must be registered and bytes are read-only`() = runTest {
        dataStoreRegistered = true
        assertEquals("FILE_NOT_FOUND", failure(404, "PUT", "/storage/dataStore/other/k", """{"type":"string","value":"x"}"""))
        assertEquals("BAD_REQUEST", failure(400, "PUT", "/storage/dataStore/settings/avatar", """{"value":"AAAA"}"""))
        assertEquals("BAD_REQUEST", failure(400, "PUT", "/storage/sharedPreferences/settings/ratio", """{"type":"double","value":1.5}"""))
        ok("PUT", "/storage/dataStore/settings/precise", """{"type":"double","value":0.1}""")

        // 지운 바이트 배열은 기록에서 되살아난다(앱을 다시 시작해도).
        ok("DELETE", "/storage/dataStore/settings/avatar")
        val restarted = StorageEditor(dataStore, loadJournal = { dataStoreJournal }, saveJournal = { dataStoreJournal = it })
        restarted.restore()
        assertEquals(PrefValue.BytesValue(byteArrayOf(1, 2, 3)), dataStore.files.getValue("settings")["avatar"])
        assertEquals(null, dataStore.files.getValue("settings")["precise"])
    }

    /** DataStore처럼 등록된 파일만 다루고, 없는 파일은 IllegalArgumentException으로 거절하는 저장소. */
    private class RegisteredOnly(val files: MutableMap<String, MutableMap<String, PrefValue>>) : StorageBackend {
        override suspend fun files(): List<String> = files.keys.sorted()

        override suspend fun read(file: String): Map<String, PrefValue> = registered(file).toMap()

        override suspend fun write(file: String, key: String, value: PrefValue?) {
            if (value == null) registered(file).remove(key) else registered(file)[key] = value
        }

        override suspend fun clear(file: String) = registered(file).clear()

        private fun registered(file: String) = files[file] ?: throw IllegalArgumentException("No DataStore is registered as '$file'")
    }

    @Test
    fun `changes in a datastore that isn't registered yet wait until it is`() = runTest {
        val a = mutableMapOf<String, PrefValue>("x" to PrefValue.IntValue(1))
        val b = mutableMapOf<String, PrefValue>("y" to PrefValue.IntValue(2))
        var journal: String? = null
        val before = StorageEditor(RegisteredOnly(mutableMapOf("a" to a, "b" to b)), { journal }, { journal = it })
        before.write("a", "x", PrefValue.IntValue(10))
        before.write("b", "y", PrefValue.IntValue(20))

        // 앱을 다시 시작했고, 아직 "a"만 처음 읽혀 등록됐다(위임 프로퍼티는 처음 읽을 때 등록한다).
        val registry = mutableMapOf<String, MutableMap<String, PrefValue>>("a" to a)
        val after = StorageEditor(RegisteredOnly(registry), { journal }, { journal = it })
        assertEquals(listOf("a"), after.changes().map { it.file })
        assertEquals(listOf("a"), after.restore().map { it.file })
        assertEquals(PrefValue.IntValue(1), a["x"])
        assertEquals(PrefValue.IntValue(20), b["y"])

        // "b"가 등록되면 남겨 둔 기록으로 되돌릴 수 있다.
        registry["b"] = b
        assertEquals(listOf("b"), after.restore().map { it.file })
        assertEquals(PrefValue.IntValue(2), b["y"])
        assertEquals(null, journal)
    }

    @Test
    fun `presets are listed with storage and applied by id`() = runTest {
        presetsText = """{"version":1,"presets":[{"id":"fresh","name":"Fresh","description":"First launch",
            "values":{"sharedPreferences":{"settings":{"launches":{"type":"int","value":0},"name":null}}}}]}"""
        val listed = ok("GET", "/storage")
        assertEquals(
            """[{"id":"fresh","name":"Fresh","description":"First launch","count":2}]""",
            listed.getValue("presets").toString(),
        )
        assertFalse("presetsError" in listed)

        val applied = ok("POST", "/storage/presets/fresh")
        assertEquals("fresh", applied.getValue("preset").jsonPrimitive.content)
        assertEquals(
            """[{"kind":"sharedPreferences","file":"settings","key":"launches","previous":{"type":"int","value":3},"value":{"type":"int","value":0}},""" +
                """{"kind":"sharedPreferences","file":"settings","key":"name","previous":{"type":"string","value":"Ann"},"value":null}]""",
            applied.getValue("applied").toString(),
        )
        assertEquals(2, ok("GET", "/storage").getValue("changes").jsonArray.size)
        ok("POST", "/storage/restore")
        assertEquals(PrefValue.IntValue(3), prefs.files.getValue("settings")["launches"])
    }

    @Test
    fun `preset errors`() = runTest {
        assertEquals("[]", ok("GET", "/storage").getValue("presets").toString())
        assertEquals("PRESET_NOT_FOUND", failure(404, "POST", "/storage/presets/nope"))

        presetsText = """{"version":1,"presets":[{"id":"typed","values":{"sharedPreferences":{"settings":{"launches":{"type":"string","value":"0"}}}}}]}"""
        assertEquals("PRESET_NOT_APPLIED", failure(409, "POST", "/storage/presets/typed"))
        assertEquals(PrefValue.IntValue(3), prefs.files.getValue("settings")["launches"])

        presetsText = """{"version":2,"presets":[]}"""
        val listed = ok("GET", "/storage")
        assertEquals("[]", listed.getValue("presets").toString())
        assertTrue("version" in listed.getValue("presetsError").jsonPrimitive.content)
        assertEquals("INVALID_PRESETS", failure(409, "POST", "/storage/presets/typed"))
    }
}
