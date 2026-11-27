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

class BoggartControlPrefsTest {
    private class FakePrefs : ControlPrefsStore {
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
    private var journal: String? = null
    private var editor = newEditor()
    private val temporary = TemporaryRuleSource()
    private val control = BoggartControl(
        BoggartEngine(RuleRepository(listOf(temporary))),
        temporary,
        prefs = { editor.takeIf { prefsEnabled } },
    )

    /** 앱을 다시 시작한 것처럼 기록 파일에서 새로 읽는 편집기. */
    private fun newEditor() = PrefsEditor(prefs, loadJournal = { journal }, saveJournal = { journal = it })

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
        val files = ok("GET", "/prefs").getValue("files").jsonArray.map { it.jsonObject }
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
        val file = ok("GET", "/prefs/settings").getValue("file").jsonObject
        assertEquals("settings", file.getValue("name").jsonPrimitive.content)
        assertEquals("PREFS_NOT_FOUND", failure(404, "GET", "/prefs/nope"))
    }

    @Test
    fun `put keeps the type of an existing key`() = runTest {
        val result = ok("PUT", "/prefs/settings/launches", """{"value":0}""")
        assertFalse(result.getValue("created").jsonPrimitive.boolean)
        assertEquals("""{"type":"int","value":3}""", result.getValue("previous").toString())
        assertEquals(PrefValue.IntValue(0), prefs.files.getValue("settings")["launches"])
    }

    @Test
    fun `put creates a key or a file with an explicit type`() = runTest {
        assertEquals("BAD_REQUEST", failure(400, "PUT", "/prefs/settings/token", """{"value":"x"}"""))
        val result = ok("PUT", "/prefs/session/token", """{"type":"string","value":"expired"}""")
        assertTrue(result.getValue("created").jsonPrimitive.boolean)
        assertEquals(JsonNull, result["previous"])
        assertEquals(mapOf<String, PrefValue>("token" to PrefValue.StringValue("expired")), prefs.files.getValue("session"))

        ok("PUT", "/prefs/session/seen", """{"type":"stringSet","value":["x","y"]}""")
        ok("PUT", "/prefs/session/at", """{"type":"long","value":1700000000000}""")
        ok("PUT", "/prefs/session/ratio", """{"type":"float","value":2}""")
        val session = prefs.files.getValue("session")
        assertEquals(PrefValue.StringSetValue(setOf("x", "y")), session["seen"])
        assertEquals(PrefValue.LongValue(1_700_000_000_000), session["at"])
        assertEquals(PrefValue.FloatValue(2f), session["ratio"])
    }

    @Test
    fun `put refuses a different type and values that don't fit`() = runTest {
        assertEquals("TYPE_MISMATCH", failure(409, "PUT", "/prefs/settings/launches", """{"type":"string","value":"3"}"""))
        listOf(
            "launches" to """{"value":1.5}""",
            "launches" to """{"value":3000000000}""",
            "launches" to """{"value":"3"}""",
            "dark" to """{"value":"true"}""",
            "name" to """{"value":7}""",
            "name" to """{"value":null}""",
            "name" to """{"value":"x","extra":1}""",
            "new" to """{"type":"double","value":1}""",
        ).forEach { (key, body) -> assertEquals("BAD_REQUEST", failure(400, "PUT", "/prefs/settings/$key", body), body) }
        assertEquals(PrefValue.IntValue(3), prefs.files.getValue("settings")["launches"])
    }

    @Test
    fun `delete a key and clear a file`() = runTest {
        val deleted = ok("DELETE", "/prefs/settings/dark")
        assertEquals("""{"type":"boolean","value":true}""", deleted.getValue("deleted").toString())
        assertFalse("dark" in prefs.files.getValue("settings"))
        assertEquals("PREF_NOT_FOUND", failure(404, "DELETE", "/prefs/settings/dark"))

        assertEquals(2, ok("DELETE", "/prefs/settings").getValue("removed").jsonPrimitive.int)
        assertTrue(prefs.files.getValue("settings").isEmpty())
        assertEquals("PREFS_NOT_FOUND", failure(404, "DELETE", "/prefs/nope"))
    }

    @Test
    fun `keys with slashes are percent-encoded`() = runTest {
        ok("PUT", "/prefs/settings/flags%2Fnew_home", """{"type":"boolean","value":true}""")
        assertEquals(PrefValue.BooleanValue(true), prefs.files.getValue("settings")["flags/new_home"])
        assertEquals("BAD_REQUEST", failure(400, "GET", "/prefs/a%2Fb"))
    }

    @Test
    fun `encrypted files can be read but not changed`() = runTest {
        prefs.files["secure"] = mutableMapOf(
            "__androidx_security_crypto_encrypted_prefs_key_keyset__" to PrefValue.StringValue("keyset"),
            "AX3f" to PrefValue.StringValue("cipher"),
        )
        val file = ok("GET", "/prefs/secure").getValue("file").jsonObject
        assertTrue(file.getValue("encrypted").jsonPrimitive.boolean)
        assertEquals("READ_ONLY", failure(409, "PUT", "/prefs/secure/AX3f", """{"value":"x"}"""))
        assertEquals("READ_ONLY", failure(409, "DELETE", "/prefs/secure/AX3f"))
        assertEquals("READ_ONLY", failure(409, "DELETE", "/prefs/secure"))
    }

