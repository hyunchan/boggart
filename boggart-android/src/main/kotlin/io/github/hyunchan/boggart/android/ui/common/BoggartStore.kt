package io.github.hyunchan.boggart.android.ui.common
import io.github.hyunchan.boggart.Boggart
import io.github.hyunchan.boggart.BoggartRequest
import io.github.hyunchan.boggart.Exchange
import io.github.hyunchan.boggart.Mode
import io.github.hyunchan.boggart.Override
import io.github.hyunchan.boggart.RequestMatcher
import io.github.hyunchan.boggart.Rule
import io.github.hyunchan.boggart.android.BoggartAndroid
import io.github.hyunchan.boggart.control.DatabaseEditor
import io.github.hyunchan.boggart.control.DbValue
import io.github.hyunchan.boggart.control.PrefValue
import io.github.hyunchan.boggart.control.StorageEditor
import io.github.hyunchan.boggart.control.StoragePreset
import io.github.hyunchan.boggart.control.StoragePresetChange
import io.github.hyunchan.boggart.control.applyTo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** 규칙이 있는 출처. */
internal enum class RuleOrigin { Temporary, Saved, Preset }

/**
 * 화면이 보는 세 출처의 규칙. [saved]·[preset]은 그 출처를 쓰지 않는 설치(또는 설치 전)면 null이다.
 */
internal data class RuleSet(
    val temporary: List<Rule> = emptyList(),
    val saved: List<Rule>? = null,
    val preset: List<Rule>? = null,
) {
    fun find(ruleId: String?): Pair<RuleOrigin, Rule>? {
        if (ruleId == null) return null
        temporary.firstOrNull { it.id == ruleId }?.let { return RuleOrigin.Temporary to it }
        saved?.firstOrNull { it.id == ruleId }?.let { return RuleOrigin.Saved to it }
        preset?.firstOrNull { it.id == ruleId }?.let { return RuleOrigin.Preset to it }
        return null
    }

    /** [ruleId]가 임시·저장 규칙이면 그 규칙을 고치고, 아니면(프리셋이거나 없음) 새 임시 규칙을 만든다. */
    fun targetFor(ruleId: String?): RuleTarget = RuleDrafts.targetFor(
        ruleId,
        temporary.mapTo(HashSet()) { it.id },
        saved?.mapTo(HashSet()) { it.id }.orEmpty(),
    )

    /** 조건이 [matcher]와 똑같은 임시 규칙(없으면 저장 규칙). 호출 화면에서 만든 규칙을 다시 찾을 때 쓴다. */
    fun editableMatching(matcher: RequestMatcher): Rule? =
        temporary.firstOrNull { it.matcher == matcher } ?: saved?.firstOrNull { it.matcher == matcher }

    /** 엔진이 보는 순서(임시 → 저장 → 프리셋, 출처 안에서는 목록 순서)로 늘어놓은 규칙. */
    val ordered: List<Rule> get() = temporary + saved.orEmpty() + preset.orEmpty()

    /**
     * 켜져 있지만 앞선 켜진 규칙에 조건이 완전히 덮여 적용될 일이 없는 규칙의 id → 그 앞선 규칙.
     * 일부만 겹치는 경우는 표시하지 않는다(요청에 따라 적용될 수 있음).
     */
    fun shadowing(): Map<String, Rule> {
        val enabled = ordered.filter { it.enabled }
        return enabled.withIndex().mapNotNull { (index, rule) ->
            enabled.take(index).firstOrNull { rule.matcher.isCoveredBy(it.matcher) }?.let { rule.id to it }
        }.toMap()
    }

    /** [request]에 맞는 켜진 규칙들. 엔진은 이 중 첫 번째만 적용한다. */
    fun matching(request: BoggartRequest): List<Rule> = ordered.filter { it.enabled && it.matcher.matches(request) }

    /** [ruleId]가 고칠 수 있는(임시·저장) 규칙으로 아직 있으면 true. */
    fun isEditable(ruleId: String?): Boolean = find(ruleId)?.first.let { it == RuleOrigin.Temporary || it == RuleOrigin.Saved }
}

