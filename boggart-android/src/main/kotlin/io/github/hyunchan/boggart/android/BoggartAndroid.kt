package io.github.hyunchan.boggart.android

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import io.github.hyunchan.boggart.Boggart
import io.github.hyunchan.boggart.BoggartEngine
import io.github.hyunchan.boggart.Mode
import io.github.hyunchan.boggart.Rule
import io.github.hyunchan.boggart.android.control.ControlServer
import io.github.hyunchan.boggart.android.control.PresetControlStore
import io.github.hyunchan.boggart.android.control.SavedControlStore
import io.github.hyunchan.boggart.android.overlay.OverlayController
import io.github.hyunchan.boggart.android.overlay.OverlayPlacement
import io.github.hyunchan.boggart.control.BoggartControl
import io.github.hyunchan.boggart.control.BoggartMcp
import io.github.hyunchan.boggart.control.DatabaseBackend
import io.github.hyunchan.boggart.control.DatabaseEditor
import io.github.hyunchan.boggart.control.MemoryDatabaseSnapshots
import io.github.hyunchan.boggart.control.StorageBackend
import io.github.hyunchan.boggart.control.StorageEditor
import io.github.hyunchan.boggart.control.StorageKind
import io.github.hyunchan.boggart.control.StoragePreset
import io.github.hyunchan.boggart.control.StoragePresetsJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * 안드로이드 설치 진입점. 프리셋 규칙·저장 규칙·에셋 바디 해석을 [Boggart]에 등록한다.
 *
 * 기본 설정으로는 [BoggartInitializer]가 앱 시작 때 자동으로 설치하므로 앱 코드가 필요 없다.
 * 설정을 바꾸려면 [configure]를 부른다.
 *
 * ```
 * class DebugApp : Application() {
 *     override fun onCreate() {
 *         super.onCreate()
 *         BoggartAndroid.configure { overlay = false }
 *     }
 * }
 * ```
 */
public object BoggartAndroid {
    public const val DEFAULT_ASSETS_DIR: String = "boggart"

    /** `filesDir` 아래 Boggart 전용 디렉토리 이름. */
    internal const val FILES_DIR = "boggart"

    /** [FILES_DIR] 아래 데이터베이스 스냅숏 디렉토리. */
    private const val DATABASE_SNAPSHOTS_DIR = "db-snapshots"

    internal const val PRESET_OVERRIDES_FILE = "preset-overrides.json"
    internal const val SAVED_RULES_FILE = "saved-rules.json"
    internal const val PREFS_JOURNAL_FILE = "prefs-originals.json"
    internal const val DATA_STORE_JOURNAL_FILE = "datastore-originals.json"
    private const val TAG = "Boggart"
    private const val MAX_OVERLAY_EXTRA_HORIZONTAL_DP = 64
    private const val MAX_OVERLAY_EXTRA_VERTICAL_DP = 96
    private const val CONTROL_SOCKET_PREFIX = "boggart-"

    /** 원격 제어가 앱을 다시 시작하기 전에 기다리는 시간. 응답이 adb 쪽에 닿은 뒤에 프로세스가 죽게 한다. */
    private const val RESTART_DELAY_MS = 300L

    public class Config internal constructor() {
        /** 에셋 디렉토리. `assets/<assetsDir>/rules.json`, `assets/<assetsDir>/bodies/`, 저장소 프리셋 `assets/<assetsDir>/storage.json`. */
        public var assetsDir: String = DEFAULT_ASSETS_DIR

        /** false면 프리셋 규칙과 저장소 프리셋을 읽지 않는다. 바디 해석기는 저장 규칙도 쓰므로 항상 등록한다. */
        public var loadAssets: Boolean = true

        /** false면 저장 규칙을 쓰지 않고, 프리셋 enabled 토글도 메모리에만 둔다. */
        public var persistence: Boolean = true

        /** null이면 현재 모드를 유지한다. */
        public var mode: Mode? = null

