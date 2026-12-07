package io.github.hyunchan.boggart.android.ui.common
import io.github.hyunchan.boggart.BoggartHeaders
import io.github.hyunchan.boggart.BoggartRequest
import io.github.hyunchan.boggart.BoggartResponse
import io.github.hyunchan.boggart.Exchange
import io.github.hyunchan.boggart.FailKind
import io.github.hyunchan.boggart.Mode
import io.github.hyunchan.boggart.Override
import io.github.hyunchan.boggart.Provenance
import io.github.hyunchan.boggart.RequestMatcher
import io.github.hyunchan.boggart.Rule
import io.github.hyunchan.boggart.control.DatabaseEditor
import io.github.hyunchan.boggart.control.DbValue
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageBackend
import io.github.hyunchan.boggart.control.StorageEditor
import io.github.hyunchan.boggart.control.StorageKind
import io.github.hyunchan.boggart.control.StoragePreset
import io.github.hyunchan.boggart.control.StoragePresetChange
import io.github.hyunchan.boggart.control.StoragePresetsJson
import io.github.hyunchan.boggart.control.applyTo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** 메모리에서 동작하는 [BoggartStore]. 저장 규칙과 프리셋 출처를 쓰는 설치처럼 동작한다. */
internal class FakeBoggartStore(exchanges: List<Exchange> = emptyList()) : BoggartStore {
    val ruleState = MutableStateFlow(RuleSet(saved = emptyList(), preset = emptyList()))
    override val exchanges = MutableStateFlow(exchanges)
    override val mode = MutableStateFlow(Mode.Active)
    override val delayMs = MutableStateFlow(0L)
    override val rules: Flow<RuleSet> = ruleState
    override val activeRuleCount: Flow<Int> = ruleState.map { set -> (set.temporary + set.saved.orEmpty()).count { it.enabled } }

    override fun currentRules(): RuleSet = ruleState.value

    override fun setMode(mode: Mode) {
        this.mode.value = mode
    }

    override fun setDelay(delayMs: Long) {
        this.delayMs.value = delayMs
    }

    override fun clearExchanges() {
        exchanges.value = emptyList()
    }

    override suspend fun upsert(target: RuleTarget, rule: Rule) {
        ruleState.update { set ->
            when (target) {
                is RuleTarget.Temporary -> set.copy(temporary = set.temporary.upsert(rule))
                is RuleTarget.Saved -> set.copy(saved = set.saved.orEmpty().upsert(rule))
            }
        }
    }

    override suspend fun setEnabled(origin: RuleOrigin, rule: Rule, enabled: Boolean) {
        val changed = rule.copy(enabled = enabled)
        ruleState.update { set ->
            when (origin) {
                RuleOrigin.Temporary -> set.copy(temporary = set.temporary.upsert(changed))
                RuleOrigin.Saved -> set.copy(saved = set.saved.orEmpty().upsert(changed))
                RuleOrigin.Preset -> set.copy(preset = set.preset.orEmpty().upsert(changed))
            }
        }
    }

    override suspend fun promote(rule: Rule) {
        ruleState.update { set -> set.copy(temporary = set.temporary.filterNot { it.id == rule.id }, saved = set.saved.orEmpty().upsert(rule)) }
    }

    override suspend fun remove(origin: RuleOrigin, ruleId: String) {
        ruleState.update { set ->
            when (origin) {
                RuleOrigin.Temporary -> set.copy(temporary = set.temporary.filterNot { it.id == ruleId })
                RuleOrigin.Saved -> set.copy(saved = set.saved?.filterNot { it.id == ruleId })
                RuleOrigin.Preset -> set
            }
        }
    }

    override fun clearTemporary() {
        ruleState.update { it.copy(temporary = emptyList()) }
    }

    override suspend fun bodyText(rule: Rule): String = ""

    /** 순차 응답 규칙 id → 다음 단계. 테스트가 직접 바꾼다. */
    val progressState = MutableStateFlow<Map<String, Int>>(emptyMap())
    override val sequenceProgress: Flow<Map<String, Int>> = progressState

    override fun currentSequenceProgress(): Map<String, Int> = progressState.value

