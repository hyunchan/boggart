package io.github.hyunchan.boggart

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ExchangeLogTest {
    private val request = BoggartRequest("GET", "https://a.io/")
    private fun exchange(id: Long) = Exchange(id, id, request, null, null, Provenance.Original, null)

    @Test
    fun `drops oldest when over capacity`() {
        val log = ExchangeLog(capacity = 3)
        (1L..5L).forEach { log.add(exchange(it)) }
        assertEquals(listOf(3L, 4L, 5L), log.exchanges.value.map { it.id })
    }

    @Test
    fun `shrinking capacity trims`() {
        val log = ExchangeLog(capacity = 5)
        (1L..5L).forEach { log.add(exchange(it)) }
        log.capacity = 2
        assertEquals(listOf(4L, 5L), log.exchanges.value.map { it.id })
        log.clear()
        assertTrue(log.exchanges.value.isEmpty())
    }

    @Test
    fun `concurrent adds lose nothing and keep the newest`() {
        val log = ExchangeLog(capacity = 10_000)
        (0 until 8).map { t -> thread { (0 until 500).forEach { log.add(exchange(t * 1_000L + it)) } } }.forEach { it.join() }
        assertEquals(4_000, log.exchanges.value.size)
        assertEquals(4_000, log.exchanges.value.map { it.id }.toSet().size)

        log.capacity = 100
        (0 until 8).map { thread { repeat(500) { _ -> log.add(exchange(-1)) } } }.forEach { it.join() }
        assertEquals(100, log.exchanges.value.size)
    }

    @Test
    fun `engine gives every captured call its own id under concurrency`() = runTest {
        val log = ExchangeLog(capacity = 10_000)
        val engine = BoggartEngine(RuleRepository(listOf(TemporaryRuleSource())), log)
        val response = BoggartResponse(200)
        withContext(Dispatchers.Default) {
            List(2_000) {
                async {
                    val decision = engine.beforeRequest(request)
                    engine.afterResponse(request, response, decision)
                }
            }.awaitAll()
        }
        assertEquals((1L..2_000L).toList(), log.exchanges.value.map { it.id }.sorted())
    }

    @Test
    fun `capacity must be positive`() {
        assertFailsWith<IllegalArgumentException> { ExchangeLog(capacity = 0) }
    }
}