        /**
         * 모든 호출에 더하는 지연(ms). 느린 네트워크를 흉내 내 로딩 화면을 확인할 때 쓴다. 규칙 적용·오프라인 모드에서만 걸린다.
         * 0~60000. 범위를 넘으면 가까운 끝값으로 맞추고 로그로 알린다. null이면 현재 지연을 유지한다(기본은 0, 끔).
         */
        public var delayMs: Long? = null

        /** false면 화면 위 버블을 띄우지 않는다. 시스템 오버레이 권한은 쓰지 않는다. */
        public var overlay: Boolean = true

        /** 버블의 호출 수집 창 길이(ms). 창이 닫힐 때 1건이면 그 교환으로, 2건 이상이면 목록으로 진입한다. */
        public var overlayWindowMs: Long = 2_000

        /**
         * 버블을 붙일 화면을 고른다. false를 돌려주는 Activity에는 버블을 붙이지 않는다. 기본은 모든 화면.
         * 로그인·결제 SDK처럼 앱 밖의 화면을 빼려면 앱 코드의 패키지로 거른다.
         *
         * ```
         * overlayFilter = { it.javaClass.name.startsWith("com.example.") }
         * ```
         *
         * 버블만 빠질 뿐 그 화면에서 나간 호출의 기록과 원격 제어는 그대로다.
         */
        public var overlayFilter: (Activity) -> Boolean = { true }

        /** 버블이 처음 놓이는 귀퉁이. 기본은 위쪽 끝(툴바 아래, 하단 내비게이션에서 먼 곳). */
        public var overlayAnchor: OverlayAnchor = OverlayAnchor.TopEnd

        /**
         * 앵커 쪽 가장자리에서 버블을 안쪽으로 더 띄우는 가로 거리(dp). 버블이 앱의 버튼을 가릴 때 비켜 놓는다.
         * 0~64. 범위를 넘으면 가까운 끝값으로 맞추고 로그로 알린다.
         */
        public var overlayExtraHorizontalDp: Int = 0

        /** [overlayExtraHorizontalDp]의 세로판. 위쪽 앵커면 아래로, 아래쪽 앵커면 위로 띄운다. 0~96. */
        public var overlayExtraVerticalDp: Int = 0

        /**
         * false면 원격 제어를 열지 않는다. 켜져 있으면 `adb forward tcp:8765 localabstract:boggart-<applicationId>`로
         * 연결해 호출 확인·규칙 편집·모드 변경을 HTTP(JSON)로 할 수 있다. adb shell과 이 앱의 연결만 받는다.
         */
        public var remoteControl: Boolean = true

        /**
         * false면 앱의 SharedPreferences와 등록한 DataStore를 보거나 고치지 않는다(화면에 저장소 탭이 없고, `/storage/sharedPreferences` 명령은 409로 거절).
         * 켜져 있으면 재설치나 데이터 지우기 없이 저장된 값을 바꿔 앱 상태를 만들 수 있다.
         * 바꾸기 전 값은 기록해 두었다가 `POST /storage/restore`·`POST /reset`으로 되돌린다.
         * [persistence]가 true면 기록을 파일에 남겨 앱을 다시 시작한 뒤에도 되돌릴 수 있다.
         */
        public var preferences: Boolean = true
    }

    private class Installation(
        val scope: CoroutineScope,
        val presetRules: PresetRuleSource?,
        val savedRules: SavedRuleSource?,
        val loading: List<Deferred<Unit>>,
        /** 저장소 프리셋 파일의 내용. 파일이 없으면 null. `loadAssets = false`면 이 함수가 없다. */
        val storagePresetsText: (suspend () -> String?)?,
    )

    @Volatile
    private var installation: Installation? = null

    /**
     * [configure]가 다시 설치할 때 쓰는 앱. 프로세스와 수명이 같은 Application만 보관한다.
     * 타입을 Context로 두면 Activity가 들어올 수 있다고 보고 린트가 StaticFieldLeak로 경고한다.
     */
    @Volatile
    private var installedApp: Application? = null

