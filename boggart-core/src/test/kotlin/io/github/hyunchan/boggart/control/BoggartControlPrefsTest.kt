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
    private val temporary = TemporaryRuleSource()
    private val control = BoggartControl(
        BoggartEngine(RuleRepository(listOf(temporary))),
        temporary,
        prefs = { prefs.takeIf { prefsEnabled } },
    )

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
}
