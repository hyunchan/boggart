package io.github.hyunchan.boggart.android.ui.prefs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.hyunchan.boggart.android.R
import io.github.hyunchan.boggart.android.ui.common.BoggartStore
import io.github.hyunchan.boggart.android.ui.common.UiEffect
import io.github.hyunchan.boggart.android.ui.common.UiMessage
import io.github.hyunchan.boggart.control.Databases
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageEditor
import io.github.hyunchan.boggart.control.StorageKind
import io.github.hyunchan.boggart.control.StoragePreset
import io.github.hyunchan.boggart.control.StoragePresetException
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

/**
 * 데이터베이스 목록의 한 줄. [tableCount]는 열지 못하면 null이고 [error]에 이유가 있다.
 * [changed]면 Boggart가 바꾼 뒤 되돌리지 않았다.
 */
internal data class DatabaseRow(val name: String, val tableCount: Int?, val changed: Boolean, val error: String? = null)

/** 저장소 탭의 섹션 하나. [kind]는 저장 방식([StorageKind])이다. */
internal data class StorageSection(val kind: String, val files: List<PrefsFileRow>)

/**
 * [sections]는 켜진 저장 방식만, SharedPreferences · DataStore 순서다.
 * [presets]는 빌드에 넣은 저장소 프리셋이고, 파일 형식이 틀리면 [presetsError]에 이유가 있다.
 * [confirming]은 적용을 확인 중인 프리셋, [presetProblems]는 그 프리셋을 적용하지 못한 이유다.
 * [databases]는 앱이 등록한 데이터베이스이고, [changedDatabases]는 그중 Boggart가 바꾼 수다.
 */
internal data class StorageState(
    val loading: Boolean = true,
    val sections: List<StorageSection> = emptyList(),
    val changedCount: Int = 0,
    val presets: List<StoragePreset> = emptyList(),
    val presetsError: String? = null,
    val confirming: StoragePreset? = null,
    val presetProblems: List<String> = emptyList(),
    val databases: List<DatabaseRow> = emptyList(),
    val changedDatabases: Int = 0,
)

internal sealed interface StorageIntent {
    /** 화면에 돌아올 때마다 다시 읽는다. 앱이 그 사이 값을 바꿨을 수 있다. */
    data object Refresh : StorageIntent

    /** Boggart가 바꾼 값을 모두 원래대로(리디큘러스). */
    data object RestoreAll : StorageIntent

    /** 앱을 다시 시작해 시작할 때만 읽는 값을 반영한다. */
    data object RestartApp : StorageIntent

    /** 프리셋을 골라 바꿀 값을 확인한다. */
    data class OpenPreset(val preset: StoragePreset) : StorageIntent

    data object DismissPreset : StorageIntent

    /** 확인 중인 프리셋을 적용한다. [restart]면 적용한 뒤 앱을 다시 시작한다(시작할 때만 읽는 값이 흔하다). */
    data class ApplyPreset(val restart: Boolean) : StorageIntent
}

/** 저장소 탭. 저장 방식별 파일 목록이다. 값은 흐름이 아니라 파일이라, 화면이 보일 때와 편집 뒤에 다시 읽는다. */
internal class StorageViewModel(private val store: BoggartStore) : ViewModel() {
    private val effectChannel = Channel<UiEffect>(Channel.BUFFERED)
    val effects: Flow<UiEffect> = effectChannel.receiveAsFlow()

    private val mutableState = MutableStateFlow(StorageState())
    val state: StateFlow<StorageState> = mutableState.asStateFlow()

