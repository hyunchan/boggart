package io.github.hyunchan.boggart

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile

/**
 * 캡처된 요청·응답 한 쌍.
 *
 * @property originalResponse 실제 서버 응답. 실제 호출이 없었으면(Replaced, Failed) null.
 * @property deliveredResponse 앱에 전달된 응답. 에러를 유발했거나(Failed) 실제 호출이 실패했으면 null.
 * @property error 실제 호출이 던진 예외의 `toString()`. 성공했으면 null.
 * @property timestampMs 앱이 응답을 받은(또는 실패를 받은) 시각. 지연·실제 호출이 끝난 뒤다. 기록 순서도 이 시각 순서다.
 * @property step [Override.Sequence] 규칙이 적용했을 때 쓴 단계(0부터). 순차 응답이 아니면 null.
 * @property startedAtMs 앱이 요청을 보낸 시각(엔진이 요청을 받은 때). `timestampMs - startedAtMs`가 지연을 포함한 걸린 시간이다.
 */
public data class Exchange(
    val id: Long,
    val timestampMs: Long,
    val request: BoggartRequest,
    val originalResponse: BoggartResponse?,
    val deliveredResponse: BoggartResponse?,
    val provenance: Provenance,
    val appliedRuleId: String?,
    val error: String? = null,
    val step: Int? = null,
    val startedAtMs: Long = timestampMs,
)

/** 용량 제한 링 버퍼. [exchanges]는 오래된 것부터 시간순이다. */
public class ExchangeLog(capacity: Int = DEFAULT_CAPACITY) {
    // 잠금 없이 불변 목록을 compareAndSet으로 바꾼다. 추가할 때마다 목록을 복사하는 비용은 예전(버퍼를 toList)과 같다.
    private val state = MutableStateFlow<List<Exchange>>(emptyList())

    public val exchanges: StateFlow<List<Exchange>> = state.asStateFlow()

    /** 줄이면 오래된 항목부터 버린다. */
    @Volatile
    public var capacity: Int = capacity
        set(value) {
            require(value > 0) { "capacity must be > 0" }
            field = value
            state.update { it.trimmed(value) }
        }

    init {
        require(capacity > 0) { "capacity must be > 0" }
    }

    public fun add(exchange: Exchange) {
        state.update { (it + exchange).trimmed(capacity) }
    }

    public fun clear() {
        state.value = emptyList()
    }

    private fun List<Exchange>.trimmed(max: Int): List<Exchange> = if (size > max) takeLast(max) else this

    public companion object {
        public const val DEFAULT_CAPACITY: Int = 200
    }
}
