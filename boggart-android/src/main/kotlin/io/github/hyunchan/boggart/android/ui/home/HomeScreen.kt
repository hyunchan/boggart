@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.hyunchan.boggart.android.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import io.github.hyunchan.boggart.android.R
import io.github.hyunchan.boggart.android.ui.calllist.CallListScreen
import io.github.hyunchan.boggart.android.ui.common.BackButton
import io.github.hyunchan.boggart.android.ui.common.LocalBoggartStore
import io.github.hyunchan.boggart.android.ui.prefs.StorageScreen

/**
 * 홈의 영역. 영역은 서로 같은 위계라 탭으로 오가고, 영역 안의 설정(네트워크의 모드·규칙 등)은 그 탭 안에 둔다.
 * 저장소는 저장 방식(SharedPreferences·DataStore·데이터베이스)을 탭이 아니라 탭 안의 섹션으로 나눈다.
 */
internal enum class HomeTab { Network, Storage }

/** 첫 화면. 제목 아래 영역 탭을 두고 고른 영역의 목록을 그린다. */
@Composable
internal fun HomeScreen(
    initialTab: HomeTab,
    onBack: () -> Unit,
    onOpenCall: (Long) -> Unit,
    onOpenRules: () -> Unit,
    onOpenStorageFile: (kind: String, name: String) -> Unit,
    onOpenDatabase: (name: String) -> Unit,
) {
    // 저장소에 켜진 저장 방식도 등록한 데이터베이스도 없으면(preferences = false) 영역이 하나라 탭을 두지 않는다.
    val store = LocalBoggartStore.current
    val storageAvailable = store.storage.isNotEmpty() || store.databases != null
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    val snackbar = remember { SnackbarHostState() }
    HomeContent(
        tab = if (storageAvailable) tab else HomeTab.Network,
        tabs = if (storageAvailable) HomeTab.entries else emptyList(),
        onTab = { tab = it },
        onBack = onBack,
        snackbar = snackbar,
    ) { selected, modifier ->
        when (selected) {
            HomeTab.Network -> CallListScreen(onOpenCall = onOpenCall, onOpenRules = onOpenRules, modifier = modifier)
            HomeTab.Storage -> StorageScreen(
                onOpenFile = onOpenStorageFile,
                onOpenDatabase = onOpenDatabase,
                snackbar = snackbar,
                modifier = modifier,
            )
        }
    }
}

/**
 * 홈의 틀. 툴바는 제목 줄과 탭 줄 두 줄이다. 탭이 비어 있으면 제목 줄만 둔다.
 * 본문은 [content]가 그린다(미리보기는 상태 없는 Content를 넣는다).
 */
@Composable
internal fun HomeContent(
    tab: HomeTab,
    tabs: List<HomeTab>,
    onTab: (HomeTab) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    content: @Composable (HomeTab, Modifier) -> Unit,
) {
    // 맨 위에서는 본문과 같은 색으로 평평하다가, 내용이 밑으로 지나가면 surfaceContainer로 바뀌어 경계를 드러낸다.
    // 두 줄이 한 덩어리로 보이게 제목 줄과 탭 줄이 같은 바탕색을 쓴다.
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val scrolled = scrollBehavior.state.overlappedFraction > 0.01f
    val barColor by animateColorAsState(
        if (scrolled) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface,
        label = "homeBar",
    )
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            Column(modifier = Modifier.background(barColor)) {
                TopAppBar(
                    scrollBehavior = scrollBehavior,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
                    title = { Text(stringResource(R.string.boggart_app_name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    // 첫 화면이지만 버블에서 들어온 사용자가 앱으로 돌아갈 길을 화면에서도 보이게 한다.
                    navigationIcon = { BackButton(onBack) },
                )
                if (tabs.isNotEmpty()) {
                    PrimaryTabRow(selectedTabIndex = tabs.indexOf(tab).coerceAtLeast(0), containerColor = Color.Transparent) {
                        tabs.forEach { item ->
                            Tab(selected = item == tab, onClick = { onTab(item) }, text = { Text(item.label(), maxLines = 1) })
                        }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        content(tab, Modifier.fillMaxSize().padding(padding))
    }
}

@Composable
private fun HomeTab.label(): String = stringResource(
    when (this) {
        HomeTab.Network -> R.string.boggart_tab_network
        HomeTab.Storage -> R.string.boggart_tab_storage
    },
)