/**
 * 화면(ViewModel)이 Boggart 상태를 읽고 쓰는 창구. 전역 객체 대신 이 인터페이스를 받아 테스트에서 바꿔 끼운다.
 */
internal interface BoggartStore {
    val exchanges: StateFlow<List<Exchange>>
    val mode: StateFlow<Mode>

    /** 모든 호출에 더하는 지연(ms). 원격 제어로 바뀌어도 따라간다. */
    val delayMs: StateFlow<Long>
    val rules: Flow<RuleSet>

    /** 켜져 있는 규칙 수. 앱이 `Boggart.configure`로 더한 출처처럼 화면에 나오지 않는 출처까지 엔진의 모든 출처를 센다. */
    val activeRuleCount: Flow<Int>

    /** 지금의 규칙. ViewModel이 첫 상태를 동기로 만들 때 쓴다. */
    fun currentRules(): RuleSet

    fun setMode(mode: Mode)
    fun setDelay(delayMs: Long)
    fun clearExchanges()
    suspend fun upsert(target: RuleTarget, rule: Rule)
    suspend fun setEnabled(origin: RuleOrigin, rule: Rule, enabled: Boolean)

    /** 임시 규칙을 저장 규칙으로 옮긴다. */
    suspend fun promote(rule: Rule)

    /** 임시 규칙은 해제(riddikulus), 저장 규칙은 삭제한다. 프리셋은 지울 수 없다. */
    suspend fun remove(origin: RuleOrigin, ruleId: String)
    fun clearTemporary()
    suspend fun bodyText(rule: Rule): String

    /** 순차 응답 규칙 id → 다음에 쓸 단계(0부터). 규칙이나 진행 위치가 바뀔 때마다 다시 낸다. */
    val sequenceProgress: Flow<Map<String, Int>>

    /** 지금의 [sequenceProgress]. ViewModel이 첫 상태를 동기로 만들 때 쓴다. */
    fun currentSequenceProgress(): Map<String, Int>

    /** 순차 응답 규칙을 처음부터 다시 시작하게 한다. */
    fun resetSequence(ruleId: String)

    /**
     * 켜진 저장 방식([io.github.hyunchan.boggart.control.StorageKind]) → 그 저장소의 편집기. 원격 제어와 같은 인스턴스다.
     * 비어 있으면 저장소 영역이 없는 설치다(`preferences = false`, 설치 전).
     */
    val storage: Map<String, StorageEditor>

    /** 저장 방식 [kind]의 [file]에 쓴다. null이면 지운다. 화면을 떠나도 끝까지 쓴다. */
    suspend fun writeValue(kind: String, file: String, key: String, value: PrefValue?)

    /** [file]의 키를 모두 지운다. 되돌릴 수 있게 기록된다. */
    suspend fun clearFile(kind: String, file: String)

    /** Boggart가 바꾼 키 하나를 원래 값으로. */
    suspend fun restoreValue(kind: String, file: String, key: String)

    /**
     * Boggart가 바꾼 값을 모든 저장 방식에서, 바꾼 데이터베이스도 원래대로. 되돌린 키 수.
     * 되돌리지 못한 데이터베이스가 있으면 나머지를 되돌린 뒤 [IllegalStateException](이유를 담은 메시지).
     */
    suspend fun restoreAllStorage(): Int

    /** 등록한 데이터베이스의 편집기. 원격 제어와 같은 인스턴스다. 등록이 없으면 null. */
    val databases: DatabaseEditor?

    /** [database]에서 데이터를 바꾸는 문장 하나를 실행하고 바뀐 행 수를 돌려준다. 화면을 떠나도 끝까지 쓴다. */
    suspend fun executeSql(database: String, sql: String, args: List<DbValue>): Long

    /** [database]를 Boggart가 처음 바꾸기 전으로. */
    suspend fun restoreDatabase(database: String)

    /** 빌드에 넣은 저장소 프리셋. 형식이 틀리면 [IllegalArgumentException]. */
    suspend fun storagePresets(): List<StoragePreset>