    override fun resetSequence(ruleId: String) {
        progressState.update { it + (ruleId to 0) }
    }

    /** 메모리 SharedPreferences. 테스트가 [prefsFiles]를 직접 채운다. */
    val prefsFiles = sortedMapOf<String, MutableMap<String, PrefValue>>()

    /** 메모리 DataStore. [dataStoreRegistered]일 때만 저장소에 보인다. */
    val dataStoreFiles = sortedMapOf<String, MutableMap<String, PrefValue>>()
    var prefsEnabled = true
    var dataStoreRegistered = false
    private val prefsEditor = StorageEditor(memoryBackend(prefsFiles))
    private val dataStoreEditor = StorageEditor(memoryBackend(dataStoreFiles, registeredOnly = true))

    override val storage: Map<String, StorageEditor>
        get() = buildMap {
            if (prefsEnabled) put(StorageKind.SHARED_PREFERENCES, prefsEditor)
            if (prefsEnabled && dataStoreRegistered) put(StorageKind.DATA_STORE, dataStoreEditor)
        }

    override suspend fun writeValue(kind: String, file: String, key: String, value: PrefValue?) = storage.getValue(kind).write(file, key, value)

    override suspend fun clearFile(kind: String, file: String) = storage.getValue(kind).clear(file)

    override suspend fun restoreValue(kind: String, file: String, key: String) {
        storage.getValue(kind).restore(file, key)
    }

    override suspend fun restoreAllStorage(): Int = restoreAll(storage.values, databases)

    /** 데이터베이스. 테스트가 [JdbcDatabaseBackend]로 채운다. */
    override var databases: DatabaseEditor? = null

    override suspend fun executeSql(database: String, sql: String, args: List<DbValue>): Long =
        checkNotNull(databases).execute(database, sql, args).changedRows

    override suspend fun restoreDatabase(database: String) {
        checkNotNull(databases).restore(database)
    }

    /** 빌드에 넣은 `storage.json` 내용. null이면 파일이 없다. */
    var presetsText: String? = null

    override suspend fun storagePresets(): List<StoragePreset> = presetsText?.let(StoragePresetsJson::parse).orEmpty()

    override suspend fun applyStoragePreset(preset: StoragePreset): List<StoragePresetChange> = preset.applyTo(storage)

    var restarts = 0

    override fun restartApp() {
        restarts++
    }

    /** [registeredOnly]면 실제 DataStore 백엔드처럼 없는 파일을 IllegalArgumentException으로 거절한다. */
    private fun memoryBackend(files: MutableMap<String, MutableMap<String, PrefValue>>, registeredOnly: Boolean = false) = object : StorageBackend {
        override suspend fun files(): List<String> = files.keys.sorted()

        override suspend fun read(file: String): Map<String, PrefValue> {
            require(!registeredOnly || file in files) { "DataStore '$file' isn't registered" }
            return files[file].orEmpty().toMap()
        }

        override suspend fun write(file: String, key: String, value: PrefValue?) {
            val values = files.getOrPut(file) { mutableMapOf() }
            if (value == null) values.remove(key) else values[key] = value
        }

        override suspend fun clear(file: String) {
            files[file]?.clear()
        }
    }

    private fun List<Rule>.upsert(rule: Rule): List<Rule> {
        val index = indexOfFirst { it.id == rule.id }
        return if (index < 0) this + rule else toMutableList().also { it[index] = rule }
    }
}

internal fun jsonExchange(id: Long = 1, body: String = """[{"id":1,"title":"a"},{"id":2,"title":"b"}]""", appliedRuleId: String? = null) = Exchange(
    id = id,
    timestampMs = 1,
    request = BoggartRequest("GET", "https://api.example.com/feed"),
    originalResponse = BoggartResponse(200, BoggartHeaders.EMPTY, body.toByteArray(), "application/json"),
    deliveredResponse = null,
    provenance = Provenance.Original,
    appliedRuleId = appliedRuleId,
)

internal fun rule(id: String, override: Override = Override.Fail(FailKind.Timeout)) =
    Rule(id, "GET /feed", RequestMatcher("GET", "api.example.com", "/feed"), override)