    /**
     * 설치된 Boggart의 설정을 바꾼다. 자동 설치 뒤 `Application.onCreate()`에서 부르면 된다.
     * 바꾸지 않은 항목은 기본값으로 돌아간다(이전 [configure]의 값을 이어받지 않는다).
     *
     * @throws IllegalStateException 자동 설치를 끄고 아직 [install]을 부르지 않았을 때
     */
    public fun configure(block: Config.() -> Unit) {
        // 메인이 아닌 프로세스(앱의 :remote 서비스, 다시 시작 중계 등)는 설치하지 않으므로 설정도 무시한다.
        if (installedApp == null && !isMainProcess(null)) return
        val context = checkNotNull(installedApp) {
            "Boggart isn't installed. Automatic installation is turned off, so call BoggartAndroid.install(context) instead."
        }
        install(context, block)
    }

    @Volatile
    private var overlayController: OverlayController? = null

    @Volatile
    private var controlServer: ControlServer? = null

    /** 원격 제어가 고치고 되돌리는 SharedPreferences 창구. `preferences = false`이거나 Application이 없으면 null. */
    @Volatile
    internal var prefsEditor: StorageEditor? = null
        private set

    /** 다른 Boggart 모듈이 등록한 저장소(DataStore 등). 설치와 무관하게 앱 수명 동안 유지한다. */
    private val extraBackends = ConcurrentHashMap<String, StorageBackend>()

    /** [extraBackends]의 편집기. 처음 쓸 때 만들고, 다시 설치해도 저장 설정이 같으면 이어 쓴다([keepsStorageEditors]). */
    private val extraEditors = ConcurrentHashMap<String, StorageEditor>()

    @Volatile
    private var storageEnabled = true

    @Volatile
    private var storagePersistence = true

    /**
     * 저장 방식 [kind]의 저장소를 더한다. `boggart-datastore`의 `withBoggart()`가 부른다.
     * 같은 [kind]를 다시 넘기면 바꾼다.
     */
    @InternalBoggartApi
    public fun registerStorage(kind: String, backend: StorageBackend) {
        extraBackends[kind] = backend
        extraEditors.remove(kind)
    }

    /** 다른 Boggart 모듈이 등록한 데이터베이스(Room). 등록이 곧 사용 의사라 설정으로 끄지 않는다. */
    @Volatile
    internal var databaseBackend: DatabaseBackend? = null
        private set

    /** 데이터베이스 창구를 둔다. `boggart-room`의 `withBoggart()`가 처음 등록할 때 부른다. */
    @InternalBoggartApi
    public fun registerDatabases(backend: DatabaseBackend) {
        databaseBackend = backend
    }

    /** [databaseBackend]의 편집기와 그 스냅숏을 둔 디렉토리(메모리면 null). 둘 중 하나가 바뀌면 새로 만든다. */
    private var databaseEditor: Pair<DatabaseEditor, File?>? = null

    /**
     * 데이터베이스 편집기. 원격 제어가 요청마다 부른다. 등록이 없으면 null.
     * 스냅숏은 저장 설정([Config.persistence])이 켜져 있으면 파일에 두어 앱을 다시 시작한 뒤에도 되돌릴 수 있다.
     */
    internal fun databaseEditor(): DatabaseEditor? {
        val backend = databaseBackend ?: return null
        val dir = installedApp?.takeIf { storagePersistence }?.let { File(File(it.filesDir, FILES_DIR), DATABASE_SNAPSHOTS_DIR) }
        return synchronized(this) {
            databaseEditor?.takeIf { (editor, editorDir) -> editor.backend === backend && editorDir == dir }?.first
                ?: DatabaseEditor(backend, dir?.let(::FileDatabaseSnapshots) ?: MemoryDatabaseSnapshots()).also { databaseEditor = it to dir }
        }
    }