    /** [preset]을 적용하고 바뀐 키를 돌려준다. 쓸 수 없는 값이 있으면 아무것도 쓰지 않고 [io.github.hyunchan.boggart.control.StoragePresetException]. */
    suspend fun applyStoragePreset(preset: StoragePreset): List<StoragePresetChange>

    /** 앱을 다시 시작한다. 프로세스가 죽으므로 돌아오지 않는 것으로 본다. */
    fun restartApp()
}

/** [editors]와 [databases]를 모두 되돌린다. 되돌리지 못한 데이터베이스는 나머지를 끝낸 뒤 알린다. */
internal suspend fun restoreAll(editors: Collection<StorageEditor>, databases: DatabaseEditor?): Int {
    val restored = editors.sumOf { it.restore().size }
    val failed = databases?.restoreAll()?.failed.orEmpty()
    check(failed.isEmpty()) { failed.entries.joinToString("; ") { (name, reason) -> "$name: $reason" } }
    return restored
}

/** [rules] 중 순차 응답 규칙의 다음 단계. id가 겹치면 엔진이 먼저 보는 규칙을 따른다. */
internal fun sequenceProgressOf(rules: RuleSet, nextStep: (Rule) -> Int): Map<String, Int> =
    rules.ordered.filter { it.override is Override.Sequence }.reversed().associate { it.id to nextStep(it) }

/**
 * 전역 [Boggart]·[BoggartAndroid]에 연결된 기본 구현.
 *
 * 쓰기는 화면보다 오래 사는 스코프에서 끝까지 실행한다. 저장 직후 화면을 떠나 ViewModel이 정리돼도
 * 파일 쓰기나 `promote`(저장에 추가 → 임시에서 제거)가 중간에 끊기지 않는다. 호출한 쪽은 결과만 기다린다.
 */
internal object GlobalBoggartStore : BoggartStore {
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun <T> outliving(block: suspend () -> T): T = writes.async { block() }.await()

    override val exchanges: StateFlow<List<Exchange>> get() = Boggart.exchangeLog.exchanges
    override val mode: StateFlow<Mode> get() = Boggart.engine.modeFlow
    override val delayMs: StateFlow<Long> get() = Boggart.engine.delayFlow

    override val rules: Flow<RuleSet>
        get() {
            val saved = BoggartAndroid.savedRules?.rules ?: flowOf(null)
            val preset = BoggartAndroid.presetRules?.rules ?: flowOf(null)
            return combine(Boggart.temporaryRules.rules, saved, preset) { temporary, s, p -> RuleSet(temporary, s, p) }
        }

    override val activeRuleCount: Flow<Int>
        get() = Boggart.engine.repository.rules.map { rules -> rules.count { it.enabled } }

    override fun currentRules(): RuleSet = RuleSet(
        Boggart.temporaryRules.rules.value,
        BoggartAndroid.savedRules?.rules?.value,
        BoggartAndroid.presetRules?.rules?.value,
    )

    override fun setMode(mode: Mode) {
        Boggart.mode = mode
    }

    override fun setDelay(delayMs: Long) {
        Boggart.delayMs = delayMs
    }

    override fun clearExchanges() {
        Boggart.exchangeLog.clear()
    }

    override suspend fun upsert(target: RuleTarget, rule: Rule) = outliving {
        when (target) {
            is RuleTarget.Temporary -> Boggart.temporaryRules.add(rule)
            is RuleTarget.Saved -> checkNotNull(BoggartAndroid.savedRules) { "Saved rules are not enabled in this install" }.add(rule)
        }
    }

    override suspend fun setEnabled(origin: RuleOrigin, rule: Rule, enabled: Boolean) = outliving {
        // 출처마다 "찾았는지"를 돌려주지만 화면은 다음 규칙 흐름으로 결과를 보므로 쓰지 않는다.
        when (origin) {
            RuleOrigin.Temporary -> Boggart.temporaryRules.update(rule.copy(enabled = enabled))
            RuleOrigin.Saved -> BoggartAndroid.savedRules?.setEnabled(rule.id, enabled)
            RuleOrigin.Preset -> BoggartAndroid.presetRules?.setEnabled(rule.id, enabled)
        }.let { }
    }

