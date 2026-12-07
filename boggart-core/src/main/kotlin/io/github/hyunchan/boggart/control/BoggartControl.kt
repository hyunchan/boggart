package io.github.hyunchan.boggart.control

import io.github.hyunchan.boggart.Boggart
import io.github.hyunchan.boggart.BoggartEngine
import io.github.hyunchan.boggart.Exchange
import io.github.hyunchan.boggart.Mode
import io.github.hyunchan.boggart.Override
import io.github.hyunchan.boggart.RequestMatcher
import io.github.hyunchan.boggart.Rule
import io.github.hyunchan.boggart.RuleSource
import io.github.hyunchan.boggart.RulesDocument
import io.github.hyunchan.boggart.TemporaryRuleSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * UI 없이 Boggart를 다루는 명령 처리기. 호출 확인, 규칙 추가·수정·삭제·켜고 끄기, 프리셋 토글, 모드·지연 변경을 JSON으로 주고받는다.
 *
 * 전송 방식과 무관하다. 안드로이드 모듈이 이것을 `adb forward`로 닿는 로컬 소켓 HTTP 서버로 노출한다.
 * 명령은 [commands] 표 하나에서 정의되고, 도움말(`GET /`)도 이 표로 만든다.
 *
 * @param savedRules 저장 규칙 출처. 저장을 쓰지 않으면 null. 설치가 바뀌어도 최신 출처를 보도록 매번 부른다.
 * @param presetRules 프리셋 출처. 없으면 null.
 * @param info 상태 응답의 `app`에 실을 값(패키지 이름 등).
 * @param storage 저장 방식([StorageKind]) → 그 저장소를 고치고 되돌리는 편집기. 켜진 방식만 담는다.
 * @param restartApp 앱을 다시 시작하도록 예약한다. 응답이 나간 뒤에 다시 시작해야 하므로 바로 돌아온다.
 *   앱이 화면에 보이지 않아 다시 띄울 수 없으면 false. 다시 시작을 지원하지 않는 플랫폼이면 null.
 * @param storagePresets 빌드에 넣은 저장소 프리셋([StoragePresetsJson]). 형식이 틀리면 [IllegalArgumentException]을 던진다.
 * @param databases 앱이 등록한 데이터베이스의 편집기. 등록이 없으면 null.
 */