    fun onIntent(intent: StorageIntent) {
        when (intent) {
            StorageIntent.Refresh -> viewModelScope.launch { load() }
            StorageIntent.RestartApp -> store.restartApp()
            is StorageIntent.OpenPreset -> mutableState.update { it.copy(confirming = intent.preset, presetProblems = emptyList()) }
            StorageIntent.DismissPreset -> mutableState.update { it.copy(confirming = null, presetProblems = emptyList()) }
            is StorageIntent.ApplyPreset -> viewModelScope.launch { applyPreset(intent.restart) }
            StorageIntent.RestoreAll -> viewModelScope.launch {
                try {
                    store.restoreAllStorage()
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

    private suspend fun applyPreset(restart: Boolean) {
        val preset = state.value.confirming ?: return
        try {
            val changes = store.applyStoragePreset(preset)
            mutableState.update { it.copy(confirming = null, presetProblems = emptyList()) }
            if (restart) {
                store.restartApp()
                return
            }
            effectChannel.send(UiEffect.Message(UiMessage(R.plurals.boggart_preset_applied, listOf(changes.size), plural = changes.size)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: StoragePresetException) {
            // 아무것도 쓰지 않았다. 다이얼로그에 이유를 보이고 열어 둔다.
            mutableState.update { it.copy(presetProblems = e.problems) }
            return
        } catch (e: Exception) {
            mutableState.update { it.copy(confirming = null) }
            effectChannel.send(UiEffect.Message(UiMessage(R.string.boggart_prefs_failed, listOf(e.message.orEmpty()))))
        }
        load()
    }

    private suspend fun load() {
        val (presets, presetsError) = try {
            store.storagePresets() to null
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            emptyList<StoragePreset>() to e.message.orEmpty()
        }
        try {
            var changedCount = 0
            val sections = StorageKind.ALL.mapNotNull { kind ->
                val editor = store.storage[kind] ?: return@mapNotNull null
                val changes = editor.changes()
                changedCount += changes.size
                val changedPerFile = changes.groupingBy { it.file }.eachCount()
                val rows = editor.files().sorted().map { name ->
                    val values = editor.read(name)
                    PrefsFileRow(name, values.size, changedPerFile[name] ?: 0, StorageEditor.isEncrypted(values))
                }
                StorageSection(kind, rows)
            }
            val databases = databaseRows(store)
            mutableState.update {
                it.copy(
                    loading = false,
                    sections = sections,
                    changedCount = changedCount,
                    presets = presets,
                    presetsError = presetsError,
                    databases = databases,
                    changedDatabases = databases.count { db -> db.changed },
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mutableState.update { it.copy(loading = false) }
            effectChannel.send(UiEffect.Message(UiMessage(R.string.boggart_prefs_failed, listOf(e.message.orEmpty()))))
        }
    }
}

/** 등록한 데이터베이스마다 테이블 수. 하나를 열지 못해도 나머지는 보인다. */
private suspend fun databaseRows(store: BoggartStore): List<DatabaseRow> {
    val editor = store.databases ?: return emptyList()
    return editor.backend.databases().sorted().map { name ->
        try {
            DatabaseRow(name, Databases.tables(editor.backend, name).size, editor.changed(name))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DatabaseRow(name, null, editor.changed(name), e.message.orEmpty())
        }
    }
}

/**
 * 키 한 줄. [changed]면 Boggart가 바꾼 키이고 [original]은 바꾸기 전 값이다(null이면 원래 없던 키).
 * [value]가 null이면 Boggart가 지운 키다. 되돌릴 수 있게 목록에 남긴다.
 */
internal data class PrefEntry(val key: String, val value: PrefValue?, val changed: Boolean = false, val original: PrefValue? = null)

internal data class PrefsFileState(
    val kind: String,
    val name: String,
    val loading: Boolean = true,
    val encrypted: Boolean = false,
    val entries: List<PrefEntry> = emptyList(),
    /**
     * 지금 열 수 없는 파일. 프로세스가 죽은 뒤 화면 스택이 되살아났는데 앱이 아직 그 DataStore를 읽지 않아
     * 등록되지 않았거나, 실행 중에 그 저장 방식이 꺼진 경우다. 화면이 다시 보일 때 다시 읽으므로 앱이 열면 풀린다.
     */
    val unavailable: Boolean = false,
)

internal sealed interface PrefsFileIntent {
    data object Refresh : PrefsFileIntent
    data class Save(val key: String, val value: PrefValue) : PrefsFileIntent
    data class Delete(val key: String) : PrefsFileIntent
    data class Add(val key: String, val value: PrefValue) : PrefsFileIntent
    data class Restore(val key: String) : PrefsFileIntent
    data object Clear : PrefsFileIntent
    data object RestartApp : PrefsFileIntent
}

/** 저장된 파일 하나(SharedPreferences 파일 또는 등록한 DataStore)의 키와 편집. 쓰기는 앱에 바로 반영되므로 저장 단계가 따로 없다. */
internal class PrefsFileViewModel(private val kind: String, private val name: String, private val store: BoggartStore) : ViewModel() {
    private val effectChannel = Channel<UiEffect>(Channel.BUFFERED)
    val effects: Flow<UiEffect> = effectChannel.receiveAsFlow()

    private val mutableState = MutableStateFlow(PrefsFileState(kind, name))
    val state: StateFlow<PrefsFileState> = mutableState.asStateFlow()

    /** 시작할 때만 읽는 값이 있다는 안내는 이 화면에서 처음 저장할 때 한 번만 붙인다. */
    private var hinted = false

    fun onIntent(intent: PrefsFileIntent) {
        when (intent) {
            PrefsFileIntent.Refresh -> viewModelScope.launch { guarded { load() } }
            is PrefsFileIntent.Save -> viewModelScope.launch {
                guarded {
                    store.writeValue(kind, name, intent.key, intent.value)
                    load()
                    message(if (hinted) R.string.boggart_prefs_saved else R.string.boggart_prefs_saved_hint)
                    hinted = true
                }
            }
            is PrefsFileIntent.Delete -> viewModelScope.launch {
                guarded {
                    store.writeValue(kind, name, intent.key, null)
                    load()
                    message(R.string.boggart_prefs_deleted)
                }
            }
            is PrefsFileIntent.Add -> onIntent(PrefsFileIntent.Save(intent.key, intent.value))
            is PrefsFileIntent.Restore -> viewModelScope.launch {
                guarded {
                    store.restoreValue(kind, name, intent.key)
                    load()
                    message(R.string.boggart_prefs_restored)
                }
            }
            PrefsFileIntent.RestartApp -> store.restartApp()
            PrefsFileIntent.Clear -> viewModelScope.launch {
                guarded {
                    store.clearFile(kind, name)
                    load()
                    message(R.string.boggart_prefs_cleared)
                }
            }
        }
    }

    private suspend fun load() {
        val editor = store.storage[kind]
        val values = try {
            editor?.read(name)
        } catch (_: IllegalArgumentException) {
            // StorageBackend 약속: 지금 열 수 없는 파일(아직 등록되지 않은 DataStore)이면 IllegalArgumentException.
            null
        } ?: return mutableState.update { PrefsFileState(kind, name, loading = false, unavailable = true) }
        val originals = checkNotNull(editor).changes().filter { it.file == name }.associate { it.key to it.original }
        // Boggart가 지운 키(원래 있었고 지금 없는 키)도 되돌릴 수 있게 줄로 남긴다.
        val keys = (values.keys + originals.filterValues { it != null }.keys).toSortedSet()
        mutableState.value = PrefsFileState(
            kind = kind,
            name = name,
            loading = false,
            encrypted = StorageEditor.isEncrypted(values),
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
