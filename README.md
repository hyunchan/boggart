<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/boggart-dark.svg">
    <img src="docs/assets/boggart-light.svg" alt="Boggart" width="96">
  </picture>
</p>

# Boggart

**English** · [한국어](README.ko.md)

Boggart is a runtime debug tool for Android apps. Change API responses and stored values from inside the app, see how it copes, and undo it when you're done.

- **Change one value** in a real response and keep everything else live.
- **Answer instead of the server** with a status, headers and body you choose.
- **Make the request fail** with a timeout, a dropped connection or no network.
- **Change stored values** in SharedPreferences without reinstalling or clearing data, and put them back afterwards.

<table>
  <tr>
    <td><img src="docs/assets/screens/en/list.png" width="200" alt="The sample app with the Boggart bubble"></td>
    <td><img src="docs/assets/screens/en/quick-edit.png" width="200" alt="Quick edit on a captured response"></td>
    <td><img src="docs/assets/screens/en/respond.png" width="200" alt="Stub response instead of the server"></td>
    <td><img src="docs/assets/screens/en/rules.png" width="200" alt="Rule list"></td>
  </tr>
  <tr>
    <td>The bubble over your app</td>
    <td>Quick edit</td>
    <td>Stub response</td>
    <td>Rules</td>
  </tr>
</table>

A boggart is a creature from British folklore; in Harry Potter it takes the shape of whatever its viewer fears most. Boggart brings your app's feared responses and states to life on purpose, and turning them off is called `riddikulus`, after the spell that defeats one.

## Contents