    /** 프리셋 규칙. 설치 전이거나 `loadAssets = false`면 null. */
    public val presetRules: PresetRuleSource? get() = installation?.presetRules

    /** 저장 규칙. 설치 전이거나 `persistence = false`면 null. */
    public val savedRules: SavedRuleSource? get() = installation?.savedRules

    /**
     * 설치한다. 자동 설치를 쓰면 부를 필요가 없다. 다시 부르면 이전 설치를 새 설정으로 바꾼다.
     * 동기 반환하며 파일 로딩은 내부 IO 스코프에서 시작한다([awaitLoaded]로 대기). [context]는 applicationContext만 보관한다.
     */
    public fun install(context: Context, block: Config.() -> Unit = {}) {
        val app = context.applicationContext
        // 버블·원격 제어 소켓·규칙 파일은 앱 하나에 하나여야 한다. 다른 프로세스가 같은 소켓 이름을 차지하거나
        // 같은 파일을 쓰지 않게 메인 프로세스에서만 설치한다.
        if (!isMainProcess(app.packageName)) return
        installedApp = app as? Application
        val config = Config().apply(block)
        install(
            openAsset = { path ->
                try {
                    app.assets.open(path)
                } catch (_: FileNotFoundException) {
                    null
                }
            },
            filesDir = app.filesDir,
            logger = { message, error -> Log.w(TAG, message, error) },
            info = { message -> Log.i(TAG, message) },
            config = config,
        )
        synchronized(this) {
            // 편집기는 되돌릴 원래 값의 기록을 들고 있다. persistence = false면 그 기록이 메모리에만 있어,
            // 설정이 그대로인데 새로 만들면 configure를 다시 부르는 것만으로 되돌릴 수단을 잃는다.
            val keep = keepsStorageEditors(storageEnabled, storagePersistence, config.preferences, config.persistence)
            prefsEditor = (app as? Application)?.takeIf { config.preferences }?.let {
                prefsEditor?.takeIf { keep } ?: createEditor(it, SharedPreferencesStore(it), PREFS_JOURNAL_FILE, config.persistence)
            }
            storageEnabled = config.preferences
            storagePersistence = config.persistence
            if (!keep) extraEditors.clear()
            overlayController?.stop()
            overlayController = (app as? Application)?.takeIf { config.overlay }?.let {
                OverlayController(it, config.overlayWindowMs, config.overlayFilter, overlayPlacement(config)).apply { start() }
            }
            // 서버는 규칙 저장소를 그때그때 읽으므로 다시 설치해도 그대로 쓴다. 닫고 바로 다시 열면
            // 닫힌 소켓 이름이 아직 풀리지 않아 "Address already in use"로 실패한다.
            if (!config.remoteControl) {
                controlServer?.stop()
                controlServer = null
            } else if (controlServer == null) {
                controlServer = startControlServer(app.packageName)
            }
        }
    }

    /**
     * 이 프로세스가 앱의 메인 프로세스인지. 메인 프로세스 이름은 패키지 이름과 같다.
     * [packageName]이 null이면 설치 전이라 패키지를 모르므로 `:`가 없는 이름을 메인으로 본다.
     */
    private fun isMainProcess(packageName: String?): Boolean {
        val name = processName() ?: return true
        return if (packageName != null) name == packageName else ':' !in name
    }

