package io.github.hyunchan.boggart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PercentEncodingTest {
    @Test
    fun `decodes utf-8 bytes and pluses`() {
        assertEquals("a b+€", PercentEncoding.decode("a%20b+%E2%82%ac", plusIsSpace = false, lenient = false))
        assertEquals("a b c", PercentEncoding.decode("a%20b+c", plusIsSpace = true, lenient = false))
        assertEquals("a+b", PercentEncoding.decode("a+b", plusIsSpace = false, lenient = false))
        assertEquals("plain", PercentEncoding.decode("plain", plusIsSpace = true, lenient = false))
    }

    @Test
    fun `a broken percent is rejected or kept as it is`() {
        for (text in listOf("100%", "%4", "%G1", "%-1", "%+1")) {
            assertNull(PercentEncoding.decode(text, plusIsSpace = false, lenient = false), text)
        }
        assertEquals("100%", PercentEncoding.decode("100%", plusIsSpace = true, lenient = true))
        // 깨진 %만 그대로 두고 나머지는 디코딩한다.
        assertEquals("50% off €", PercentEncoding.decode("50%+off+%E2%82%AC", plusIsSpace = true, lenient = true))
    }

    @Test
    fun `encodes everything outside the unreserved set`() {
        assertEquals("a%2Fb%20%E2%82%AC-._~", PercentEncoding.encode("a/b €-._~"))
        val text = "키/값 ?&=+%"
        assertEquals(text, PercentEncoding.decode(PercentEncoding.encode(text), plusIsSpace = true, lenient = false))
    }

    @Test
    fun `url query keeps a broken percent instead of the whole value`() {
        val url = BoggartUrl.parse("https://a.io/p?q=50%+off&name=%ED%82%A4&raw=100%")
        assertEquals("50% off", url.queryParameter("q"))
        assertEquals("키", url.queryParameter("name"))
        assertEquals("100%", url.queryParameter("raw"))
    }
}
