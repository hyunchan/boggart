package io.github.hyunchan.boggart.android.ui.calllist

import io.github.hyunchan.boggart.Mode
import io.github.hyunchan.boggart.android.ui.common.FakeBoggartStore
import io.github.hyunchan.boggart.android.ui.common.MainDispatcherExtension
import io.github.hyunchan.boggart.android.ui.common.delaySeconds
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.test.Test
import kotlin.test.assertEquals

@ExtendWith(MainDispatcherExtension::class)
class CallListViewModelTest {
    private val store = FakeBoggartStore()

    @Test
    fun `delay set from the tab or remotely shows in state`() = runTest {
        val vm = CallListViewModel(store)
        assertEquals(0, vm.state.value.delayMs)
        vm.onIntent(CallListIntent.SetDelay(3_000))
        assertEquals(3_000, store.delayMs.value)
        assertEquals(3_000, vm.state.value.delayMs)
        // 원격 제어가 엔진 값을 바꿔도 따라간다.
        store.delayMs.value = 2_500
        assertEquals(2_500, vm.state.value.delayMs)
        vm.onIntent(CallListIntent.SetMode(Mode.Offline))
        assertEquals(Mode.Offline, vm.state.value.mode)
    }

    @Test
    fun `delay seconds drop a whole second fraction`() {
        assertEquals("3", delaySeconds(3_000))
        assertEquals("2.5", delaySeconds(2_500))
        assertEquals("0.3", delaySeconds(300))
    }
}
