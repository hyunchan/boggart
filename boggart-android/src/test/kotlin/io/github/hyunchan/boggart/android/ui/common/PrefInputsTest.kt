package io.github.hyunchan.boggart.android.ui.common

import io.github.hyunchan.boggart.control.PrefValue
import kotlin.test.Test
import kotlin.test.assertEquals

class PrefInputsTest {
    private fun ok(value: PrefValue) = PrefInputs.Result.Ok(value)

    private fun invalid(error: PrefInputError) = PrefInputs.Result.Invalid(error)

    @Test
    fun `parse keeps the type of the value being edited`() {
        assertEquals(ok(PrefValue.StringValue(" a b ")), PrefInputs.parse(PrefValue.StringValue("x"), " a b "))
        assertEquals(ok(PrefValue.IntValue(-3)), PrefInputs.parse(PrefValue.IntValue(0), " -3 "))
        assertEquals(invalid(PrefInputError.NotInt), PrefInputs.parse(PrefValue.IntValue(0), "3000000000"))
        assertEquals(invalid(PrefInputError.NotInt), PrefInputs.parse(PrefValue.IntValue(0), "1.5"))
        assertEquals(ok(PrefValue.LongValue(3_000_000_000)), PrefInputs.parse(PrefValue.LongValue(0), "3000000000"))
        assertEquals(invalid(PrefInputError.NotLong), PrefInputs.parse(PrefValue.LongValue(0), ""))
        assertEquals(ok(PrefValue.FloatValue(1.5f)), PrefInputs.parse(PrefValue.FloatValue(0f), "1.5"))
        assertEquals(invalid(PrefInputError.NotFloat), PrefInputs.parse(PrefValue.FloatValue(0f), "NaN"))
        assertEquals(ok(PrefValue.BooleanValue(false)), PrefInputs.parse(PrefValue.BooleanValue(true), "false"))
    }

    @Test
    fun `string sets are one item per line without blank lines`() {
        assertEquals(ok(PrefValue.StringSetValue(setOf("a", " b"))), PrefInputs.parse(PrefValue.StringSetValue(emptySet()), "a\n\n b\na\n"))
        assertEquals(ok(PrefValue.StringSetValue(emptySet())), PrefInputs.parse(PrefValue.StringSetValue(setOf("a")), ""))
        assertEquals("a\nb", PrefInputs.text(PrefValue.StringSetValue(setOf("b", "a"))))
    }

    @Test
    fun `preview tells strings from numbers`() {
        assertEquals("\"3\"", PrefInputs.preview(PrefValue.StringValue("3")))
        assertEquals("3", PrefInputs.preview(PrefValue.IntValue(3)))
        assertEquals("true", PrefInputs.preview(PrefValue.BooleanValue(true)))
        assertEquals("[a, b]", PrefInputs.preview(PrefValue.StringSetValue(setOf("b", "a"))))
    }

    @Test
    fun `new keys need a name that isn't taken`() {
        assertEquals(PrefKeyError.Empty, PrefInputs.keyError("", listOf("a")))
        assertEquals(PrefKeyError.Exists, PrefInputs.keyError("a", listOf("a")))
        assertEquals(null, PrefInputs.keyError("b", listOf("a")))
        assertEquals(PrefValue.LongValue(0), PrefInputs.blank("long"))
        assertEquals(PrefValue.StringValue(""), PrefInputs.blank("string"))
    }
}