public class BoggartControl(
    private val engine: BoggartEngine = Boggart.engine,
    private val temporaryRules: TemporaryRuleSource = Boggart.temporaryRules,
    private val savedRules: () -> ControlRuleStore? = { null },
    private val presetRules: () -> ControlRuleStore? = { null },
    private val info: () -> Map<String, String> = { emptyMap() },
    private val storage: () -> Map<String, StorageEditor> = { emptyMap() },
    private val restartApp: (() -> Boolean)? = null,
    private val storagePresets: suspend () -> List<StoragePreset> = { emptyList() },
    private val databases: () -> DatabaseEditor? = { null },
) {
    private val log get() = engine.exchangeLog

    private val temporaryStore = object : ControlRuleStore {
        override val source: RuleSource get() = temporaryRules
        override val editable: Boolean = true

        override suspend fun upsert(rule: Rule) = temporaryRules.add(rule)

        override suspend fun remove(ruleId: String): Boolean = temporaryRules.remove(ruleId)

        override suspend fun clear() = temporaryRules.clear()

        override suspend fun setEnabled(ruleId: String, enabled: Boolean): Boolean {
            val rule = temporaryRules.rules.value.firstOrNull { it.id == ruleId } ?: return false
            return temporaryRules.update(rule.copy(enabled = enabled))
        }
    }

    public val commands: List<ControlCommand> = listOf(
        ControlCommand("help", "GET", "/", "List every command with its parameters.") { help() },
        ControlCommand(
            "status",
            "GET",
            "/status",
            "Mode, network delay, rule counts per source, and the id of the latest captured call (use it as 'since').",
            tool = ControlTool("boggart_status"),
        ) { status() },
        ControlCommand("mode.get", "GET", "/mode", "Current mode.") { modeJson() },
        ControlCommand(
            "mode.set",
            "PUT",
            "/mode",
            "Change the mode. active: apply rules. paused: capture only, rules ignored. " +
                "offline: calls without a rule fail with UnknownHost. off: bypass Boggart entirely (nothing captured).",
            body = """{"mode": "active" | "paused" | "offline" | "off"}""",
            tool = ControlTool(
                "boggart_set_mode",
                bodyProperties = mapOf("mode" to RuleSchema.enumOf(Mode.entries.map(::modeName), "The new mode.")),
                requiredBody = listOf("mode"),
            ),
        ) { setMode(it) },
        ControlCommand("delay.get", "GET", "/delay", "Current delay added to every call, in ms.") { delayJson() },
        ControlCommand(
            "delay.set",
            "PUT",
            "/delay",
            "Make the network slow: add this delay to every call (on top of a rule's own delay), to check loading states. " +
                "Applies in active and offline modes. 0 turns it off; reset also turns it off.",
            body = """{"delayMs": 0..${BoggartEngine.MAX_DELAY_MS}}""",
            tool = ControlTool(
                "boggart_set_delay",
                bodyProperties = mapOf(
                    "delayMs" to buildJsonObject {
                        put("type", "integer")
                        put("minimum", 0)
                        put("maximum", BoggartEngine.MAX_DELAY_MS)
                        put("description", "Delay added to every call, in ms. 0 turns it off.")
                    },
                ),
                requiredBody = listOf("delayMs"),
            ),
        ) { setDelay(it) },
        ControlCommand(
            "reset",
            "POST",
            "/reset",
            "Start a clean test: remove every temporary rule, clear captured calls, restart every sequence rule, " +
                "put back every stored value and database Boggart changed, turn off the network delay and set the mode to active. " +
                "Saved rules and preset toggles stay.",
            tool = ControlTool("boggart_reset"),
        ) { reset() },
        ControlCommand(
            "app.restart",
            "POST",
            "/app/restart",
            "Restart the app (kill its process and open its first screen), so values it reads only at startup take effect. " +
                "Temporary rules, captured calls, the mode and the delay are lost; stored values and saved rules stay. " +
                "The app must be on screen. Poll /status until it answers again before the next step.",
            tool = ControlTool("boggart_restart_app"),
        ) { restart() },
        ControlCommand(
            "calls.list",
            "GET",
            "/calls",
            "Captured calls without bodies, in the order the app received them. A call is captured once the app gets its response " +
                "(after any delay): 'startedAtMs' is when the app sent it and 'timestampMs' when it got the response. " +
                "'lastId' is the newest id in the log.",
            params = CALL_FILTERS + listOf(
                ControlParam("since", "query", "Only calls with an id greater than this.", type = "integer"),
                ControlParam("limit", "query", "Return at most this many of the newest matches. Default $DEFAULT_LIMIT.", type = "integer"),
            ),
            tool = ControlTool("boggart_list_calls"),
        ) { listCalls(it) },
        ControlCommand(
            "calls.wait",
            "GET",
            "/calls/wait",
            "Block until a call matching the filters is captured (when the app has received its response, after any delay), " +
                "then return it with bodies. " +
                "Read 'lastId' from /status before triggering the app, and pass it as 'since' so a fast call isn't missed.",
            params = CALL_FILTERS + listOf(
                ControlParam(
                    "since",
                    "query",
                    "Only calls with an id greater than this. Default: the newest id when the wait starts.",
                    type = "integer",
                ),
                ControlParam(
                    "timeoutMs",
                    "query",
                    "Give up after this long with 408 TIMEOUT. Default $DEFAULT_WAIT_MS, max $MAX_WAIT_MS.",
                    type = "integer",
                ),
            ),
            tool = ControlTool("boggart_wait_for_call"),
        ) { waitCall(it) },
        ControlCommand(
            "calls.get",
            "GET",
            "/calls/{id}",
            "One captured call with request, server response (originalResponse) and the response the app received (deliveredResponse). " +
                "Each body is {size, mediaType, json | text | base64}.",
            params = listOf(ControlParam("id", "path", "Call id.", required = true, type = "integer")),
            tool = ControlTool("boggart_get_call"),
        ) { getCall(it) },
        ControlCommand("calls.clear", "DELETE", "/calls", "Clear captured calls.") {
            log.clear()
            buildJsonObject { put("cleared", true) }
        },
        ControlCommand(
            "rules.list",
            "GET",
            "/rules",
            "Rules in the order the engine tries them. Only the first enabled rule that matches a call applies.",
            params = listOf(SOURCE_PARAM),
            tool = ControlTool("boggart_list_rules"),
        ) { listRules(it) },
        ControlCommand(
            "rules.get",
            "GET",
            "/rules/{id}",
            "One rule.",
            params = listOf(ID_PARAM, SOURCE_PARAM),
        ) { getRule(it) },
        ControlCommand(
            "rules.put",
            "PUT",
            "/rules/{id}",
            "Create or replace a rule by id. Applies from the next call. Without 'target', a rule that is already saved stays saved; " +
                "anything else becomes a temporary rule. Putting a sequence rule again, even unchanged, restarts it from the first step.",
            params = listOf(
                ID_PARAM,
                ControlParam(
                    "target",
                    "query",
                    "temporary (in memory, cleared by reset) or saved (kept across restarts).",
                    enum = listOf(TEMPORARY, SAVED),
                ),
            ),
            body = RULE_BODY,
            tool = ControlTool(
                "boggart_put_rule",
                bodyProperties = mapOf("rule" to RuleSchema.rule(withId = false)),
                requiredBody = listOf("rule"),
                defs = RuleSchema.defs,
            ) { it.getValue("rule") },
        ) { putRule(it) },
        ControlCommand(
            "rules.update",
            "PATCH",
            "/rules/{id}",
            "Turn a rule on or off. Works for preset rules too.",
            params = listOf(ID_PARAM, SOURCE_PARAM),
            body = """{"enabled": true | false}""",
            tool = ControlTool(
                "boggart_set_rule_enabled",
                bodyProperties = mapOf("enabled" to RuleSchema.boolean("true turns the rule on, false turns it off.")),
                requiredBody = listOf("enabled"),
            ),
        ) { updateRule(it) },
        ControlCommand(
            "rules.delete",
            "DELETE",
            "/rules/{id}",
            "Delete a temporary or saved rule. Preset rules can't be deleted; turn them off instead.",
            params = listOf(ID_PARAM, SOURCE_PARAM),
            tool = ControlTool("boggart_delete_rule"),
        ) { deleteRule(it) },
        ControlCommand(
            "rules.import",
            "POST",
            "/rules/import",
            "Apply many rules at once, e.g. a test scenario. Rules with an existing id in the target are replaced.",
            params = listOf(
                ControlParam("target", "query", "temporary (default) or saved.", enum = listOf(TEMPORARY, SAVED)),
                ControlParam("replace", "query", "true removes every rule in the target first.", type = "boolean"),
            ),
            body = """{"version": 1, "rules": [<rule>, ...]} — the same format as assets/boggart/rules.json""",
            tool = ControlTool(
                "boggart_import_rules",
                bodyProperties = mapOf("rules" to RuleSchema.rules()),
                requiredBody = listOf("rules"),
                defs = RuleSchema.defs,
            ) { args ->
                buildJsonObject {
                    put("version", RulesDocument.CURRENT_VERSION)
                    put("rules", args.getValue("rules"))
                }
            },
        ) { importRules(it) },
        ControlCommand(
            "rules.clear",
            "DELETE",
            "/rules",
            "Remove every rule in one editable source.",
            params = listOf(ControlParam("source", "query", "temporary or saved.", required = true, enum = listOf(TEMPORARY, SAVED))),
        ) { clearRules(it) },
        ControlCommand(
            "storage.list",
            "GET",
            "/storage",
            "Every file the app saved, per storage kind (sharedPreferences, dataStore), with each value and its type, and 'changes': " +
                "the keys Boggart changed with their values before the change. Files written with EncryptedSharedPreferences are marked " +
                "'encrypted' and can't be changed. 'presets' lists the storage presets shipped with the build (apply one by id).",
            tool = ControlTool("boggart_get_storage"),
        ) { listStorage() },
        ControlCommand("storage.get", "GET", "/storage/{kind}/{file}", "One saved file.", params = listOf(KIND_PARAM, FILE_PARAM)) { getFile(it) },
        ControlCommand(
            "storage.put",
            "PUT",
            "/storage/{kind}/{file}/{key}",
            "Set one saved value, creating the key or file if needed. The app sees it right away (SharedPreferences listeners, " +
                "DataStore flows); a value the app read only at startup takes effect after an app restart. 'type' defaults to the key's " +
                "current type. An existing key keeps its type: delete it first to change the type.",
            params = listOf(KIND_PARAM, FILE_PARAM, KEY_PARAM),
            body = VALUE_BODY,
            tool = ControlTool(
                "boggart_put_value",
                bodyProperties = mapOf(
                    "type" to RuleSchema.enumOf(PrefValue.TYPE_NAMES, "Value type. Required for a new key; defaults to the current type."),
                    "value" to buildJsonObject {
                        put("description", "The value: a string, a number, true/false, or an array of strings for stringSet.")
                    },
                ),
                requiredBody = listOf("value"),
            ),
        ) { putValue(it) },
        ControlCommand(
            "storage.delete",
            "DELETE",
            "/storage/{kind}/{file}/{key}",
            "Remove one saved key, as if the app had never written it.",
            params = listOf(KIND_PARAM, FILE_PARAM, KEY_PARAM),
            tool = ControlTool("boggart_delete_value"),
        ) { deleteValue(it) },
        ControlCommand(
            "storage.restore",
            "POST",
            "/storage/restore",
            "Put back every saved value and database Boggart changed, in every storage kind, including after an app restart. reset does this too.",
        ) { restoreStorage() },
        ControlCommand(
            "storage.clear",
            "DELETE",
            "/storage/{kind}/{file}",
            "Remove every key in one saved file.",
            params = listOf(KIND_PARAM, FILE_PARAM),
        ) { clearFile(it) },
        ControlCommand(
            "storage.preset",
            "POST",
            "/storage/presets/{id}",
            "Apply a storage preset from GET /storage: write its values at once to put the app into a prepared state. Nothing is " +
                "written if any value can't be (409 with the reasons). Restore puts the values back. A value the app read only at " +
                "startup takes effect after an app restart.",
            params = listOf(ControlParam("id", "path", "Preset id.", required = true)),
            tool = ControlTool("boggart_apply_storage_preset"),
        ) { applyPreset(it) },
        ControlCommand(
            "db.list",
            "GET",
            "/db",
            "Every database the app registered with withBoggart(), with its tables and views: each column's declared type, " +
                "notNull and primaryKey (position in the key, 0 if not part of it), and each table's row count. " +
                "Room's own tables are left out. 'changed' is true if Boggart wrote to the database and it hasn't been restored.",
            tool = ControlTool("boggart_get_databases"),
        ) { listDatabases() },
        ControlCommand(
            "db.rows",
            "GET",
            "/db/{database}/tables/{table}",
            "One page of a table's rows, in rowid order. 'rowids' gives each row's rowid; views and WITHOUT ROWID tables have none.",
            params = listOf(
                DATABASE_PARAM,
                ControlParam("table", "path", "Table or view name.", required = true),
                ControlParam("limit", "query", "Rows per page, 1..$MAX_PAGE_ROWS (default $DEFAULT_PAGE_ROWS).", type = "integer"),
                ControlParam("offset", "query", "Rows to skip (default 0).", type = "integer"),
            ),
        ) { tableRows(it) },
        ControlCommand(
            "db.query",
            "POST",
            "/db/{database}/query",
            "Run one read-only SQL statement (SELECT, WITH ... SELECT, VALUES or EXPLAIN) on a registered database. Returns " +
                "'columns' and 'rows' (each row an array in column order; a BLOB is {\"blob\": base64}). Bind values with ? and " +
                "'args'. Nothing is changed: the statement runs in a transaction that is rolled back.",
            params = listOf(DATABASE_PARAM),
            body = """{"sql": "SELECT ...", "args"?: [values], "limit"?: 1..$MAX_QUERY_ROWS}""",
            tool = ControlTool(
                "boggart_query_database",
                bodyProperties = mapOf(
                    "sql" to buildJsonObject {
                        put("type", "string")
                        put("description", "One SELECT statement. Table and column names are in boggart_get_databases.")
                    },
                    "args" to buildJsonObject {
                        put("type", "array")
                        put("description", "Values for the ? placeholders, in order: strings, numbers, true/false, null.")
                    },
                    "limit" to buildJsonObject {
                        put("type", "integer")
                        put("minimum", 1)
                        put("maximum", MAX_QUERY_ROWS)
                        put("description", "Most rows to return (default $DEFAULT_QUERY_ROWS). 'truncated' is true if there were more.")
                    },
                ),
                requiredBody = listOf("sql"),
            ),
        ) { queryDatabase(it) },
        ControlCommand(
            "db.execute",
            "POST",
            "/db/{database}/execute",
            "Change rows with one SQL statement (INSERT, UPDATE, DELETE, REPLACE, or WITH ... before one of them) on a registered " +
                "database. The app sees the change right away (Room flows and LiveData update). Before Boggart first writes to a " +
                "database it saves a snapshot of every table; POST /storage/restore or reset puts that snapshot back, so rows the " +
                "app wrote since then go too. Schema changes (CREATE, DROP, ALTER) aren't allowed. Returns 'changed', the number of rows.",
            params = listOf(DATABASE_PARAM),
            body = """{"sql": "UPDATE ...", "args"?: [values]}""",
            tool = ControlTool(
                "boggart_execute_sql",
                bodyProperties = mapOf(
                    "sql" to buildJsonObject {
                        put("type", "string")
                        put("description", "One INSERT, UPDATE, DELETE or REPLACE statement. Table and column names are in boggart_get_databases.")
                    },
                    "args" to buildJsonObject {
                        put("type", "array")
                        put("description", "Values for the ? placeholders, in order: strings, numbers, true/false, null.")
                    },
                ),
                requiredBody = listOf("sql"),
            ),
        ) { executeSql(it) },
    )

    /** [request]를 처리한다. 실패도 예외가 아니라 오류 응답으로 돌려준다. */
    public suspend fun handle(request: ControlRequest): ControlResponse = try {
        val (segments, query) = ControlTarget.parse(request.target)
        val method = request.method.uppercase()
        val byPath = commands.mapNotNull { command -> match(command.segments, segments)?.let { command to it } }
        val (command, pathParams) = byPath.firstOrNull { it.first.method == method }
            ?: if (byPath.isEmpty()) {
                throw ControlException(404, "NOT_FOUND", "No command at '/${segments.joinToString("/")}'. GET / lists every command.")
            } else {
                val allowed = byPath.map { it.first.method }.distinct()
                throw ControlException(405, "METHOD_NOT_ALLOWED", "Use ${allowed.joinToString(" or ")} for this path.")
            }
        val known = command.params.filter { it.location == "query" }.mapTo(HashSet()) { it.name }
        val unknown = query.keys - known
        if (unknown.isNotEmpty()) {
            val hint = if (known.isEmpty()) "It takes no query parameters." else "Known: ${known.sorted().joinToString()}."
            throw ControlException(400, "BAD_REQUEST", "Unknown query parameter ${unknown.joinToString { "'$it'" }} for ${command.name}. $hint")
        }
        command.params.firstOrNull { it.required && it.location == "query" && it.name !in query }?.let {
            throw ControlException(400, "BAD_REQUEST", "Missing query parameter '${it.name}'.")
        }
        ControlResponse(200, command.handler(ControlCall(pathParams, query, request.body)))
    } catch (e: ControlException) {
        error(e.status, e.code, e.message.orEmpty())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        error(500, "INTERNAL", e.toString())
    }

    private fun match(pattern: List<String>, segments: List<String>): Map<String, String>? {
        if (pattern.size != segments.size) return null
        val params = HashMap<String, String>()
        for ((p, s) in pattern.zip(segments)) {
            if (p.startsWith('{') && p.endsWith('}')) {
                params[p.substring(1, p.length - 1)] = s
            } else if (p != s) {
                return null
            }
        }
        return params
    }

    // ---- 도움말·상태·모드 ----

    private fun help() = buildJsonObject {
        put("service", "boggart")
        put("version", Boggart.VERSION)
        put("errors", "Failures return {\"error\": {\"code\", \"message\"}} with a non-2xx status.")
        put("mcp", "POST /mcp speaks MCP (Streamable HTTP, tools only) with the commands that have a 'tool' name.")
        putJsonArray("commands") {
            for (command in commands) {
                add(
                    buildJsonObject {
                        put("name", command.name)
                        put("method", command.method)
                        put("path", command.path)
                        put("summary", command.summary)
                        if (command.params.isNotEmpty()) {
                            putJsonArray("params") {
                                command.params.forEach { param ->
                                    add(
                                        buildJsonObject {
                                            put("name", param.name)
                                            put("in", param.location)
                                            put("required", param.required)
                                            put("description", param.description)
                                        },
                                    )
                                }
                            }
                        }
                        command.body?.let { put("body", it) }
                        command.tool?.let { put("tool", it.name) }
                    },
                )
            }
        }
    }

    private fun status() = buildJsonObject {
        put("version", Boggart.VERSION)
        put("mode", modeName(engine.mode))
        put("delayMs", engine.delayMs)
        put("rulesReady", engine.repository.isReady)
        val all = sources()
        putJsonObject("rules") {
            for (origin in listOf(TEMPORARY, SAVED, PRESET)) {
                val inOrigin = all.filter { it.first == origin }
                put(origin, if (inOrigin.isEmpty() && origin != TEMPORARY) null else inOrigin.sumOf { it.second.rules.value.size })
            }
            put(OTHER, all.filter { it.first == OTHER }.sumOf { it.second.rules.value.size })
            put("enabled", engine.repository.snapshot().count { it.enabled })
        }
        val exchanges = log.exchanges.value
        putJsonObject("calls") {
            put("count", exchanges.size)
            put("capacity", log.capacity)
            put("lastId", lastId(exchanges))
        }
        val appInfo = info()
        if (appInfo.isNotEmpty()) putJsonObject("app") { appInfo.forEach { (key, value) -> put(key, value) } }
    }

    private fun modeJson() = buildJsonObject { put("mode", modeName(engine.mode)) }

    private fun setMode(call: ControlCall): JsonObject {
        val body = call.jsonBody()
        requireOnlyKeys(body, "mode")
        val name = (body["mode"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw badRequest("Body needs a string 'mode'.")
        engine.mode = Mode.entries.firstOrNull { modeName(it) == name.lowercase() }
            ?: throw badRequest("Unknown mode '$name'. Use one of ${Mode.entries.joinToString { modeName(it) }}.")
        return modeJson()
    }

    private fun delayJson() = buildJsonObject { put("delayMs", engine.delayMs) }

    private fun setDelay(call: ControlCall): JsonObject {
        val body = call.jsonBody()
        requireOnlyKeys(body, "delayMs")
        val value = (body["delayMs"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            ?: throw badRequest("Body needs an integer 'delayMs'.")
        if (value !in 0..BoggartEngine.MAX_DELAY_MS) throw badRequest("'delayMs' must be between 0 and ${BoggartEngine.MAX_DELAY_MS}.")
        engine.delayMs = value
        return delayJson()
    }

    private fun restart(): JsonObject {
        val restart = restartApp ?: throw ControlException(409, "RESTART_UNAVAILABLE", "This platform can't restart the app.")
        if (!restart()) {
            throw ControlException(
                409,
                "APP_NOT_VISIBLE",
                "The app isn't on screen, and Android doesn't let it reopen itself from the background. " +
                    "Bring it to the front first, or restart it with 'adb shell am force-stop' and 'adb shell monkey -p <package> 1'.",
            )
        }
        return buildJsonObject { put("restarting", true) }
    }

    private suspend fun reset(): JsonObject {
        temporaryRules.clear()
        log.clear()
        engine.resetSequences()
        engine.mode = Mode.Active
        engine.delayMs = 0
        val editors = storage().values
        val restored = if (editors.isEmpty()) null else editors.sumOf { it.restore().size }
        val databases = databases()?.restoreAll()
        return buildJsonObject {
            status().forEach { (key, value) -> put(key, value) }
            put("storageRestored", restored?.let(::JsonPrimitive) ?: JsonNull)
            put("databasesRestored", databases?.let { JsonArray(it.restored.map(::JsonPrimitive)) } ?: JsonNull)
            databases?.let { putDatabaseErrors(it) }
        }
    }

    // ---- 호출 ----

    private fun listCalls(call: ControlCall): JsonObject {
        val filter = callFilter(call)
        val since = call.longParam("since") ?: 0
        val limit = call.longParam("limit")?.toInt() ?: DEFAULT_LIMIT
        if (limit <= 0) throw badRequest("'limit' must be > 0.")
        val exchanges = log.exchanges.value
        val matched = exchanges.filter { it.id > since && filter(it) }.takeLast(limit)
        return buildJsonObject {
            put("lastId", lastId(exchanges))
            put("calls", JsonArray(matched.map(ControlJson::exchangeSummary)))
        }
    }

    private suspend fun waitCall(call: ControlCall): JsonObject {
        val filter = callFilter(call)
        val since = call.longParam("since") ?: lastId(log.exchanges.value)
        val timeoutMs = call.longParam("timeoutMs") ?: DEFAULT_WAIT_MS
        if (timeoutMs !in 0..MAX_WAIT_MS) throw badRequest("'timeoutMs' must be between 0 and $MAX_WAIT_MS.")
        val pick = { list: List<Exchange> -> list.firstOrNull { it.id > since && filter(it) } }
        // 이미 도착한 호출은 기다리지 않고 돌려준다(timeoutMs = 0이어도).
        val found = pick(log.exchanges.value)
            ?: withTimeoutOrNull(timeoutMs) { log.exchanges.mapNotNull(pick).first() }
            ?: throw ControlException(408, "TIMEOUT", "No matching call after id $since within $timeoutMs ms.")
        return buildJsonObject { put("call", ControlJson.exchangeDetail(found)) }
    }

    private fun getCall(call: ControlCall): JsonObject {
        val id = call.pathParams.getValue("id").toLongOrNull() ?: throw badRequest("Call id must be a number.")
        val exchange = log.exchanges.value.firstOrNull { it.id == id }
            ?: throw ControlException(404, "CALL_NOT_FOUND", "No call $id. It may have been cleared or pushed out of the log (capacity ${log.capacity}).")
        return buildJsonObject { put("call", ControlJson.exchangeDetail(exchange)) }
    }

    private fun callFilter(call: ControlCall): (Exchange) -> Boolean {
        val matcher = RequestMatcher(method = call.query["method"], host = call.query["host"], path = call.query["path"])
        return { matcher.matches(it.request) }
    }

    // ---- 규칙 ----

    /** 엔진이 보는 순서의 (출처 이름, 출처). */
    private fun sources(): List<Pair<String, RuleSource>> {
        val saved = savedRules()?.source
        val preset = presetRules()?.source
        return engine.repository.sources.value.map { source ->
            val origin = when {
                source === temporaryRules -> TEMPORARY
                source === saved -> SAVED
                source === preset -> PRESET
                else -> OTHER
            }
            origin to source
        }
    }

    private fun store(origin: String): ControlRuleStore? = when (origin) {
        TEMPORARY -> temporaryStore
        SAVED -> savedRules()
        PRESET -> presetRules()
        else -> null
    }

    /** 순차 응답 규칙이면 진행 위치를 함께 싣는다. */
    private fun ruleJson(rule: Rule, origin: String): JsonObject =
        ControlJson.rule(rule, origin, engine.nextStep(rule).takeIf { rule.override is Override.Sequence })

    private fun listRules(call: ControlCall): JsonObject {
        val only = call.query["source"]?.let(::checkSource)
        val rules = sources().filter { only == null || it.first == only }
            .flatMap { (origin, source) -> source.rules.value.map { ruleJson(it, origin) } }
        return buildJsonObject { put("rules", JsonArray(rules)) }
    }

    private fun getRule(call: ControlCall): JsonObject {
        val (origin, rule) = findRule(call)
        return buildJsonObject { put("rule", ruleJson(rule, origin)) }
    }

    private suspend fun putRule(call: ControlCall): JsonObject {
        val id = call.pathParams.getValue("id")
        val body = call.jsonBody()
        (body["id"] as? JsonPrimitive)?.content?.let { if (it != id) throw badRequest("Body id '$it' doesn't match the path id '$id'.") }
        // GET으로 받은 규칙을 그대로 고쳐 보낼 수 있게 출력 전용 필드는 버린다.
        val fields = JsonObject(body - "source" - "sequence" + ("id" to JsonPrimitive(id)))
        val rule = decodeRule(fields)
        val origin = call.query["target"]?.let(::checkTarget)
            ?: if (savedRules()?.source?.rules?.value?.any { it.id == id } == true) SAVED else TEMPORARY
        val store = editableStore(origin)
        val created = store.source.rules.value.none { it.id == id }
        store.upsert(rule)
        // 같은 내용을 다시 넣으면 출처의 StateFlow가 기존 인스턴스를 유지하므로 커서를 직접 되돌린다.
        engine.resetSequence(id)
        return buildJsonObject {
            put("created", created)
            put("rule", ruleJson(rule, origin))
        }
    }

    private suspend fun updateRule(call: ControlCall): JsonObject {
        val body = call.jsonBody()
        requireOnlyKeys(body, "enabled")
        val enabled = (body["enabled"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
            ?: throw badRequest("Body needs a boolean 'enabled'.")
        val (origin, rule) = findRule(call)
        val store = store(origin) ?: throw readOnly("Rule '${rule.id}' comes from a source the app added; it can't be changed here.")
        store.setEnabled(rule.id, enabled)
        val updated = store.source.rules.value.firstOrNull { it.id == rule.id } ?: rule.copy(enabled = enabled)
        return buildJsonObject { put("rule", ruleJson(updated, origin)) }
    }

    private suspend fun deleteRule(call: ControlCall): JsonObject {
        val (origin, rule) = findRule(call)
        val store = store(origin)?.takeIf { it.editable }
            ?: throw readOnly("Rule '${rule.id}' is a $origin rule and can't be deleted. Turn it off with PATCH {\"enabled\": false}.")
        store.remove(rule.id)
        return buildJsonObject { put("deleted", ruleJson(rule, origin)) }
    }

    private suspend fun importRules(call: ControlCall): JsonObject {
        val text = call.body?.takeIf { it.isNotBlank() } ?: throw badRequest("Body needs a rules document.")
        val document = try {
            RulesDocument.parse(text)
        } catch (e: SerializationException) {
            throw ControlException(400, "INVALID_RULE", e.message.orEmpty())
        } catch (e: IllegalArgumentException) {
            throw ControlException(400, "INVALID_RULE", e.message.orEmpty())
        }
        val duplicates = document.rules.groupBy { it.id }.filterValues { it.size > 1 }.keys
        if (duplicates.isNotEmpty()) throw ControlException(400, "INVALID_RULE", "Duplicate rule id ${duplicates.joinToString { "'$it'" }}.")
        val origin = call.query["target"]?.let(::checkTarget) ?: TEMPORARY
        val replace = when (call.query["replace"]) {
            null, "false" -> false
            "true" -> true
            else -> throw badRequest("'replace' must be true or false.")
        }
        val store = editableStore(origin)
        if (replace) store.clear()
        document.rules.forEach {
            store.upsert(it)
            engine.resetSequence(it.id)
        }
        return buildJsonObject {
            put("imported", document.rules.size)
            put("target", origin)
            put("ids", buildJsonArray { document.rules.forEach { add(JsonPrimitive(it.id)) } })
        }
    }

    private suspend fun clearRules(call: ControlCall): JsonObject {
        val origin = checkTarget(call.query.getValue("source"))
        val store = editableStore(origin)
        val count = store.source.rules.value.size
        store.clear()
        return buildJsonObject {
            put("source", origin)
            put("removed", count)
        }
    }

    private fun findRule(call: ControlCall): Pair<String, Rule> {
        val id = call.pathParams.getValue("id")
        val only = call.query["source"]?.let(::checkSource)
        return sources().filter { only == null || it.first == only }
            .firstNotNullOfOrNull { (origin, source) -> source.rules.value.firstOrNull { it.id == id }?.let { origin to it } }
            ?: throw ControlException(404, "RULE_NOT_FOUND", "No rule '$id'${only?.let { " in $it" }.orEmpty()}. GET /rules lists them.")
    }

    private fun editableStore(origin: String): ControlRuleStore = when (origin) {
        TEMPORARY -> temporaryStore
        else -> savedRules() ?: throw ControlException(409, "SAVED_RULES_DISABLED", "Saved rules are turned off in this app (persistence = false).")
    }

    private fun decodeRule(fields: JsonObject): Rule = try {
        ControlJson.strict.decodeFromJsonElement(Rule.serializer(), fields)
    } catch (e: SerializationException) {
        throw ControlException(400, "INVALID_RULE", e.message.orEmpty())
    } catch (e: IllegalArgumentException) {
        throw ControlException(400, "INVALID_RULE", e.message.orEmpty())
    }

    // ---- 저장소 ----

    private fun ControlCall.editor(): Pair<String, StorageEditor> {
        val kind = pathParams.getValue("kind")
        if (kind !in StorageKind.ALL) throw badRequest("Unknown storage kind '$kind'. Use one of ${StorageKind.ALL.joinToString()}.")
        val editor = storage()[kind] ?: throw ControlException(409, "STORAGE_DISABLED", disabledMessage(kind))
        return kind to editor
    }

    private fun disabledMessage(kind: String): String = when (kind) {
        StorageKind.SHARED_PREFERENCES -> "SharedPreferences access is turned off in this app (preferences = false)."
        else -> "No DataStore is registered in this app. Register one with withBoggart()."
    }

    private fun ControlCall.file(): String {
        val file = pathParams.getValue("file")
        if ('/' in file) throw badRequest("A file name can't contain '/'.")
        return file
    }

    private suspend fun existingFile(kind: String, editor: StorageEditor, file: String): Map<String, PrefValue> {
        if (file !in editor.files()) throw ControlException(404, "FILE_NOT_FOUND", "No $kind file '$file'. GET /storage lists them.")
        return editor.read(file)
    }

    private fun requireWritable(file: String, values: Map<String, PrefValue>) {
        if (PrefsJson.isEncrypted(values)) throw readOnly("'$file' is written with EncryptedSharedPreferences; its keys and values are encrypted.")
    }

    private suspend fun listStorage(): JsonObject {
        val editors = storage()
        return buildJsonObject {
            put(
                "storage",
                JsonArray(
                    editors.map { (kind, editor) ->
                        buildJsonObject {
                            put("kind", kind)
                            put("files", JsonArray(editor.files().sorted().map { PrefsJson.file(it, editor.read(it)) }))
                        }
                    },
                ),
            )
            put("changes", JsonArray(editors.flatMap { (kind, editor) -> editor.changes().map { it.toJson(kind) } }))
            try {
                put("presets", JsonArray(storagePresets().map { it.summaryJson() }))
            } catch (e: IllegalArgumentException) {
                put("presets", JsonArray(emptyList()))
                put("presetsError", e.message.orEmpty())
            }
        }
    }

    private suspend fun applyPreset(call: ControlCall): JsonObject {
        val id = call.pathParams.getValue("id")
        val presets = try {
            storagePresets()
        } catch (e: IllegalArgumentException) {
            throw ControlException(409, "INVALID_PRESETS", e.message.orEmpty())
        }
        val preset = presets.firstOrNull { it.id == id }
            ?: throw ControlException(404, "PRESET_NOT_FOUND", "No storage preset '$id'. GET /storage lists them.")
        val applied = try {
            preset.applyTo(storage())
        } catch (e: StoragePresetException) {
            throw ControlException(409, "PRESET_NOT_APPLIED", e.message.orEmpty())
        }
        return buildJsonObject {
            put("preset", id)
            put("applied", JsonArray(applied.map { it.toJson() }))
        }
    }

    private suspend fun getFile(call: ControlCall): JsonObject {
        val (kind, editor) = call.editor()
        val file = call.file()
        return buildJsonObject {
            put("kind", kind)
            put("file", PrefsJson.file(file, existingFile(kind, editor, file)))
        }
    }

    private suspend fun putValue(call: ControlCall): JsonObject {
        val (kind, editor) = call.editor()
        val file = call.file()
        val key = call.pathParams.getValue("key")
        val body = call.jsonBody()
        requireOnlyKeys(body, "type", "value")
        // DataStore는 앱이 등록한 인스턴스에만 쓸 수 있어 새 파일을 만들지 않는다.
        val values = if (kind == StorageKind.SHARED_PREFERENCES) editor.read(file) else existingFile(kind, editor, file)
        requireWritable(file, values)
        val previous = values[key]
        val writable = StorageKind.writableTypes(kind)
        val type = when (val given = body["type"]) {
            null -> previous?.typeName ?: throw badRequest("'$key' doesn't exist in '$file' yet, so give a 'type': ${writable.joinToString()}.")
            else -> (given as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw badRequest("'type' must be a string.")
        }
        if (type in PrefValue.TYPE_NAMES && type !in writable) throw badRequest("$kind can't store $type. Use one of ${writable.joinToString()}.")
        if (previous != null && previous.typeName != type) {
            throw ControlException(
                409,
                "TYPE_MISMATCH",
                "'$key' is stored as ${previous.typeName}; the app would fail to read it as $type. Delete the key first to change its type.",
            )
        }
        val value = try {
            PrefsJson.parse(type, body["value"] ?: throw badRequest("Body needs a 'value'."))
        } catch (e: IllegalArgumentException) {
            throw badRequest(e.message.orEmpty())
        }
        editor.write(file, key, value)
        return buildJsonObject {
            put("kind", kind)
            put("file", file)
            put("key", key)
            put("created", previous == null)
            put("previous", previous?.let(PrefsJson::value) ?: JsonNull)
            put("value", PrefsJson.value(value))
        }
    }

    private suspend fun deleteValue(call: ControlCall): JsonObject {
        val (kind, editor) = call.editor()
        val file = call.file()
        val key = call.pathParams.getValue("key")
        val values = existingFile(kind, editor, file)
        requireWritable(file, values)
        val previous = values[key] ?: throw ControlException(404, "KEY_NOT_FOUND", "No key '$key' in $kind file '$file'.")
        editor.write(file, key, null)
        return buildJsonObject {
            put("kind", kind)
            put("file", file)
            put("key", key)
            put("deleted", PrefsJson.value(previous))
        }
    }

    private suspend fun restoreStorage(): JsonObject {
        val restored = storage().flatMap { (kind, editor) -> editor.restore().map { it.toJson(kind) } }
        val databases = databases()?.restoreAll()
        return buildJsonObject {
            put("restored", JsonArray(restored))
            put("databases", JsonArray(databases?.restored.orEmpty().map(::JsonPrimitive)))
            databases?.let { putDatabaseErrors(it) }
        }
    }

    /** 되돌리지 못한 데이터베이스가 있으면 이름 → 이유. */
    private fun JsonObjectBuilder.putDatabaseErrors(result: DatabaseRestore) {
        if (result.failed.isNotEmpty()) put("databaseErrors", JsonObject(result.failed.mapValues { JsonPrimitive(it.value) }))
    }

    private suspend fun clearFile(call: ControlCall): JsonObject {
        val (kind, editor) = call.editor()
        val file = call.file()
        val values = existingFile(kind, editor, file)
        requireWritable(file, values)
        editor.clear(file)
        return buildJsonObject {
            put("kind", kind)
            put("file", file)
            put("removed", values.size)
        }
    }

    // ---- 데이터베이스 ----

    private suspend fun listDatabases(): JsonObject {
        val editor = databases() ?: return buildJsonObject { put("databases", JsonArray(emptyList())) }
        val backend = editor.backend
        return buildJsonObject {
            put(
                "databases",
                JsonArray(
                    backend.databases().sorted().map { name ->
                        buildJsonObject {
                            put("name", name)
                            put("changed", editor.changed(name))
                            try {
                                put("tables", JsonArray(Databases.tables(backend, name).map(DbJson::table)))
                            } catch (e: IllegalArgumentException) {
                                put("tables", JsonArray(emptyList()))
                                put("error", e.message.orEmpty())
                            } catch (e: DatabaseSqlException) {
                                put("tables", JsonArray(emptyList()))
                                put("error", e.message.orEmpty())
                            }
                        }
                    },
                ),
            )
        }
    }

    private suspend fun tableRows(call: ControlCall): JsonObject {
        val (editor, database) = call.database()
        val backend = editor.backend
        val table = call.pathParams.getValue("table")
        val limit = call.longParam("limit") ?: DEFAULT_PAGE_ROWS.toLong()
        val offset = call.longParam("offset") ?: 0
        if (limit !in 1..MAX_PAGE_ROWS) throw badRequest("'limit' must be 1..$MAX_PAGE_ROWS.")
        if (offset < 0) throw badRequest("'offset' can't be negative.")
        val page = usingDatabase {
            try {
                Databases.rows(backend, database, table, limit.toInt(), offset)
            } catch (_: NoSuchElementException) {
                throw ControlException(404, "TABLE_NOT_FOUND", "No table '$table' in '$database'. GET /db lists them.")
            }
        }
        return buildJsonObject {
            put("database", database)
            put("table", table)
            page.table.rows?.let { put("total", it) }
            put("offset", offset)
            put("columns", JsonArray(page.columns.map(::JsonPrimitive)))
            put("rows", JsonArray(page.rows.map(DbJson::row)))
            page.rowIds?.let { ids -> put("rowids", JsonArray(ids.map(::JsonPrimitive))) }
        }
    }

    private suspend fun queryDatabase(call: ControlCall): JsonObject {
        val (editor, database) = call.database()
        val body = call.jsonBody()
        requireOnlyKeys(body, "sql", "args", "limit")
        val sql = sqlOf(body)
        if (keywordOf(sql) !in READ_KEYWORDS) {
            throw ControlException(400, "NOT_A_QUERY", "query only reads data. Start the statement with ${READ_KEYWORDS.joinToString(", ")}. Use execute to change rows.")
        }
        val args = argsOf(body)
        val limit = when (val given = body["limit"]) {
            null -> DEFAULT_QUERY_ROWS
            else -> (given as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it in 1..MAX_QUERY_ROWS }?.toInt()
                ?: throw badRequest("'limit' must be a whole number from 1 to $MAX_QUERY_ROWS.")
        }
        val result = usingDatabase { editor.backend.query(database, sql, args, limit) }
        return buildJsonObject {
            put("database", database)
            put("columns", JsonArray(result.columns.map(::JsonPrimitive)))
            put("rows", JsonArray(result.rows.map(DbJson::row)))
            put("truncated", result.truncated)
        }
    }

    private suspend fun executeSql(call: ControlCall): JsonObject {
        val (editor, database) = call.database()
        val body = call.jsonBody()
        requireOnlyKeys(body, "sql", "args")
        val sql = sqlOf(body)
        if (keywordOf(sql) !in WRITE_KEYWORDS) {
            throw ControlException(
                400,
                "NOT_A_WRITE",
                "execute only changes rows: start the statement with ${WRITE_KEYWORDS.joinToString(", ")}. " +
                    "Use query to read. Schema changes (CREATE, DROP, ALTER) aren't allowed.",
            )
        }
        val args = argsOf(body)
        val result = usingDatabase { editor.execute(database, sql, args) }
        return buildJsonObject {
            put("database", database)
            put("changed", result.changedRows)
            put("snapshotTaken", result.snapshotTaken)
        }
    }

    private fun sqlOf(body: JsonObject): String =
        (body["sql"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw badRequest("Body needs 'sql', a string.")

    /** 문장이 하나인지 확인한 첫 키워드. */
    private fun keywordOf(sql: String): String = try {
        SqlText.singleStatementKeyword(sql)
    } catch (e: IllegalArgumentException) {
        throw badRequest(e.message.orEmpty())
    } ?: throw badRequest("'sql' is empty.")

    private fun argsOf(body: JsonObject): List<DbValue> = when (val given = body["args"]) {
        null -> emptyList()
        is JsonArray -> try {
            given.map(DbJson::arg)
        } catch (e: IllegalArgumentException) {
            throw badRequest(e.message.orEmpty())
        }
        else -> throw badRequest("'args' must be an array.")
    }

    private suspend fun ControlCall.database(): Pair<DatabaseEditor, String> {
        val editor = databases() ?: throw ControlException(
            409,
            "DATABASE_DISABLED",
            "No database is registered in this app. Register a Room database with withBoggart() from boggart-room.",
        )
        val name = pathParams.getValue("database")
        if (name !in editor.backend.databases()) throw ControlException(404, "DATABASE_NOT_FOUND", "No database '$name'. GET /db lists them.")
        return editor to name
    }

    /** 백엔드 약속의 실패를 응답으로 바꾼다. 열 수 없는 데이터베이스는 409, SQL 오류는 400. */
    private inline fun <T> usingDatabase(block: () -> T): T = try {
        block()
    } catch (e: IllegalArgumentException) {
        throw ControlException(409, "DATABASE_UNAVAILABLE", e.message.orEmpty())
    } catch (e: DatabaseSqlException) {
        throw ControlException(400, "SQL_ERROR", e.message.orEmpty())
    }

    // ---- 공통 ----

    private fun ControlCall.jsonBody(): JsonObject {
        val text = body?.takeIf { it.isNotBlank() } ?: throw badRequest("This command needs a JSON body.")
        val element = try {
            ControlJson.strict.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw ControlException(400, "INVALID_JSON", e.message.orEmpty())
        }
        return element as? JsonObject ?: throw ControlException(400, "INVALID_JSON", "Body must be a JSON object.")
    }

    private fun ControlCall.longParam(name: String): Long? =
        query[name]?.let { it.toLongOrNull() ?: throw badRequest("'$name' must be a number.") }

    private fun requireOnlyKeys(body: JsonObject, vararg keys: String) {
        val unknown = body.keys - keys.toSet()
        if (unknown.isNotEmpty()) throw badRequest("Unknown field ${unknown.joinToString { "'$it'" }}. Only ${keys.joinToString { "'$it'" }} is accepted.")
    }

    private fun checkSource(value: String): String =
        value.takeIf { it in ORIGINS } ?: throw badRequest("Unknown source '$value'. Use one of ${ORIGINS.joinToString()}.")

    private fun checkTarget(value: String): String =
        value.takeIf { it == TEMPORARY || it == SAVED } ?: throw badRequest("Unknown target '$value'. Use temporary or saved.")

    private fun lastId(exchanges: List<Exchange>): Long = exchanges.lastOrNull()?.id ?: 0

    private fun error(status: Int, code: String, message: String) = ControlResponse(
        status,
        buildJsonObject {
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        },
    )

    private fun badRequest(message: String) = ControlException(400, "BAD_REQUEST", message)

    private fun readOnly(message: String) = ControlException(409, "READ_ONLY", message)

    private companion object {
        const val TEMPORARY = "temporary"
        const val SAVED = "saved"
        const val PRESET = "preset"
        const val OTHER = "other"
        val ORIGINS = listOf(TEMPORARY, SAVED, PRESET, OTHER)

        const val DEFAULT_LIMIT = 50
        const val DEFAULT_WAIT_MS = 10_000L
        const val MAX_WAIT_MS = 120_000L

        val ID_PARAM = ControlParam("id", "path", "Rule id.", required = true)
        val SOURCE_PARAM = ControlParam("source", "query", "Limit to one source: temporary, saved, preset, or other.", enum = ORIGINS)
        val CALL_FILTERS = listOf(
            ControlParam("method", "query", "HTTP method, e.g. GET."),
            ControlParam("host", "query", "Exact host."),
            ControlParam("path", "query", "Path glob as in rule matchers: * is one segment, ** is any number of segments."),
        )
        val KIND_PARAM = ControlParam("kind", "path", "Storage kind.", required = true, enum = StorageKind.ALL)
        val FILE_PARAM = ControlParam(
            "file",
            "path",
            "File name: the name passed to getSharedPreferences, or the name a DataStore was registered with.",
            required = true,
        )
        val KEY_PARAM = ControlParam("key", "path", "Key in the file.", required = true)
        val DATABASE_PARAM = ControlParam("database", "path", "Database name, as registered with withBoggart() (GET /db lists them).", required = true)
        const val DEFAULT_PAGE_ROWS = 50
        const val MAX_PAGE_ROWS = 500
        const val DEFAULT_QUERY_ROWS = 100
        const val MAX_QUERY_ROWS = 1000
        val READ_KEYWORDS = listOf("SELECT", "WITH", "VALUES", "EXPLAIN")
        val WRITE_KEYWORDS = listOf("INSERT", "UPDATE", "DELETE", "REPLACE", "WITH")
        val VALUE_BODY = """{"type"?: ${PrefValue.TYPE_NAMES.joinToString(" | ") { "\"$it\"" }}, "value": <value>}"""
        const val RULE_BODY = """A rule as in rules.json: {"name"?, "matcher"?: {"method", "host", "path", "query", "headers"}, """ +
            """"override": {"type": "replace" | "patch" | "jsonPatch" | "fail", ...}, "enabled"?}. The id comes from the path."""

        fun modeName(mode: Mode): String = mode.name.lowercase()
    }
}