    @Test
    fun `turned off or not provided`() = runTest {
        prefsEnabled = false
        assertEquals("PREFS_DISABLED", failure(409, "GET", "/prefs"))
        assertEquals("PREFS_DISABLED", failure(409, "PUT", "/prefs/settings/dark", """{"value":false}"""))
    }

    @Test
    fun `restore puts back changed, created, deleted and cleared keys`() = runTest {
        ok("PUT", "/prefs/settings/launches", """{"value":99}""")
        ok("PUT", "/prefs/settings/launches", """{"value":100}""")
        ok("PUT", "/prefs/settings/token", """{"type":"string","value":"expired"}""")
        ok("DELETE", "/prefs/settings/dark")
        ok("DELETE", "/prefs/cache")

        val changes = ok("GET", "/prefs").getValue("changes").jsonArray.map { it.jsonObject }
        assertEquals(listOf("launches", "token", "dark", "tags"), changes.map { it.getValue("key").jsonPrimitive.content })
        assertEquals(
            """{"file":"settings","key":"launches","original":{"type":"int","value":3},"current":{"type":"int","value":100}}""",
            changes[0].toString(),
        )
        assertEquals(JsonNull, changes[1]["original"])

        val restored = ok("POST", "/prefs/restore").getValue("restored").jsonArray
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
        assertTrue(ok("GET", "/prefs").getValue("changes").jsonArray.isEmpty())
        assertEquals(null, journal)
    }

    @Test
    fun `writing the original value back forgets the change`() = runTest {
        ok("PUT", "/prefs/settings/launches", """{"value":0}""")
        ok("PUT", "/prefs/settings/launches", """{"value":3}""")
        ok("PUT", "/prefs/settings/name", """{"value":"Ann"}""")
        ok("PUT", "/prefs/session/token", """{"type":"string","value":"x"}""")
        ok("DELETE", "/prefs/session/token")
        assertTrue(ok("GET", "/prefs").getValue("changes").jsonArray.isEmpty())
        assertEquals(null, journal)
    }

    @Test
    fun `changes survive an app restart`() = runTest {
        ok("PUT", "/prefs/settings/launches", """{"value":99}""")
        prefs.files.getValue("settings")["launches"] = PrefValue.IntValue(100) // 앱이 다시 시작하며 1을 더했다
        editor = newEditor()
        val restored = ok("POST", "/prefs/restore").getValue("restored").jsonArray.single().jsonObject
        assertEquals("""{"type":"int","value":100}""", restored.getValue("current").toString())
        assertEquals(PrefValue.IntValue(3), prefs.files.getValue("settings")["launches"])
    }

    @Test
    fun `an unreadable journal is dropped`() = runTest {
        journal = "{not json"
        editor = newEditor()
        assertTrue(ok("GET", "/prefs").getValue("changes").jsonArray.isEmpty())
        ok("PUT", "/prefs/settings/launches", """{"value":0}""")
        assertEquals(1, ok("GET", "/prefs").getValue("changes").jsonArray.size)
    }

    @Test
    fun `reset restores prefs`() = runTest {
        ok("PUT", "/prefs/settings/dark", """{"value":false}""")
        assertEquals(1, ok("POST", "/reset").getValue("prefsRestored").jsonPrimitive.int)
        assertEquals(PrefValue.BooleanValue(true), prefs.files.getValue("settings")["dark"])
        prefsEnabled = false
        assertEquals(JsonNull, ok("POST", "/reset")["prefsRestored"])
    }

    @Test
    fun `restore one key leaves the others changed`() = runTest {
        ok("PUT", "/prefs/settings/launches", """{"value":0}""")
        ok("DELETE", "/prefs/settings/dark")
        assertEquals(PrefChange("settings", "dark", PrefValue.BooleanValue(true), null), editor.restore("settings", "dark"))
        assertEquals(PrefValue.BooleanValue(true), prefs.files.getValue("settings")["dark"])
        assertEquals(listOf("launches"), editor.changes().map { it.key })
        assertEquals(null, editor.restore("settings", "name"))
    }

    @Test
    fun `clearing a file keeps a created key recorded as new`() = runTest {
        ok("PUT", "/prefs/settings/token", """{"type":"string","value":"x"}""")
        ok("DELETE", "/prefs/settings")
        // 원래 있던 세 키만 기록에 남고, Boggart가 만든 token은 지운 지금이 원래 상태다.
        assertEquals(setOf("dark", "launches", "name"), editor.changes().map { it.key }.toSet())
        ok("POST", "/prefs/restore")
        assertEquals(setOf("dark", "launches", "name"), prefs.files.getValue("settings").keys)
    }
}
