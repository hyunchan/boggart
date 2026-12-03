package io.github.hyunchan.boggart.android.ui.calllist
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.github.hyunchan.boggart.Mode
import io.github.hyunchan.boggart.android.ui.common.BoggartTheme
import io.github.hyunchan.boggart.android.ui.common.PREVIEW_LIST_CALLS
import io.github.hyunchan.boggart.android.ui.home.HomeContent
import io.github.hyunchan.boggart.android.ui.home.HomeTab

@Composable
private fun CallListPreviewBody(mode: Mode, delayMs: Long = 0) {
    BoggartTheme {
        HomeContent(HomeTab.Network, HomeTab.entries, onTab = {}, onBack = {}) { _, modifier ->
            CallListContent(
                PREVIEW_LIST_CALLS,
                mode,
                delayMs,
                activeRules = 2,
                onOpenCall = {},
                onOpenRules = {},
                onMode = {},
                onDelay = {},
                onClear = {},
                modifier = modifier,
            )
        }
    }
}

@Preview(name = "홈 · 네트워크 탭 · 라이트", widthDp = 380, heightDp = 720)
@Composable
private fun CallListPreviewLight() {
    CallListPreviewBody(Mode.Active)
}

@Preview(name = "홈 · 네트워크 탭 · 다크 · 오프라인", widthDp = 380, heightDp = 720, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CallListPreviewDarkOffline() {
    CallListPreviewBody(Mode.Offline)
}

@Preview(name = "홈 · 네트워크 탭 · 라이트 · 지연 3초", widthDp = 360, heightDp = 720)
@Composable
private fun CallListPreviewDelay() {
    CallListPreviewBody(Mode.Active, delayMs = 3_000)
}
