package io.github.hyunchan.boggart.room

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WithBoggartTest {
    @Test
    fun `the default name is the database file name`() {
        assertEquals("app.db", fileName("app.db"))
        assertEquals("app.db", fileName("/data/user/0/com.example/databases/app.db"))
        assertNull(fileName(null))
        assertNull(fileName("/data/"))
    }
}