    private fun processName(): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Application.getProcessName()
    } else {
        try {
            File("/proc/self/cmdline").readText().substringBefore('\u0000').trim().ifEmpty { null }
        } catch (_: IOException) {
            null
        }
    }

    /** 앱을 바로 다시 시작한다. Boggart 화면의 버튼이 부르므로 앱은 화면에 보인다. 설치 전이면 아무것도 하지 않는다. */
    internal fun restartApp() {
        installedApp?.let(AppRestart::restart)
    }

    /**
     * 빌드에 넣은 저장소 프리셋. 파일이 없거나 저장소·에셋을 쓰지 않으면 빈 목록.
     * 형식이 틀리면 [IllegalArgumentException](고칠 곳을 담은 메시지)을 던진다.
     */
    internal suspend fun storagePresets(): List<StoragePreset> {
        if (!storageEnabled) return emptyList()
        val text = installation?.storagePresetsText?.invoke() ?: return emptyList()
        return StoragePresetsJson.parse(text)
    }

    /** 켜진 저장 방식 → 편집기. 원격 제어가 요청마다 부른다. */
    internal fun storageEditors(): Map<String, StorageEditor> = buildMap {
        prefsEditor?.let { put(StorageKind.SHARED_PREFERENCES, it) }
        val app = installedApp
        if (storageEnabled && app != null) {
            extraBackends.forEach { (kind, backend) ->
                put(kind, extraEditors.getOrPut(kind) { createEditor(app, backend, journalFile(kind), storagePersistence) })
            }
        }
    }

    /**
     * 다시 설치할 때 저장소 편집기를 이어 쓸지. 켜진 채로 저장 설정([Config.persistence])이 같을 때만 이어 쓴다.
     * 저장 설정이 바뀌면 기록을 둘 곳(파일·메모리)이 달라지므로 새로 만든다.
     */
    internal fun keepsStorageEditors(wasEnabled: Boolean, wasPersistent: Boolean, enabled: Boolean, persistent: Boolean): Boolean =
        wasEnabled && enabled && wasPersistent == persistent

    private fun journalFile(kind: String) = if (kind == StorageKind.DATA_STORE) DATA_STORE_JOURNAL_FILE else "$kind-originals.json"

    /** 바꾸기 전 값의 기록은 저장 규칙 옆 파일에 저장 방식마다 따로 둔다. 저장을 쓰지 않으면 메모리에만 둔다. */
    private fun createEditor(app: Application, store: StorageBackend, journalName: String, persistence: Boolean): StorageEditor {
        if (!persistence) return StorageEditor(store)
        val journal = File(File(app.filesDir, FILES_DIR), journalName)
        return StorageEditor(
            store,
            loadJournal = { withContext(Dispatchers.IO) { AtomicFile.readText(journal) } },
            saveJournal = { text ->
                withContext(Dispatchers.IO) { if (text == null) journal.delete() else AtomicFile.writeText(journal, text) }
            },
        )
    }

    /** 추가 마진을 허용 범위로 맞춘다. 버블이 화면 가운데로 가지 않게 상한을 둔다. */
    private fun overlayPlacement(config: Config): OverlayPlacement {
        fun clamp(name: String, value: Int, max: Int): Int = value.coerceIn(0, max).also {
            if (it != value) Log.w(TAG, "$name must be 0..$max dp; using $it")
        }
        return OverlayPlacement(
            config.overlayAnchor,
            clamp("overlayExtraHorizontalDp", config.overlayExtraHorizontalDp, MAX_OVERLAY_EXTRA_HORIZONTAL_DP),
            clamp("overlayExtraVerticalDp", config.overlayExtraVerticalDp, MAX_OVERLAY_EXTRA_VERTICAL_DP),
        )
    }

    internal fun install(
        openAsset: (String) -> InputStream?,
        filesDir: File,
        logger: (String, Throwable) -> Unit,
        config: Config,
        info: (String) -> Unit = {},
    ) {
        val start = System.nanoTime()
        fun elapsedMs() = (System.nanoTime() - start) / 1_000_000
        val dir = File(filesDir, FILES_DIR)
        val presetRules = if (config.loadAssets) {
            PresetRuleSource(openAsset, File(dir, PRESET_OVERRIDES_FILE).takeIf { config.persistence }, config.assetsDir)
        } else {
            null
        }
        val savedRules = if (config.persistence) SavedRuleSource(File(dir, SAVED_RULES_FILE)) else null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        synchronized(this) {
            val previous = installation
            previous?.scope?.cancel()
            Boggart.configure {
                ruleSources.removeAll { it === previous?.presetRules || it === previous?.savedRules }
                presetRules?.let(::ruleSource)
                savedRules?.let(::ruleSource)
                bodyFileResolver = PresetBodyFileResolver(openAsset, config.assetsDir)
                config.mode?.let { mode = it }
                config.delayMs?.let { value ->
                    delayMs = value.coerceIn(0, BoggartEngine.MAX_DELAY_MS).also {
                        if (it != value) Log.w(TAG, "delayMs must be 0..${BoggartEngine.MAX_DELAY_MS} ms; using $it")
                    }
                }
            }
            val loading = listOfNotNull(
                presetRules?.let { source -> scope.async { source.load() } },
                savedRules?.let { source -> scope.async { source.load() } },
            )
            loading.forEach { job ->
                job.invokeOnCompletion { error ->
                    if (error != null && error !is CancellationException) logger("Failed to load Boggart rules", error)
                }
            }
            val storagePresetsText: (suspend () -> String?)? = if (config.loadAssets) {
                // 열 때마다 다시 읽는다. 파일이 작고, 고친 뒤 다시 설치하면 바로 보인다.
                { withContext(Dispatchers.IO) { openAsset("${config.assetsDir}/${StoragePresetsJson.FILE_NAME}")?.use { it.readBytes().toString(Charsets.UTF_8) } } }
            } else {
                null
            }
            installation = Installation(scope, presetRules, savedRules, loading, storagePresetsText)
            scope.launch {
                runCatching { loading.awaitAll() }
                info("Rules loaded in ${elapsedMs()} ms")
            }
            Boggart.engine.onRulesWait = { waitedMs, ready ->
                info(if (ready) "A request waited $waitedMs ms for rules to load" else "A request went ahead after waiting $waitedMs ms; rules weren't loaded yet")
            }
        }
    }

    private fun startControlServer(packageName: String): ControlServer? {
        val socketName = "$CONTROL_SOCKET_PREFIX$packageName"
        val control = BoggartControl(
            savedRules = { savedRules?.let(::SavedControlStore) },
            presetRules = { presetRules?.let(::PresetControlStore) },
            info = { mapOf("packageName" to packageName, "socket" to "localabstract:$socketName") },
            storage = { storageEditors() },
            restartApp = { installedApp?.let { AppRestart.restartLater(it, RESTART_DELAY_MS) } ?: false },
            storagePresets = { storagePresets() },
            databases = { databaseEditor() },
        )
        val server = ControlServer(socketName, control, BoggartMcp(control)) { message, error -> Log.w(TAG, message, error) }
        if (!server.start()) return null
        Log.i(TAG, "Remote control: adb forward tcp:8765 localabstract:$socketName && curl localhost:8765/ (MCP: http://localhost:8765/mcp)")
        return server
    }

    /** 현재 설치의 로딩이 끝날 때까지 기다린다. 로딩이 실패했으면 그 예외를 던진다. 설치 전이면 바로 반환한다. */
    public suspend fun awaitLoaded() {
        installation?.loading?.awaitAll()
    }

    /** 임시 규칙 [rule]을 저장 규칙으로 승격하고 임시 규칙에서 제거한다. */
    public suspend fun promote(rule: Rule) {
        val saved = checkNotNull(savedRules) { "BoggartAndroid is not installed with persistence" }
        saved.add(rule)
        Boggart.temporaryRules.remove(rule.id)
    }

    /** Boggart 화면(교환 목록)을 연다. Activity가 아닌 Context면 새 태스크로 연다. */
    public fun openUi(context: Context) {
        context.startActivity(BoggartActivity.intent(context))
    }

    /** 저장 규칙 [ruleId]를 제거한다. 없거나 저장을 쓰지 않으면 false. */
    public suspend fun demote(ruleId: String): Boolean = savedRules?.remove(ruleId) ?: false
}