    override suspend fun promote(rule: Rule) = outliving { BoggartAndroid.promote(rule) }

    override suspend fun remove(origin: RuleOrigin, ruleId: String) = outliving {
        // 없던 규칙이어도 결과는 같으므로(목록에 없음) 지웠는지는 쓰지 않는다.
        when (origin) {
            RuleOrigin.Temporary -> Boggart.riddikulus(ruleId)
            RuleOrigin.Saved -> BoggartAndroid.demote(ruleId)
            RuleOrigin.Preset -> false
        }.let { }
    }

    override fun clearTemporary() {
        Boggart.riddikulus()
    }

    override val sequenceProgress: Flow<Map<String, Int>>
        get() = combine(rules, Boggart.engine.sequenceCursors) { set, _ -> sequenceProgressOf(set, Boggart.engine::nextStep) }

    override fun currentSequenceProgress(): Map<String, Int> = sequenceProgressOf(currentRules(), Boggart.engine::nextStep)

    override val storage: Map<String, StorageEditor> get() = BoggartAndroid.storageEditors()

    override suspend fun writeValue(kind: String, file: String, key: String, value: PrefValue?) = outliving { editor(kind).write(file, key, value) }

    override suspend fun clearFile(kind: String, file: String) = outliving { editor(kind).clear(file) }

    override suspend fun restoreValue(kind: String, file: String, key: String) = outliving { editor(kind).restore(file, key) }.let { }

    override suspend fun restoreAllStorage(): Int = outliving { restoreAll(storage.values, databases) }

    override val databases: DatabaseEditor? get() = BoggartAndroid.databaseEditor()

    override suspend fun executeSql(database: String, sql: String, args: List<DbValue>): Long =
        outliving { database().execute(database, sql, args).changedRows }

    override suspend fun restoreDatabase(database: String) = outliving { database().restore(database) }.let { }

    private fun database(): DatabaseEditor = checkNotNull(databases) { "No database is registered" }

    override suspend fun storagePresets(): List<StoragePreset> = BoggartAndroid.storagePresets()

    override suspend fun applyStoragePreset(preset: StoragePreset): List<StoragePresetChange> = outliving { preset.applyTo(storage) }

    override fun restartApp() {
        BoggartAndroid.restartApp()
    }

    private fun editor(kind: String): StorageEditor = checkNotNull(storage[kind]) { "$kind is turned off" }

    override fun resetSequence(ruleId: String) {
        Boggart.engine.resetSequence(ruleId)
    }

    override suspend fun bodyText(rule: Rule): String {
        val replace = rule.override as? Override.Replace ?: return ""
        replace.body?.let { return it }
        val file = replace.bodyFile ?: return ""
        return Boggart.engine.bodyFileResolver?.resolve(file)?.toString(Charsets.UTF_8).orEmpty()
    }
}

/**
 * ViewModel이 화면에 보낼 문구. 리소스를 모르는 ViewModel 대신 화면이 문자열로 바꾼다.
 * [plural]이 있으면 [res]는 plurals 리소스이고 그 수량으로 고른다.
 */
internal data class UiMessage(val res: Int, val args: List<Any> = emptyList(), val plural: Int? = null)

/** 한 번만 처리하는 화면 효과. */
internal sealed interface UiEffect {
    data class Message(val message: UiMessage) : UiEffect

    /** 화면을 닫는다(규칙을 지운 뒤 등). */
    data object Close : UiEffect

    /** 화면을 닫고 [message]를 알린다. 닫히는 화면의 스낵바는 보이지 않으므로 토스트로 알린다. */
    data class CloseWith(val message: UiMessage) : UiEffect

    /** Boggart 화면을 모두 닫고 앱으로 돌아간다. 앱 위에는 스낵바를 띄울 수 없어 [message]는 토스트로 알린다. */
    data class ReturnToApp(val message: UiMessage) : UiEffect
}