- [Quick start](#quick-start)
- [Your first rule](#your-first-rule)
- [Choosing how to change a response](#choosing-how-to-change-a-response)
- [Managing rules](#managing-rules)
- [QA recipes](#qa-recipes)
- [Presets: shipping scenarios with the build](#presets-shipping-scenarios-with-the-build)
- [Sequences: responses in turn](#sequences-responses-in-turn)
- [Changing stored values](#changing-stored-values)
- [Controlling Boggart from the command line](#controlling-boggart-from-the-command-line)
- [Configuration](#configuration)
- [Release builds](#release-builds)
- [Sample app](#sample-app)
- [Known limitations](#known-limitations)
- [Licence](#licence)

## Quick start

### Requirements

| Requirement | Version |
|---|---|
| minSdk | 24 |
| compileSdk | 36 or higher (37 or higher with `ktor-client-okhttp` 3.6 or later) |
| Kotlin | 2.x |
| HTTP client | OkHttp 5 (including Retrofit) or Ktor 3 |

### 1. Add the dependencies

Boggart is on Maven Central, and the [release notes](https://github.com/hyunchan/boggart/releases) list what changed in each version. Use the real implementation in debug builds and the no-op one in release builds, so your app code stays the same for both.

```kotlin
dependencies {
    debugImplementation("io.github.hyunchan.boggart:boggart-android:0.10.0")
    debugImplementation("io.github.hyunchan.boggart:boggart-okhttp:0.10.0") // if you use OkHttp or Retrofit
    debugImplementation("io.github.hyunchan.boggart:boggart-ktor:0.10.0")   // if you use Ktor
    debugImplementation("io.github.hyunchan.boggart:boggart-datastore:0.10.0") // if you use Preferences DataStore
    debugImplementation("io.github.hyunchan.boggart:boggart-room:0.10.0")      // if you use Room
    releaseImplementation("io.github.hyunchan.boggart:boggart-noop:0.10.0")
}
```

Boggart installs itself when the app starts, so you don't need any setup code in your `Application`.

To use Boggart in another build type, such as `qa` or `staging`, add the same dependencies with that build type's configuration (`"qaImplementation"(…)`), and use `boggart-noop` for every build type you ship to users.

### 2. Attach it to your HTTP client

**OkHttp and Retrofit**: add it as an application interceptor, not with `addNetworkInterceptor`.

```kotlin
val okHttp = OkHttpClient.Builder()
    .addInterceptor(BoggartInterceptor())
    .build()

val retrofit = Retrofit.Builder()
    .baseUrl("https://api.example.com/")
    .client(okHttp)
    .build()
```

**Ktor**: wrap the engine. Even if Ktor uses the OkHttp engine, don't add the interceptor as well, or every call is captured twice.

```kotlin
val client = HttpClient(OkHttp.withBoggart()) {
    install(ContentNegotiation) { json() }
}
```

### 3. Run the app

Run a debug build and make a request. A small bubble appears over your app with the number of calls Boggart captured. Tap it to open Boggart, or open it from code with `BoggartAndroid.openUi(context)`. Long-press the bubble to go straight to your rules, and drag it to move it.

## Your first rule

1. **Open the call.** Tap the bubble. If it shows 1, you land on that call directly; if it shows more, you see the call list, grouped by endpoint.
2. **Change a value.** Quick edit is selected and shows the real response as a tree. Tap a value, for example a `title`, and enter a new one.
3. **Create the rule.** Tap **Create quick edit rule** at the bottom. Boggart closes and you're back in your app.
4. **Reload in the app.** Rules apply from the next request, so pull to refresh or reopen the screen. The bubble now shows the Boggart face with the number of rules switched on, and the new call is marked **Changed**. Changed means Boggart applied a rule to the call, whether or not the app could handle the result.
5. **Undo it.** Open **Rules**, tap **Clear all** under Temporary, then **OK** in the Riddikulus! dialog. Rules you create are temporary, so they also disappear when the app restarts.

## Choosing how to change a response

| | What it does | Use it when |
|---|---|---|
| **Quick edit** | Change, remove or replace values in the real response tree. An array can be emptied, cut down to its first few items, or lose one item | You want the real response with one thing different: a long title, a missing field, an empty list |
| **Manual edit** | Edit the response body as text. Boggart keeps only what you changed, so the rest stays live. A changed array is replaced whole | Bigger reshaping that is quicker to type than to tap |
| **Stub response** | Don't call the server. Either **Return a response** (status, headers, body) or raise a **Network error** (timeout, connection reset, unknown host, or an `IOException` with your own message) | Error statuses, broken bodies, failures, or endpoints that don't exist yet |

Any rule can add a delay. The ⓘ next to **Create a rule** explains all three in the app.

Quick edit and manual edit work on JSON responses only; for anything else, use **Stub response**. An edited body is validated before it's delivered. If it fails (by default, if it isn't valid JSON), the app gets the original response and the call is marked **Not applied**. To make the app receive broken JSON on purpose, use **Stub response** with a broken body.

A rule created from a call matches that call's method, host and path. You can change the match, including query and header conditions, in the rule editor.

## Managing rules

Rules come from three places.

| Source | Where it comes from | Lifetime |
|---|---|---|
| **Temporary** | Created from a call in the app | Until the app restarts. **Save** keeps it |
| **Saved** | A temporary rule you saved | Survives restarts |
| **Presets** | `rules.json` in your debug assets | Ships with the build. You can only switch them on or off |

- **One rule per request.** Boggart looks in Temporary, then Saved, then Presets, and applies the first rule that's switched on and matches. Within a source, the earlier rule wins. A rule that can never apply because an earlier one fully covers it is marked **Shadowed** in the rule list.
- **Removing rules (riddikulus).** **Clear all** removes every temporary rule at once; the ⋮ menu on a rule removes just that one. In code: `Boggart.riddikulus()` or `Boggart.riddikulus(ruleId)` (see [Release builds](#release-builds)).
- **Modes.** Switch them from the top of the call list.

| Mode | Shown as | What happens | Use it to |
|---|---|---|---|
| `Active` (default) | Rules on | Calls that match a rule are changed; everything else is real | Test day to day |
| `Paused` | Rules paused | Rules are kept but not applied. Calls are still recorded | Compare before and after, or check a server fix |
| `Offline` | Offline | Calls that match a rule are answered; all others fail with `UnknownHostException` | Check offline screens, or build against prepared responses only |
| `Off` | Off | Nothing is changed or recorded. Can only be set in code | Rule Boggart out as the cause of a problem |

- **Slow network.** **Delay**, next to the mode, makes every call wait 1, 3 or 5 seconds longer, on top of any rule's own delay, so you can check loading states across the whole app. It applies in `Active` and `Offline`, and the bubble shows it while it's on. Set it to **None** to turn it off.

## QA recipes

| To see how the app handles… | Do this |
|---|---|
| An empty list | Quick edit: ⋯ on the array → **Make it an empty array** |
| A shorter list | Quick edit: ⋯ on the array → **Keep only the first few** |
| A missing or wrongly typed field | Quick edit: tap the value, then remove it or change its type (for example a number to text) |
| A server error | Stub response → Return a response → 500 (or 401, 403, 404, 503) |
| A response the app can't parse | Stub response → Return a response, with a broken body |
| A timeout | Stub response → Network error → Timeout |
| No network | Mode → Offline |
| A slow response | Any rule, with a delay |
| A slow network everywhere | Delay → 3 s |
| A retry after a failure | A [sequence](#sequences-responses-in-turn) rule: 500, then the real response |
| Failures now and then | A [chance](#failing-some-of-the-time) rule, e.g. 30% timeouts |

The [sample app](#sample-app) ships a preset for most of these.

## Presets: shipping scenarios with the build

Put rules in your debug source set to share scenarios with your team. They appear under **Presets**.

```
src/debug/assets/boggart/rules.json
src/debug/assets/boggart/bodies/user-404.json
```

```json
{
  "rules": [
    {
      "id": "user-404",
      "name": "User not found",
      "matcher": { "method": "GET", "path": "/api/v1/users/*" },
      "override": { "type": "replace", "status": 404, "bodyFile": "user-404.json", "delayMs": 500 },
      "enabled": false
    },
    {
      "id": "first-title",
      "name": "Rename the first article",
      "matcher": { "method": "GET", "path": "/api/v1/feed" },
      "override": { "type": "jsonPatch", "ops": [
        { "op": "replace", "path": "/0/title", "value": "Boggart" },
        { "op": "remove", "path": "/1" }
      ] },
      "enabled": false
    },
    {
      "id": "profile-patch",
      "name": "Change the profile name",
      "matcher": { "path": "/api/v1/me" },
      "override": { "type": "patch", "patch": { "name": "Boggart", "avatar": null } },
      "enabled": false
    },
    {
      "id": "checkout-timeout",
      "name": "Checkout times out",
      "matcher": { "method": "POST", "path": "/api/v1/checkout/**" },
      "override": { "type": "fail", "kind": { "type": "timeout" }, "delayMs": 3000 },
      "enabled": false
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `version` | Optional. The file format version; there is only `1` so far, so you can leave it out |
| `id` | Unique within the file. Boggart remembers whether a preset is switched on by its id |
| `name` | Shown in the rule list. Defaults to the id |
| `enabled` | Whether the preset starts switched on. Defaults to `true` |
| `matcher.path` | Path glob. `*` matches one segment, `**` zero or more. A trailing slash doesn't matter |
| `matcher.method` / `host` | Case-insensitive. Leave out to match any |
| `matcher.query` / `headers` | `{"name": "value"}`. A value of `*` only checks that it's present |
| `override.type` | `jsonPatch` (quick edit) / `patch` (manual edit) / `replace` (return a response) / `fail` (network error) / `sequence` (responses in turn, see [Sequences](#sequences-responses-in-turn)) / `chance` (some calls only, see [Failing some of the time](#failing-some-of-the-time)) |
| `override.ops` (`jsonPatch`) | Array of `{"op": "add" \| "remove" \| "replace", "path": "/0/title", "value": …}` (JSON Patch, RFC 6902). Paths are JSON Pointers (RFC 6901). If any op can't be applied, the whole patch is dropped and the original is delivered |
| `override.patch` (`patch`) | The fields to change (JSON Merge Patch, RFC 7396). A `null` value removes the field; arrays are replaced whole |
| `override.status` / `headers` / `body` / `bodyFile` (`replace`) | The response to return. `bodyFile` is a file name under `bodies/` and can't be combined with `body` |
| `override.kind.type` (`fail`) | `timeout` / `connectionReset` / `unknownHost` / `custom` (with `message`) |
| `override.delayMs` | Optional delay for any override. In a `sequence`, each step has its own |
| `override.steps` / `then` (`sequence`) | The steps in order, and what happens after the last one: `last` / `loop` / `original`. A step is an override, or `{"times": 3, "override": …}` to use it several calls in a row |
| `override.percent` / `override` (`chance`) | Chance in percent (1–99), and the override to apply when it hits |

A preset with `"enabled": true` is on for everyone who installs the build, so keep presets at `false` and switch them on in the app. Boggart remembers which ones you switched on.

Presets and saved rules apply from the app's very first request. Boggart reads them when the app starts, and a request made before they're ready waits for them, for up to 0.5 seconds.

## Sequences: responses in turn

A `sequence` override answers successive matching calls with its steps in turn: the first call gets the first step, the next call the second, and so on. Use it to check retries, token refresh and back-off.

```json
{
  "id": "user-retry",
  "name": "User: 500, then a timeout, then the real response",
  "matcher": { "method": "GET", "path": "/api/v1/users/*" },
  "override": {
    "type": "sequence",
    "steps": [
      { "type": "replace", "status": 500 },
      { "type": "fail", "kind": { "type": "timeout" }, "delayMs": 2000 }
    ],
    "then": "original"
  },
  "enabled": false
}
```

- **Steps.** Each step is any other override (`replace`, `patch`, `jsonPatch`, `fail` or `chance`) with its own `delayMs`. To use a step several calls in a row, wrap it: `{ "times": 3, "override": { "type": "replace", "status": 500 } }` (1–1000). For example, three 500s then `"then": "original"` makes only the first three calls fail.
- **After the last step.** `then` is `last` (default, keep sending the last step), `loop` (start again from the first) or `original` (let calls reach the server). In offline mode, `original` fails like a call without a rule.
- **What counts.** Every call the rule matches moves it on, whatever the app does with the response. Calls in paused or off mode don't count.
- **Starting over.** The position is kept in memory. It starts over when the app restarts, when the rule is changed or switched off and on, when you tap **Reset to the first** in the rule editor, and on `riddikulus`, `POST /reset` or putting the rule again over remote control.
- **One position per rule.** With a broad path such as `/users/*`, all matching calls share it.
- **In the app.** The rule list shows which response is next, and a call shows which response it got (`step` in remote control, counted from 0). In the rule editor, tap a step to edit it, including its repeat count and chance; the ⋮ menu moves, duplicates or removes it, and **Add step** adds a stub response or a network error. To build a sequence from scratch, open a rule and choose **Turn into a sequence** from the ⋮ menu. On a call answered by a sequence, **Add as a sequence step** in the ⋮ menu appends what you've set up to the end of that sequence.

### Failing some of the time

A `chance` override applies its override to some calls only, picked at random, and lets the rest reach the server. Use it to see how the app copes with a flaky network.

```json
"override": { "type": "chance", "percent": 30, "override": { "type": "fail", "kind": { "type": "timeout" } } }
```

- `percent` is 1–99. The inner override can be anything except `sequence` and `chance`.
- Calls it lets through are captured as original and still show the rule, so you can tell them from calls no rule matched.
- A `chance` can also be a step in a sequence.

## Changing stored values

Boggart also changes what your app has saved on the device, so you can put the app into a state (a flag set, a token expired, a counter reset) without reinstalling it or clearing its data.

- **SharedPreferences** work with no setup.
- **Preferences DataStore** needs one call where you create it, because Boggart can't find your instance on its own. Add `boggart-datastore` ([dependencies](#1-add-the-dependencies)) and wrap the store; `boggart-noop` has the same function, so release builds compile unchanged.

```kotlin
val Context.settings by preferencesDataStore("settings").withBoggart()     // shown as "settings"
val store = PreferenceDataStoreFactory.create { … }.withBoggart("session")  // or give the name yourself
```

`withBoggart()` hands back the same instance and doesn't sit in your app's reads or writes. Proto DataStore and multi-process DataStore aren't supported.

In the app, open the **Storage** tab next to **Network** on Boggart's first screen and pick a file under **SharedPreferences** or **DataStore**: tap a key to edit, delete or restore it, flip a boolean with its switch, and add a key or clear the file from ⋮. **Restore all** at the top puts back everything Boggart changed. Boggart edits through the same instance the app uses, so SharedPreferences listeners are called, DataStore flows emit the new value, and nothing has to restart. A value the app reads only once at startup takes effect after you restart the app: **Restart app** in the ⋮ menu (on the changed-values band or in a file) closes the app and opens it again from its first screen. Temporary rules, captured calls, the mode and the delay are cleared; stored values and saved rules stay.

The same is available over [remote control](#controlling-boggart-from-the-command-line):

| Command | What it does |
|---|---|
| `GET /storage` | Every file with each value and its type, per storage kind. `kind` is `sharedPreferences` (files named as the app passes them to `getSharedPreferences`) or `dataStore` (the name it was registered with). `changes` lists the keys Boggart changed, with their values before the change. `presets` lists the [storage presets](#storage-presets) |
| `GET /storage/{kind}/{file}` | One file |
| `PUT /storage/{kind}/{file}/{key}` | `{"value": false}` sets a value. A new key needs a `type`: `string`, `int`, `long`, `float`, `double` (DataStore only), `boolean` or `stringSet` (an array of strings). An existing key keeps its type. A DataStore `byteArray` is shown as base64 and can't be changed, only deleted and restored |
| `DELETE /storage/{kind}/{file}/{key}` | Removes a key, as if the app had never written it |
| `DELETE /storage/{kind}/{file}` | Removes every key in a file |
| `POST /storage/restore` | Puts back every value Boggart changed, and every [Room database](#room-databases) it changed |
| `POST /storage/presets/{id}` | Applies a [storage preset](#storage-presets). `applied` lists each key it changed, with its value before. If any value can't be written, nothing is (409 with the reasons) |
| `POST /app/restart` | Restarts the app so values read at startup take effect. The app must be on screen (409 `APP_NOT_VISIBLE` otherwise, since Android doesn't let a background app reopen itself). Poll `GET /status` until it answers again |

```bash
curl -X PUT localhost:8765/storage/sharedPreferences/settings/launch_count -d '{"value": 0}'
curl -X PUT localhost:8765/storage/sharedPreferences/session/token -d '{"type": "string", "value": "expired"}'
curl -X DELETE localhost:8765/storage/sharedPreferences/settings/last_seen_version
```

Percent-encode a `/` in a key as `%2F`. Files written with `EncryptedSharedPreferences` are listed with `"encrypted": true` and can't be changed. Boggart remembers each key's value from before it first changed it, so `POST /storage/restore` or `POST /reset` puts the app back as it was, even after the app has restarted. Restoring also overwrites anything the app wrote to those keys in the meantime. To turn this off, set `preferences = false`.

### Storage presets

To put the app into a prepared state in one go (a first launch, a logged-out user, a user who has seen every tip), list the values in `storage.json` next to `rules.json` in your debug assets:

```
src/debug/assets/boggart/storage.json
```

```json
{
  "version": 1,
  "presets": [
    {
      "id": "logged-out",
      "name": "Logged out, first launch",
      "description": "Clears the session and resets the launch counter",
      "values": {
        "sharedPreferences": {
          "settings": {
            "launch_count": { "type": "int", "value": 0 },
            "last_seen_version": null
          },
          "session": null
        },
        "dataStore": {
          "userPrefs": { "show_ids": { "type": "boolean", "value": true } }
        }
      }
    }
  ]
}
```

| Field | Meaning |
|---|---|
| `id` | Unique within the file. Used by `POST /storage/presets/{id}` |
| `name`, `description` | Shown in the app. `name` defaults to the `id` |
| `values` | Storage kind → file → key → `{"type", "value"}`, the same shape `GET /storage` shows, so you can copy values from it. `type` is required. A key set to `null` is deleted; a file set to `null` is cleared |

The presets appear at the top of the **Storage** tab. Tap one to see what it changes, then **Apply**, or **Apply and restart** for values the app reads at startup. A preset isn't switched on like a rule preset: it writes the values once, and the app can change them afterwards. **Restore all** puts back what it changed. Boggart checks every value before writing any (a DataStore must be registered and opened by the app, and an existing key keeps its type), so a preset is applied completely or not at all. Boggart reads the file each time, so an edited file shows up after you reinstall the app. If it can't read the file, the tab says why.

### Room databases

Boggart can also show what's in a Room database, run SQL on it and put it back afterwards. Like DataStore, it needs one call where you build the database: add `boggart-room` ([dependencies](#1-add-the-dependencies)) and wrap it. `boggart-noop` has the same function.

```kotlin
val db = Room.databaseBuilder(context, AppDatabase::class.java, "app.db").build().withBoggart()  // shown as "app.db"
```

The registered databases appear at the bottom of the **Storage** tab. Open one to see its tables, and a table to page through its rows. Tap a row to change its values (each cell keeps or changes its type: `INTEGER`, `REAL`, `TEXT` or `NULL`) or delete it. Views and BLOB cells are read-only. Changes go through the same snapshot as the commands below, so **Restore all** in the tab, or **Restore** on a database, puts it back.

The name defaults to the database file name. An in-memory database needs one: `withBoggart("cache")`. Boggart uses the app's own connection rather than opening the file again, so a change shows up at once in the app's flows and LiveData. `boggart-room` doesn't add Room to your app; it uses the version you already have, from Room 2.0 (AndroidX) on. Databases built with `setDriver()` aren't supported yet; `GET /db` lists them with the reason.

| Command | What it does |
|---|---|
| `GET /db` | Every registered database with its tables and views: each column's declared type, `notNull` and `primaryKey` (its position in the key, 0 if not part of it), and each table's row count. Room's own tables are left out |
| `GET /db/{database}/tables/{table}` | One page of rows in rowid order. `limit` (default 50, up to 500) and `offset` pick the page. `rowids` gives each row's rowid |
| `POST /db/{database}/query` | `{"sql": "SELECT …", "args": [42], "limit": 100}` runs one `SELECT` (or `WITH`, `VALUES`, `EXPLAIN`) statement and returns `columns` and `rows`. `?` placeholders take `args` in order. `truncated` is true if there were more rows than `limit` (up to 1000). The statement runs in a transaction that is rolled back, so it never changes data |
| `POST /db/{database}/execute` | `{"sql": "UPDATE …", "args": […]}` runs one `INSERT`, `UPDATE`, `DELETE` or `REPLACE` statement and returns `changed`, the number of rows. Schema changes (`CREATE`, `DROP`, `ALTER`) aren't allowed |

```bash
curl localhost:8765/db
curl -X POST localhost:8765/db/app.db/query -d '{"sql": "SELECT id, name FROM user WHERE id = ?", "args": [42]}'
curl -X POST localhost:8765/db/app.db/execute -d '{"sql": "UPDATE user SET premium = 1 WHERE id = ?", "args": [42]}'
```

Each row is an array in column order. A BLOB is shown as `{"blob": "<base64>"}`, and an argument can be one too.

Before Boggart first changes a database, it saves a copy of every table's rows, and `GET /db` marks the database `"changed": true`. `POST /storage/restore` or `POST /reset` puts that copy back in one transaction, which also undoes rows the app wrote since. The copy is kept in the app's files, so it works after the app restarts (in memory with `persistence = false`). Copying takes longer for a large database. Full-text search (FTS) tables aren't copied; one that indexes another table follows it back.

## Controlling Boggart from the command line

Everything the screens do can also be done over adb, without touching the UI. Each command takes and returns JSON, so AI agents and test scripts can drive Boggart directly: check which calls the app made, add or change rules, switch presets on and off, change the mode, and change [stored values](#changing-stored-values).

Boggart opens a local socket when the debug app starts. Forward it to your computer once per device, then use `curl`:

```bash
adb forward tcp:8765 localabstract:boggart-<applicationId>
curl localhost:8765/            # every command with its parameters
curl localhost:8765/status
```

The exact `adb forward` line is also printed to logcat under the `Boggart` tag. Only adb shell and the app itself can connect; other apps on the device are refused. Requests from web pages open on your computer are refused too.

| Command | What it does |
|---|---|
| `GET /status` | Mode, delay, rule counts, and `lastId`, the id of the latest captured call |
| `GET /calls?since=&method=&host=&path=&limit=` | Captured calls without bodies, in the order the app received them. `startedAtMs` is when the app sent the request, `timestampMs` when it got the response (after any delay). `path` is a glob as in rules |
| `GET /calls/{id}` | One call with its request, the server's response and the response the app received |
| `GET /calls/wait?since=&path=&timeoutMs=` | Waits until the app has received a matching response (after any delay) and returns the call. Answers 408 if none arrives in time |
| `DELETE /calls` | Clears captured calls |
| `GET /rules?source=` | Rules in the order they're tried. `source` is `temporary`, `saved`, `preset` or `other` |
| `PUT /rules/{id}?target=` | Creates or replaces a rule. The body is a rule as in `rules.json`. `target` is `temporary` (default) or `saved` |
| `PATCH /rules/{id}` | `{"enabled": false}` turns a rule off. Works for presets too |
| `DELETE /rules/{id}` | Deletes a temporary or saved rule |
| `POST /rules/import?target=&replace=` | Applies a whole rules document, e.g. one test scenario |
| `GET /mode`, `PUT /mode` | `{"mode": "offline"}`. One of `active`, `paused`, `offline`, `off` |
| `GET /delay`, `PUT /delay` | `{"delayMs": 3000}` makes every call that much slower, 0 to 60000. `0` turns it off |
| `POST /reset` | Removes temporary rules, clears captured calls, starts sequences over, puts back stored values and databases Boggart changed, turns the delay off and sets the mode back to `active` |

A typical test step:

```bash
# 1. Make the user endpoint fail
curl -X PUT localhost:8765/rules/user-500 -d '{"matcher":{"path":"/users/*"},"override":{"type":"replace","status":500}}'

# 2. Note the latest call id, trigger the screen in the app, then wait for the call
since=$(curl -s localhost:8765/status | jq .calls.lastId)
curl "localhost:8765/calls/wait?since=$since&path=/users/*&timeoutMs=10000"

# 3. Clean up before the next test
curl -X POST localhost:8765/reset
```

Pass `since` to `/calls/wait` so that a call made before the wait starts isn't missed. Failures return a non-2xx status with `{"error": {"code", "message"}}`. To turn remote control off, set `remoteControl = false` (see [Configuration](#configuration)).

### Using it from an AI agent (MCP)

The same socket also speaks [MCP](https://modelcontextprotocol.io) at `/mcp`, so agents get the commands as tools with typed inputs, including a full schema for rules. After `adb forward`, register it once. For Claude Code:

```bash
claude mcp add --transport http boggart http://localhost:8765/mcp
```

Other clients that support Streamable HTTP servers take the same URL. The tools are `boggart_status`, `boggart_set_mode`, `boggart_set_delay`, `boggart_reset`, `boggart_restart_app`, `boggart_list_calls`, `boggart_get_call`, `boggart_wait_for_call`, `boggart_list_rules`, `boggart_put_rule`, `boggart_set_rule_enabled`, `boggart_delete_rule`, `boggart_import_rules`, `boggart_get_storage`, `boggart_put_value`, `boggart_delete_value`, `boggart_apply_storage_preset`, `boggart_get_databases`, `boggart_query_database` and `boggart_execute_sql`. The server keeps no session, so it keeps working after the app restarts as long as the forward is in place. Run `adb forward` again after reconnecting the device.

**Choosing between curl and MCP.** Agents that can run shell commands (such as Claude Code) and test scripts can use every feature with the curl commands above. MCP is useful in clients without a shell, or when you want inputs checked against the rule schema. The tool definitions, rule schema included, come to about 21 KB, and depending on the client they may stay in the session's context throughout.

## Configuration

Boggart starts with the defaults below. To change them, call `BoggartAndroid.configure` in your `Application`. Settings you leave out keep their defaults.

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        BoggartAndroid.configure {
            mode = Mode.Active       // Active / Paused / Offline / Off
            delayMs = 0              // add this delay to every call, 0..60000 ms
            overlay = true           // show the bubble
            overlayWindowMs = 2_000  // calls within this time of each other are counted on the bubble as one batch
            overlayAnchor = OverlayAnchor.TopEnd  // corner the bubble starts in
            overlayExtraHorizontalDp = 0          // move it further in from that corner, 0..64
            overlayExtraVerticalDp = 0            // 0..96
            assetsDir = "boggart"    // assets/<assetsDir>/rules.json and storage.json
            loadAssets = true        // load rule and storage presets
            persistence = true       // keep saved rules and preset switches across restarts
            remoteControl = true     // accept commands over adb (see above)
            preferences = true       // let Boggart read, change and restore SharedPreferences and registered DataStores
        }
    }
}
```

- **Where the bubble sits.** The bubble starts 16 dp from the side and 30% of the way down the screen (or up, for a bottom corner), clear of toolbars and bottom navigation. If it covers something important, pick another corner with `overlayAnchor` (`TopStart`, `TopEnd`, `BottomStart`, `BottomEnd`) or move it further in with the extra margins. The margins are capped so the bubble never ends up in the middle; values outside the range are clamped and logged. Dragging the bubble still moves it anywhere.
- **Screens without the bubble.** `overlayFilter` chooses the screens that get the bubble. To leave out screens from other libraries, such as a login or payment SDK, filter by your app's code package: `overlayFilter = { it.javaClass.name.startsWith("com.example.") }`. Calls and remote control keep working on those screens. By default every screen gets it, except ones that never call `setContentView`.
- **Body size.** Bodies over 1 MiB aren't captured, and quick and manual edits aren't applied to them. Stub responses still work. Change the limit with `BoggartInterceptor(maxBodyBytes = …)` or `OkHttp.withBoggart(maxBodyBytes = …)`. Always pass it by name.
- **Stricter validation.** By default an edited body only has to be valid JSON. To check it against your own schema, set a validator in debug code with `Boggart.configure { validator = BodyValidator { body, mediaType -> … } }`. `Boggart.configure` changes engine settings such as this one; installation settings stay in `BoggartAndroid.configure` above. In the rule editor, untick **Pass the original on if validation fails** to deliver bodies that fail it.
- **Captured calls.** The last 200 calls are kept in memory only and are gone when the app restarts. Saved rules and preset switches are stored in the app's private storage.
- **Language.** The screens are in Korean on Korean devices and in English otherwise.
- **Resources.** All resource names start with `boggart_`, so they won't clash with yours.

### Turning off automatic installation

Boggart installs itself through [App Startup](https://developer.android.com/topic/libraries/app-startup). To install it yourself instead, for example only in some processes, remove its initializer in your debug manifest and call `BoggartAndroid.install(context) { … }` where you want it. Install it before your app makes its first request.

If your app already removes App Startup's `InitializationProvider` entirely, for example to initialise WorkManager yourself, Boggart won't install itself either. Call `BoggartAndroid.install(this)` in your `Application`.

```xml
<!-- src/debug/AndroidManifest.xml -->
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">
    <application>
        <provider
            android:name="androidx.startup.InitializationProvider"
            android:authorities="${applicationId}.androidx-startup"
            tools:node="merge">
            <meta-data
                android:name="io.github.hyunchan.boggart.android.BoggartInitializer"
                tools:node="remove" />
        </provider>
    </application>
</manifest>
```

## Release builds

`boggart-noop` provides `BoggartAndroid` (`configure`, `install`, `openUi`), `BoggartInterceptor`, `withBoggart` and `Mode` as no-ops, so the code above compiles in release builds unchanged. It doesn't install anything.

Everything else, such as `Boggart` (rules and validation from code), `Rule` and `BodyValidator`, exists only in the debug artifacts. Code that uses them has to live in the debug source set, or the release build won't compile.

Every build of this repository checks the sample app's release APK and fails if it contains any Boggart class beyond `boggart-noop`.

## Sample app

The `sample` module is a small to-do app that calls the public test API [JSONPlaceholder](https://jsonplaceholder.typicode.com/). It has a separate screen for an empty list, a server error, a parse failure and a connection failure, with a preset that triggers each.

```bash
./gradlew :sample:installDebug
```

Tap **Boggart** at the top right, open **Rules**, switch a preset on, then pull to refresh or open a to-do.

The app also keeps two settings in the SharedPreferences file `settings`, to try [Changing stored values](#changing-stored-values) with no setup. **Hide done** (`hide_completed`) is watched with a change listener, so the list changes as soon as you set it. The launch count under the title (`launch_count`) is read once when the app starts, so a change shows after a restart.

```bash
curl -X PUT localhost:8765/storage/sharedPreferences/settings/hide_completed -d '{"value": true}'
curl -X PUT localhost:8765/storage/sharedPreferences/settings/launch_count -d '{"value": 99}'   # restart the app to see 100
```

It also registers a Preferences DataStore with `withBoggart()`, shown as **userPrefs** under **DataStore**. Its `show_ids` value decides whether the list shows each to-do's `#number`, and the app watches it through the DataStore's `data` flow:

```bash
curl -X PUT localhost:8765/storage/dataStore/userPrefs/show_ids -d '{"type": "boolean", "value": false}'
```

The **Storage** tab also has two [storage presets](#storage-presets) that set all three values: **First launch** and **Returning user**.

The ☆ next to each to-do stars it in a Room table `star` in the database `sample.db`, registered with `withBoggart()`, to try [Room databases](#room-databases):

```bash
curl -X POST localhost:8765/db/sample.db/query -d '{"sql": "SELECT * FROM star"}'
curl -X POST localhost:8765/db/sample.db/execute -d '{"sql": "DELETE FROM star"}'   # the stars go at once
curl -X POST localhost:8765/storage/restore                                        # and come back
```

## Known limitations

- **Header matching differs by client.** With OkHttp, Boggart sees only the headers your app sets itself, not ones OkHttp adds later such as `Content-Type` or `User-Agent`. With Ktor it also sees headers added by plugins. Use header conditions for auth and custom headers.
- **Ktor engine instances.** If you wrap an engine instance (`HttpClient(engine.withBoggart())`), the client won't close it, as is usual in Ktor. If you wrap the factory (`HttpClient(OkHttp.withBoggart())`), the client closes it.
- **Bubble over dialogs.** The bubble isn't shown over dialogs or bottom sheets. Close them first, or open Boggart with `BoggartAndroid.openUi(context)`.
- **Screens without content.** The bubble isn't attached to an activity that never calls `setContentView`, such as a login SDK's screen that only launches a Custom Tab. Calls made while it's open are still captured, and remote control keeps working.
- **SharedPreferences in other processes.** Boggart changes the instance in the process that answers remote control, usually the main one. Another process that already has the file open sees the change the next time it loads the file.
- **Streaming and very large responses.** `text/event-stream` responses, and responses larger than the body limit, can't be captured or edited. Stub responses still work for them.

## Licence

Boggart is an independent project and isn't affiliated with or endorsed by J.K. Rowling, Warner Bros. or the Harry Potter franchise.

```
Copyright 2026 hyunchan

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```
