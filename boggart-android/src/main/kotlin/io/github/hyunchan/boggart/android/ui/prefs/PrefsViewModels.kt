package io.github.hyunchan.boggart.android.ui.prefs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.hyunchan.boggart.android.R
import io.github.hyunchan.boggart.android.ui.common.BoggartStore
import io.github.hyunchan.boggart.android.ui.common.UiEffect
import io.github.hyunchan.boggart.android.ui.common.UiMessage
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.PrefsEditor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 파일 목록의 한 줄. [changedCount]는 Boggart가 바꾼 키 수(지운 키 포함). */
internal data class PrefsFileRow(val name: String, val keyCount: Int, val changedCount: Int, val encrypted: Boolean)

internal data class PrefsListState(
    val loading: Boolean = true,
    val files: List<PrefsFileRow> = emptyList(),
    val changedCount: Int = 0,
)

internal sealed interface PrefsListIntent {
    /** 화면에 돌아올 때마다 다시 읽는다. 앱이 그 사이 값을 바꿨을 수 있다. */
    data object Refresh : PrefsListIntent

    /** Boggart가 바꾼 값을 모두 원래대로(리디큘러스). */
    data object RestoreAll : PrefsListIntent
}

/** SharedPreferences 파일 목록. 값은 흐름이 아니라 파일이라, 화면이 보일 때와 편집 뒤에 다시 읽는다. */
internal class PrefsListViewModel(private val store: BoggartStore) : ViewModel() {
    private val effectChannel = Channel<UiEffect>(Channel.BUFFERED)
    val effects: Flow<UiEffect> = effectChannel.receiveAsFlow()

    private val mutableState = MutableStateFlow(PrefsListState())
    val state: StateFlow<PrefsListState> = mutableState.asStateFlow()

    fun onIntent(intent: PrefsListIntent) {
        when (intent) {
            PrefsListIntent.Refresh -> viewModelScope.launch { load() }
            PrefsListIntent.RestoreAll -> viewModelScope.launch {
                try {
                    store.restoreAllPrefs()
                    effectChannel.send(UiEffect.Message(UiMessage(R.string.boggart_riddikulus_done, emptyList())))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    effectChannel.send(UiEffect.Message(UiMessage(R.string.boggart_prefs_failed, listOf(e.message.orEmpty()))))
                }
                load()
            }
        }
    }

    private suspend fun load() {
        val editor = store.prefs ?: return mutableState.update { it.copy(loading = false) }
        try {
            val changes = editor.changes()
            val changedPerFile = changes.groupingBy { it.file }.eachCount()
            val rows = editor.files().sorted().map { name ->
                val values = editor.read(name)
                PrefsFileRow(name, values.size, changedPerFile[name] ?: 0, PrefsEditor.isEncrypted(values))
            }
            mutableState.value = PrefsListState(loading = false, files = rows, changedCount = changes.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mutableState.update { it.copy(loading = false) }
            effectChannel.send(UiEffect.Message(UiMessage(R.string.boggart_prefs_failed, listOf(e.message.orEmpty()))))
        }
    }
}

/**
 * 키 한 줄. [changed]면 Boggart가 바꾼 키이고 [original]은 바꾸기 전 값이다(null이면 원래 없던 키).
 * [value]가 null이면 Boggart가 지운 키다. 되돌릴 수 있게 목록에 남긴다.
 */
internal data class PrefEntry(val key: String, val value: PrefValue?, val changed: Boolean = false, val original: PrefValue? = null)

internal data class PrefsFileState(
    val name: String,
    val loading: Boolean = true,
    val encrypted: Boolean = false,
    val entries: List<PrefEntry> = emptyList(),
)

internal sealed interface PrefsFileIntent {
    data object Refresh : PrefsFileIntent
    data class Save(val key: String, val value: PrefValue) : PrefsFileIntent
    data class Delete(val key: String) : PrefsFileIntent
    data class Add(val key: String, val value: PrefValue) : PrefsFileIntent
    data class Restore(val key: String) : PrefsFileIntent
    data object Clear : PrefsFileIntent
}

/** SharedPreferences 파일 하나의 키와 편집. 쓰기는 앱에 바로 반영되므로 저장 단계가 따로 없다. */
internal class PrefsFileViewModel(private val name: String, private val store: BoggartStore) : ViewModel() {
    private val effectChannel = Channel<UiEffect>(Channel.BUFFERED)
    val effects: Flow<UiEffect> = effectChannel.receiveAsFlow()

    private val mutableState = MutableStateFlow(PrefsFileState(name))
    val state: StateFlow<PrefsFileState> = mutableState.asStateFlow()

    /** 시작할 때만 읽는 값이 있다는 안내는 이 화면에서 처음 저장할 때 한 번만 붙인다. */
    private var hinted = false

    fun onIntent(intent: PrefsFileIntent) {
        when (intent) {
            PrefsFileIntent.Refresh -> viewModelScope.launch { guarded { load() } }
            is PrefsFileIntent.Save -> viewModelScope.launch {
                guarded {
                    store.writePref(name, intent.key, intent.value)
                    load()
                    message(if (hinted) R.string.boggart_prefs_saved else R.string.boggart_prefs_saved_hint)
                    hinted = true
                }
            }
            is PrefsFileIntent.Delete -> viewModelScope.launch {
                guarded {
                    store.writePref(name, intent.key, null)
                    load()
                    message(R.string.boggart_prefs_deleted)
                }
            }
            is PrefsFileIntent.Add -> onIntent(PrefsFileIntent.Save(intent.key, intent.value))
            is PrefsFileIntent.Restore -> viewModelScope.launch {
                guarded {
                    store.restorePref(name, intent.key)
                    load()
                    message(R.string.boggart_prefs_restored)
                }
            }
            PrefsFileIntent.Clear -> viewModelScope.launch {
                guarded {
                    store.clearPrefs(name)
                    load()
                    message(R.string.boggart_prefs_cleared)
                }
            }
        }
    }

    private suspend fun load() {
        val editor = store.prefs ?: return mutableState.update { it.copy(loading = false) }
        val values = editor.read(name)
        val originals = editor.changes().filter { it.file == name }.associate { it.key to it.original }
        // Boggart가 지운 키(원래 있었고 지금 없는 키)도 되돌릴 수 있게 줄로 남긴다.
        val keys = (values.keys + originals.filterValues { it != null }.keys).toSortedSet()
        mutableState.value = PrefsFileState(
            name = name,
            loading = false,
            encrypted = PrefsEditor.isEncrypted(values),
            entries = keys.map { key -> PrefEntry(key, values[key], changed = key in originals, original = originals[key]) },
        )
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mutableState.update { it.copy(loading = false) }
            message(R.string.boggart_prefs_failed, e.message.orEmpty())
        }
    }

    private suspend fun message(res: Int, vararg args: Any) {
        effectChannel.send(UiEffect.Message(UiMessage(res, args.toList())))
    }
}
