<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/boggart-dark.svg">
    <img src="docs/assets/boggart-light.svg" alt="Boggart" width="96">
  </picture>
</p>

# Boggart

[English](README.md) · **한국어**

Boggart는 안드로이드 앱의 런타임 디버그 도구입니다. 앱 안에서 API 응답과 저장된 값을 바꿔 앱이 어떻게 버티는지 보고, 끝나면 되돌립니다.

- **실제 응답의 값 하나만 바꾸고** 나머지는 그대로 받습니다.
- **서버 대신 응답합니다.** 상태 코드·헤더·바디를 정해 돌려줍니다.
- **요청을 실패시킵니다.** 타임아웃, 연결 끊김, 네트워크 없음.
- **저장된 값을 바꿉니다.** 재설치나 데이터 지우기 없이 SharedPreferences를 고치고, 끝나면 되돌립니다.

<table>
  <tr>
    <td><img src="docs/assets/screens/ko/list.png" width="200" alt="Boggart 버블이 뜬 샘플 앱"></td>
    <td><img src="docs/assets/screens/ko/quick-edit.png" width="200" alt="캡처된 응답의 빠른 편집"></td>
    <td><img src="docs/assets/screens/ko/respond.png" width="200" alt="서버 대신 응답"></td>
    <td><img src="docs/assets/screens/ko/rules.png" width="200" alt="규칙 목록"></td>
  </tr>
  <tr>
    <td>앱 위의 버블</td>
    <td>빠른 편집</td>
    <td>서버 대신 응답</td>
    <td>규칙</td>
  </tr>
</table>

보가트(Boggart)는 영국 민담에 나오는 존재로, Harry Potter에서는 보는 사람이 가장 두려워하는 모습으로 변신합니다. 앱이 두려워하는 응답과 상태를 일부러 불러내는 도구라서 이 이름을 붙였고, 규칙을 지우는 동작은 보가트를 물리치는 주문 이름을 따 `riddikulus`라고 부릅니다.

## 목차

- [빠른 시작](#빠른-시작)
- [첫 규칙 만들어 보기](#첫-규칙-만들어-보기)
- [응답을 바꾸는 방법 고르기](#응답을-바꾸는-방법-고르기)
- [규칙 관리](#규칙-관리)
- [QA 시나리오 모음](#qa-시나리오-모음)
- [프리셋: 빌드에 시나리오 싣기](#프리셋-빌드에-시나리오-싣기)
- [순차 응답: 차례로 다른 응답 보내기](#순차-응답-차례로-다른-응답-보내기)
- [저장된 값 바꾸기](#저장된-값-바꾸기)
- [명령줄로 제어하기](#명령줄로-제어하기)
- [설정](#설정)
- [release 빌드](#release-빌드)
- [샘플 앱](#샘플-앱)
- [알려진 제약](#알려진-제약)
- [라이선스](#라이선스)

## 빠른 시작

### 요구사항

| 항목 | 값 |
|---|---|
| minSdk | 24 |
| compileSdk | 36 이상 (`ktor-client-okhttp` 3.6 이상을 쓰면 37 이상) |
| Kotlin | 2.x |
| HTTP 클라이언트 | OkHttp 5(Retrofit 포함) 또는 Ktor 3 |

### 1. 의존성 추가

Boggart는 Maven Central에 있고, 버전별 변경 사항은 [릴리스 노트](https://github.com/hyunchan/boggart/releases)에 있습니다. debug에는 실제 구현을, release에는 아무 동작도 하지 않는 no-op 구현을 넣으면 앱 코드는 두 빌드에서 그대로 둘 수 있습니다.

```kotlin
dependencies {
    debugImplementation("io.github.hyunchan.boggart:boggart-android:0.10.0")
    debugImplementation("io.github.hyunchan.boggart:boggart-okhttp:0.10.0") // OkHttp·Retrofit을 쓰면
    debugImplementation("io.github.hyunchan.boggart:boggart-ktor:0.10.0")   // Ktor를 쓰면
    debugImplementation("io.github.hyunchan.boggart:boggart-datastore:0.10.0") // Preferences DataStore를 쓰면
    debugImplementation("io.github.hyunchan.boggart:boggart-room:0.10.0")      // Room을 쓰면
    releaseImplementation("io.github.hyunchan.boggart:boggart-noop:0.10.0")
}
```

Boggart는 앱이 시작될 때 스스로 설치되므로 `Application`에 설치 코드를 넣지 않아도 됩니다.

`qa`·`staging` 같은 다른 빌드 타입에서도 쓰려면 같은 의존성을 그 빌드 타입의 설정(`"qaImplementation"(…)`)으로 넣고, 사용자에게 배포하는 빌드 타입에는 모두 `boggart-noop`을 넣습니다.

### 2. HTTP 클라이언트에 연결

**OkHttp·Retrofit**: 애플리케이션 인터셉터로 붙입니다(`addNetworkInterceptor`가 아님).

```kotlin
val okHttp = OkHttpClient.Builder()
    .addInterceptor(BoggartInterceptor())
    .build()

val retrofit = Retrofit.Builder()
    .baseUrl("https://api.example.com/")
    .client(okHttp)
    .build()
```

**Ktor**: 엔진을 감쌉니다. Ktor가 OkHttp 엔진을 써도 인터셉터를 따로 붙이지 않습니다. 둘 다 붙이면 호출이 두 번 잡힙니다.

```kotlin
val client = HttpClient(OkHttp.withBoggart()) {
    install(ContentNegotiation) { json() }
}
```

### 3. 앱 실행

debug 빌드를 실행하고 요청을 보내면 앱 위에 작은 버블이 떠서 Boggart가 캡처한 호출 수를 보여 줍니다. 버블을 누르면 Boggart가 열립니다. 코드에서는 `BoggartAndroid.openUi(context)`로 엽니다. 버블을 길게 누르면 규칙 목록으로 바로 가고, 끌어서 옮길 수 있습니다.

## 첫 규칙 만들어 보기

1. **호출 열기.** 버블을 누릅니다. 버블 숫자가 1이면 그 호출로 바로 가고, 2 이상이면 엔드포인트별로 묶인 호출 목록이 나옵니다.
2. **값 바꾸기.** 빠른 편집이 선택되어 있고 실제 응답이 트리로 보입니다. 값(예: `title`)을 누르고 새 값을 넣습니다.
3. **규칙 만들기.** 아래의 **빠른 편집 규칙 만들기**를 누르면 Boggart가 닫히고 앱으로 돌아갑니다.
4. **앱에서 다시 불러오기.** 규칙은 다음 요청부터 적용되므로 당겨서 새로고침하거나 화면을 다시 엽니다. 버블에 보가트 얼굴과 켜진 규칙 수가 나오고, 새로 불러온 호출에는 **조작됨**이 붙습니다. 조작됨은 Boggart가 그 호출에 규칙을 적용했다는 표시로, 앱이 결과를 제대로 처리했는지와는 무관합니다.
5. **되돌리기.** **규칙**을 열고 임시 섹션의 **모두 지우기**를 누른 뒤 리디큘러스! 다이얼로그에서 **확인**을 누릅니다. 화면에서 만든 규칙은 임시 규칙이라 앱을 다시 시작해도 사라집니다.

## 응답을 바꾸는 방법 고르기

| | 하는 일 | 이럴 때 |
|---|---|---|
| **빠른 편집** | 실제 응답 트리에서 값을 고치거나 지웁니다. 배열은 비우거나, 처음 몇 개만 남기거나, 항목 하나를 지울 수 있습니다 | 실제 응답에서 한 가지만 다르게: 긴 제목, 빠진 필드, 빈 목록 |
| **직접 편집** | 응답 바디를 텍스트로 고칩니다. 바꾼 부분만 규칙이 되고 나머지는 실제 응답 그대로입니다. 배열은 바꾸면 통째로 교체됩니다 | 누르기보다 타이핑이 빠른 큰 변경 |
| **서버 대신 응답** | 서버를 부르지 않고, **응답 돌려주기**(상태 코드·헤더·바디)와 **네트워크 에러**(타임아웃, 연결 끊김, 호스트 없음, 직접 쓴 메시지의 `IOException`) 중 하나를 고릅니다 | 오류 상태 코드, 깨진 바디, 실패, 아직 없는 엔드포인트 |

어떤 규칙에나 지연을 붙일 수 있습니다. 앱에서는 **규칙 만들기** 옆 ⓘ에서 세 가지 방법의 설명을 볼 수 있습니다.

빠른 편집·직접 편집은 JSON 응답에만 쓸 수 있고, 그 밖의 응답은 **서버 대신 응답**을 씁니다. 편집한 바디는 전달 전에 검증하고, 검증에 실패하면(기본은 올바른 JSON이 아닐 때) 앱에는 원래 응답이 가고 그 호출은 **적용 안 됨**으로 표시됩니다. 앱이 깨진 JSON을 받게 하려면 **서버 대신 응답**에 깨진 바디를 넣습니다.

호출에서 만든 규칙은 그 호출의 메서드·호스트·경로에 맞춰집니다. 쿼리·헤더 조건을 포함한 매칭 조건은 규칙 편집 화면에서 바꿀 수 있습니다.

## 규칙 관리

규칙은 세 곳에서 옵니다.

| 출처 | 어디서 | 수명 |
|---|---|---|
| **임시** | 앱에서 호출을 보고 만든 규칙 | 앱을 다시 시작할 때까지. **저장**하면 남습니다 |
| **저장됨** | 저장한 임시 규칙 | 재시작 후에도 남습니다 |
| **프리셋** | debug 에셋의 `rules.json` | 빌드에 실립니다. 켜고 끄기만 할 수 있습니다 |

- **요청마다 규칙 하나.** 임시 → 저장됨 → 프리셋 순으로 보며, 켜져 있고 조건이 맞는 첫 규칙 하나만 적용합니다. 같은 출처 안에서는 먼저 있는 규칙이 이깁니다. 앞선 규칙에 조건이 완전히 덮여 적용될 일이 없는 규칙은 규칙 목록에 **가려짐**으로 표시됩니다.
- **규칙 지우기(리디큘러스).** **모두 지우기**로 임시 규칙을 한 번에 지우고, 규칙 하나는 줄 끝 ⋮ 메뉴로 지웁니다. 코드에서는 `Boggart.riddikulus()` 또는 `Boggart.riddikulus(ruleId)`([release 빌드](#release-빌드) 참고).
- **모드.** 호출 목록 위에서 바꿉니다.

| 모드 | 화면 이름 | 동작 | 이럴 때 |
|---|---|---|---|
| `Active` (기본) | 규칙 적용 | 규칙과 맞는 호출만 바꾸고 나머지는 실제 응답 그대로 | 평소 |
| `Paused` | 규칙 일시정지 | 규칙을 지우지 않고 멈춤. 호출은 계속 기록 | 규칙 적용 전후 비교, 서버 수정 확인 |
| `Offline` | 오프라인 | 규칙과 맞는 호출만 응답하고, 나머지는 `UnknownHostException`으로 실패 | 오프라인 화면 확인, 서버 없이 미리 만든 응답만으로 개발 |
| `Off` | 끔 | 바꾸지도 기록하지도 않음. 코드로만 지정 | Boggart가 원인인지 가려낼 때 |

- **느린 네트워크.** 모드 옆의 **지연**으로 모든 호출을 1·3·5초 더 기다리게 합니다. 규칙에 지연이 있으면 그 위에 더하므로, 앱 전체의 로딩 화면을 확인할 수 있습니다. `Active`·`Offline`에서 걸리고, 켜 두는 동안 버블에 표시됩니다. 끄려면 **없음**을 고릅니다.

## QA 시나리오 모음

| 앱이 이런 상황을 어떻게 처리하는지 보려면 | 이렇게 |
|---|---|
| 빈 목록 | 빠른 편집: 배열의 ⋯ → **빈 배열로** |
| 짧은 목록 | 빠른 편집: 배열의 ⋯ → **처음 몇 개만 남기기** |
| 빠지거나 형식이 틀린 필드 | 빠른 편집: 값을 눌러 지우거나 형식을 바꿈(예: 숫자 → 문자열) |
| 서버 오류 | 서버 대신 응답 → 응답 돌려주기 → 500 (또는 401, 403, 404, 503) |
| 앱이 파싱할 수 없는 응답 | 서버 대신 응답 → 응답 돌려주기에 깨진 바디 |
| 타임아웃 | 서버 대신 응답 → 네트워크 에러 → 타임아웃 |
| 네트워크 없음 | 모드 → 오프라인 |
| 느린 응답 | 어떤 규칙에든 지연을 붙임 |
| 앱 전체가 느린 네트워크 | 지연 → 3초 |
| 실패 뒤 재시도 | [순차 응답](#순차-응답-차례로-다른-응답-보내기) 규칙: 500, 그다음 실제 응답 |
| 가끔 나는 실패 | [확률](#가끔-실패시키기) 규칙(예: 30% 타임아웃) |

[샘플 앱](#샘플-앱)에는 이 중 대부분이 프리셋으로 들어 있습니다.

## 프리셋: 빌드에 시나리오 싣기

debug 소스셋에 규칙을 두면 팀과 시나리오를 공유할 수 있습니다. **프리셋**에 나옵니다.

```
src/debug/assets/boggart/rules.json
src/debug/assets/boggart/bodies/user-404.json
```

```json
{
  "rules": [
    {
      "id": "user-404",
      "name": "사용자 없음",
      "matcher": { "method": "GET", "path": "/api/v1/users/*" },
      "override": { "type": "replace", "status": 404, "bodyFile": "user-404.json", "delayMs": 500 },
      "enabled": false
    },
    {
      "id": "first-title",
      "name": "첫 기사 제목 바꾸기",
      "matcher": { "method": "GET", "path": "/api/v1/feed" },
      "override": { "type": "jsonPatch", "ops": [
        { "op": "replace", "path": "/0/title", "value": "Boggart" },
        { "op": "remove", "path": "/1" }
      ] },
      "enabled": false
    },
    {
      "id": "profile-patch",
      "name": "프로필 이름 바꾸기",
      "matcher": { "path": "/api/v1/me" },
      "override": { "type": "patch", "patch": { "name": "Boggart", "avatar": null } },
      "enabled": false
    },
    {
      "id": "checkout-timeout",
      "name": "결제 타임아웃",
      "matcher": { "method": "POST", "path": "/api/v1/checkout/**" },
      "override": { "type": "fail", "kind": { "type": "timeout" }, "delayMs": 3000 },
      "enabled": false
    }
  ]
}
```

| 필드 | 설명 |
|---|---|
| `version` | 선택. 파일 형식 버전이며 지금은 `1`뿐이라 생략해도 됩니다 |
| `id` | 파일 안에서 고유해야 합니다. 프리셋을 켰는지는 id로 기억합니다 |
| `name` | 규칙 목록에 보이는 이름. 비우면 id |
| `enabled` | 처음부터 켜 둘지. 기본값 `true` |
| `matcher.path` | 경로 글롭. `*`는 한 세그먼트, `**`는 0개 이상. 끝 슬래시는 구분하지 않습니다 |
| `matcher.method` / `host` | 대소문자 무시. 비우면 모두 매칭 |
| `matcher.query` / `headers` | `{"이름": "값"}`. 값이 `*`이면 존재만 검사 |
| `override.type` | `jsonPatch`(빠른 편집) / `patch`(직접 편집) / `replace`(응답 돌려주기) / `fail`(네트워크 에러) / `sequence`(순차 응답, [순차 응답](#순차-응답-차례로-다른-응답-보내기) 참고) / `chance`(일부 호출만, [가끔 실패시키기](#가끔-실패시키기) 참고) |
| `override.ops` (`jsonPatch`) | `{"op": "add" \| "remove" \| "replace", "path": "/0/title", "value": …}` 배열(JSON Patch, RFC 6902). 경로는 JSON Pointer(RFC 6901). 하나라도 적용할 수 없으면 패치 전체를 버리고 원본을 전달합니다 |
| `override.patch` (`patch`) | 바꿀 필드만 적습니다(JSON Merge Patch, RFC 7396). 값이 `null`이면 그 필드를 지우고, 배열은 통째로 교체합니다 |
| `override.status` / `headers` / `body` / `bodyFile` (`replace`) | 돌려줄 응답. `bodyFile`은 `bodies/` 아래 파일명이고 `body`와 함께 쓸 수 없습니다 |
| `override.kind.type` (`fail`) | `timeout` / `connectionReset` / `unknownHost` / `custom`(`message`) |
| `override.delayMs` | 어떤 규칙에나 붙일 수 있는 지연. `sequence`는 단계마다 따로 둡니다 |
| `override.steps` / `then` (`sequence`) | 차례대로 적용할 단계와, 마지막 단계 뒤 동작: `last` / `loop` / `original`. 단계는 조작 하나, 또는 여러 번 이어 쓸 때 `{"times": 3, "override": …}` |
| `override.percent` / `override` (`chance`) | 확률(1~99%)과, 걸렸을 때 적용할 조작 |

`"enabled": true`인 프리셋은 그 빌드를 설치한 모두에게 처음부터 켜지므로, `false`로 두고 앱에서 켜기를 권장합니다. 켜고 끈 상태는 기억됩니다.

프리셋과 저장 규칙은 앱의 첫 요청부터 적용됩니다. Boggart는 앱이 시작될 때 이 규칙들을 읽고, 다 읽기 전에 나간 요청은 최대 0.5초까지 기다립니다.

## 순차 응답: 차례로 다른 응답 보내기

`sequence` 조작은 규칙에 맞는 호출이 올 때마다 단계를 하나씩 차례로 적용합니다. 첫 호출은 첫 단계, 다음 호출은 두 번째 단계를 받습니다. 재시도, 토큰 갱신, 백오프 동작을 확인할 때 씁니다.

```json
{
  "id": "user-retry",
  "name": "사용자: 500, 타임아웃, 그다음 실제 응답",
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

- **단계.** 단계마다 다른 조작(`replace`, `patch`, `jsonPatch`, `fail`, `chance`)을 하나씩 쓰고, 지연(`delayMs`)도 단계마다 따로 둡니다. 한 단계를 여러 호출에 이어 쓰려면 `{ "times": 3, "override": { "type": "replace", "status": 500 } }`처럼 감쌉니다(1~1000). 예를 들어 500 세 번에 `"then": "original"`을 주면 처음 세 호출만 실패합니다.
- **마지막 단계 뒤.** `then`은 `last`(기본값, 마지막 단계를 계속 보냄), `loop`(처음부터 다시), `original`(실제 서버로 보냄) 중 하나입니다. 오프라인 모드에서 `original`은 규칙이 없는 호출처럼 실패합니다.
- **세는 기준.** 앱이 응답을 어떻게 처리했는지와 상관없이, 규칙에 맞은 호출마다 한 단계씩 나아갑니다. 규칙 일시정지·끔 모드의 호출은 세지 않습니다.
- **처음부터 다시.** 진행 위치는 메모리에만 있습니다. 앱을 다시 시작할 때, 규칙을 고치거나 껐다 켤 때, 규칙 편집 화면에서 **처음으로 되돌리기**를 누를 때, `riddikulus`·`POST /reset`을 부르거나 원격 제어로 규칙을 다시 넣을 때 처음부터 시작합니다.
- **규칙 하나에 위치 하나.** `/users/*`처럼 넓은 경로를 쓰면 맞는 호출이 모두 같은 위치를 나눠 씁니다.
- **화면에서.** 규칙 목록에 다음 차례가, 호출 상세에 그 호출이 받은 차례가 나옵니다(원격 제어에서는 0부터 세는 `step`). 규칙 편집 화면에서 단계를 누르면 반복 횟수와 확률까지 고칠 수 있고, ⋮ 메뉴로 옮기기·복제·지우기를, **단계 추가**로 서버 대신 응답이나 네트워크 에러 단계를 더합니다. 처음부터 만들려면 규칙을 열고 ⋮ 메뉴에서 **순차 응답으로 바꾸기**를 고릅니다. 순차 응답이 적용된 호출에서는 ⋮ 메뉴의 **순차 응답 단계로 추가**로 지금 만든 조작을 그 순차 응답의 마지막 단계로 덧붙입니다.

### 가끔 실패시키기

`chance` 조작은 무작위로 고른 일부 호출에만 안의 조작을 적용하고, 나머지는 실제 서버로 보냅니다. 불안정한 네트워크에서 앱이 어떻게 버티는지 볼 때 씁니다.

```json
"override": { "type": "chance", "percent": 30, "override": { "type": "fail", "kind": { "type": "timeout" } } }
```

- `percent`는 1~99입니다. 안의 조작은 `sequence`와 `chance`를 뺀 무엇이든 됩니다.
- 걸리지 않고 실제 서버로 간 호출은 원본으로 기록되지만 규칙 이름이 함께 남아, 규칙이 없는 호출과 구분됩니다.
- `chance`는 순차 응답의 단계로도 쓸 수 있습니다.

## 저장된 값 바꾸기

Boggart는 앱이 기기에 저장한 값도 바꿉니다. 재설치나 데이터 지우기 없이 앱을 원하는 상태(플래그 켜짐, 토큰 만료, 카운터 초기화 등)로 만들 때 씁니다.

- **SharedPreferences**는 따로 설정할 것이 없습니다.
- **Preferences DataStore**는 만드는 자리에서 한 번 등록해야 합니다. Boggart가 앱의 인스턴스를 스스로 찾을 수 없기 때문입니다. `boggart-datastore`를 추가하고([의존성](#1-의존성-추가)) 감싸면 됩니다. `boggart-noop`에도 같은 함수가 있어 release 빌드는 그대로 컴파일됩니다.

```kotlin
val Context.settings by preferencesDataStore("settings").withBoggart()     // "settings"로 보임
val store = PreferenceDataStoreFactory.create { … }.withBoggart("session")  // 이름을 직접 줄 수도 있음
```

`withBoggart()`는 같은 인스턴스를 그대로 돌려주고 앱의 읽기·쓰기에는 끼어들지 않습니다. Proto DataStore와 멀티 프로세스 DataStore는 지원하지 않습니다.

앱 안에서는 Boggart 첫 화면의 **네트워크** 옆 **저장소** 탭에서 **SharedPreferences**나 **DataStore** 아래 파일을 엽니다. 키를 눌러 값을 고치거나 지우거나 원래대로 되돌리고, boolean은 스위치로 바로 바꿉니다. 키 추가와 파일 비우기는 ⋮에 있습니다. 맨 위의 **모두 되돌리기**는 Boggart가 바꾼 값을 모두 원래대로 돌립니다. Boggart는 앱이 쓰는 것과 같은 인스턴스로 고치므로 SharedPreferences 리스너가 불리고 DataStore 흐름은 새 값을 내보내며, 다시 시작할 필요가 없습니다. 앱이 시작할 때 한 번만 읽는 값은 앱을 다시 시작해야 반영됩니다. 바뀐 값 띠나 파일 화면의 ⋮ 메뉴에서 **앱 다시 시작**을 누르면 앱을 닫고 첫 화면부터 다시 엽니다. 임시 규칙·캡처한 호출·모드·지연은 사라지고, 저장된 값과 저장 규칙은 남습니다.

[원격 제어](#명령줄로-제어하기)로도 같은 일을 할 수 있습니다.

| 명령 | 하는 일 |
|---|---|
| `GET /storage` | 저장 방식별 모든 파일과 값, 값의 타입. `kind`는 `sharedPreferences`(파일 이름은 앱이 `getSharedPreferences`에 넘기는 이름) 또는 `dataStore`(등록한 이름). `changes`는 Boggart가 바꾼 키와 바꾸기 전 값. `presets`는 [저장소 프리셋](#저장소-프리셋) 목록 |
| `GET /storage/{kind}/{file}` | 파일 하나 |
| `PUT /storage/{kind}/{file}/{key}` | `{"value": false}`로 값 쓰기. 새 키는 `type`이 필요: `string`·`int`·`long`·`float`·`double`(DataStore만)·`boolean`·`stringSet`(문자열 배열). 이미 있는 키는 타입을 유지. DataStore의 `byteArray`는 base64로 보이고 고칠 수 없으며 지우기와 되돌리기만 됨 |
| `DELETE /storage/{kind}/{file}/{key}` | 키 지우기. 앱이 한 번도 쓰지 않은 상태가 됨 |
| `DELETE /storage/{kind}/{file}` | 파일의 키 모두 지우기 |
| `POST /storage/restore` | Boggart가 바꾼 값과 [Room 데이터베이스](#room-데이터베이스)를 모두 원래대로 |
| `POST /storage/presets/{id}` | [저장소 프리셋](#저장소-프리셋)을 적용합니다. `applied`에 바뀐 키와 바꾸기 전 값이 담깁니다. 쓸 수 없는 값이 하나라도 있으면 아무것도 쓰지 않습니다(409와 이유) |
| `POST /app/restart` | 시작할 때 읽는 값이 반영되도록 앱을 다시 시작합니다. 앱이 화면에 보여야 합니다(Android가 백그라운드 앱이 스스로 다시 뜨는 걸 막으므로 아니면 409 `APP_NOT_VISIBLE`). 다시 응답할 때까지 `GET /status`를 확인합니다 |

```bash
curl -X PUT localhost:8765/storage/sharedPreferences/settings/launch_count -d '{"value": 0}'
curl -X PUT localhost:8765/storage/sharedPreferences/session/token -d '{"type": "string", "value": "expired"}'
curl -X DELETE localhost:8765/storage/sharedPreferences/settings/last_seen_version
```

키에 `/`가 있으면 `%2F`로 인코딩합니다. `EncryptedSharedPreferences`로 쓴 파일은 `"encrypted": true`로 표시되고 바꿀 수 없습니다. Boggart는 키마다 처음 바꾸기 전 값을 기억하므로, `POST /storage/restore`나 `POST /reset`으로 앱을 원래 상태로 되돌릴 수 있습니다. 앱을 다시 시작한 뒤에도 됩니다. 되돌리면 그 사이 앱이 같은 키에 쓴 값도 원래 값으로 덮입니다. 끄려면 `preferences = false`로 둡니다.

### 저장소 프리셋

준비된 상태(첫 실행, 로그아웃한 사용자, 안내를 모두 본 사용자 등)를 한 번에 만들려면 debug 에셋의 `rules.json` 옆 `storage.json`에 값을 적어 둡니다.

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

| 필드 | 뜻 |
|---|---|
| `id` | 파일 안에서 겹치지 않는 이름. `POST /storage/presets/{id}`에 씁니다 |
| `name`, `description` | 앱에 보이는 이름과 설명. `name`을 생략하면 `id`를 씁니다 |
| `values` | 저장 방식 → 파일 → 키 → `{"type", "value"}`. `GET /storage`가 보여 주는 모양과 같아서 거기서 복사해 올 수 있습니다. `type`은 생략할 수 없습니다. 키를 `null`로 두면 지우고, 파일을 `null`로 두면 비웁니다 |

프리셋은 **저장소** 탭 맨 위에 보입니다. 누르면 바뀔 값을 보여 주고, **적용** 또는 시작할 때 읽는 값을 위한 **적용 후 다시 시작**을 고릅니다. 규칙 프리셋처럼 켜 두는 것이 아니라 값을 한 번 쓰는 것이라, 그 뒤에 앱이 값을 바꿀 수 있습니다. **모두 되돌리기**로 바뀐 값이 원래대로 돌아갑니다. Boggart는 쓰기 전에 모든 값을 확인하므로(DataStore는 등록되고 앱이 연 상태여야 하고, 이미 있는 키는 타입을 유지) 프리셋은 모두 적용되거나 하나도 적용되지 않습니다. 파일은 열 때마다 다시 읽으므로 고친 파일은 앱을 다시 설치하면 보입니다. 파일을 읽지 못하면 탭에 이유가 나옵니다.

### Room 데이터베이스

Room 데이터베이스의 내용을 보고, SQL을 실행하고, 나중에 원래대로 되돌릴 수도 있습니다. DataStore처럼 만드는 자리에서 한 번 등록합니다. `boggart-room`을 추가하고([의존성](#1-의존성-추가)) 감싸면 됩니다. `boggart-noop`에도 같은 함수가 있습니다.

```kotlin
val db = Room.databaseBuilder(context, AppDatabase::class.java, "app.db").build().withBoggart()  // "app.db"로 보임
```

등록한 데이터베이스는 **저장소** 탭 맨 아래에 보입니다. 데이터베이스를 열면 테이블이, 테이블을 열면 행이 페이지로 보입니다. 행을 누르면 값을 고치거나(칸마다 타입 `INTEGER`·`REAL`·`TEXT`·`NULL`을 유지하거나 바꿈) 행을 지울 수 있습니다. 뷰와 BLOB 칸은 읽기만 합니다. 아래 명령과 같은 스냅숏을 거치므로 탭의 **모두 되돌리기**나 데이터베이스 화면의 **원래대로**로 되돌립니다.

이름을 생략하면 데이터베이스 파일 이름을 씁니다. 인메모리 데이터베이스는 이름을 줘야 합니다: `withBoggart("cache")`. Boggart는 파일을 따로 열지 않고 앱의 연결을 그대로 쓰므로, 바꾼 값이 앱의 Flow와 LiveData에 바로 보입니다. `boggart-room`은 Room을 앱에 더하지 않고 앱이 쓰는 버전을 그대로 쓰며, Room 2.0(AndroidX)부터 됩니다. `setDriver()`로 만든 데이터베이스는 아직 지원하지 않으며, `GET /db`에 이유와 함께 보입니다.

| 명령 | 동작 |
|---|---|
| `GET /db` | 등록한 데이터베이스마다 테이블과 뷰. 열마다 선언한 타입, `notNull`, `primaryKey`(기본 키 안의 순서, 기본 키가 아니면 0), 테이블마다 행 수. Room이 쓰는 테이블은 뺍니다 |
| `GET /db/{database}/tables/{table}` | rowid 순서로 행 한 페이지. `limit`(기본 50, 최대 500)와 `offset`으로 페이지를 고릅니다. `rowids`는 행마다의 rowid |
| `POST /db/{database}/query` | `{"sql": "SELECT …", "args": [42], "limit": 100}`로 `SELECT`(또는 `WITH`, `VALUES`, `EXPLAIN`) 문장 하나를 실행해 `columns`와 `rows`를 돌려줍니다. `?` 자리에 `args`가 차례로 들어갑니다. 행이 `limit`(최대 1000)보다 많으면 `truncated`가 true입니다. 문장은 되돌리는 트랜잭션 안에서 실행되므로 데이터를 바꾸지 않습니다 |
| `POST /db/{database}/execute` | `{"sql": "UPDATE …", "args": […]}`로 `INSERT`, `UPDATE`, `DELETE`, `REPLACE` 문장 하나를 실행하고 바뀐 행 수 `changed`를 돌려줍니다. 스키마 변경(`CREATE`, `DROP`, `ALTER`)은 받지 않습니다 |

```bash
curl localhost:8765/db
curl -X POST localhost:8765/db/app.db/query -d '{"sql": "SELECT id, name FROM user WHERE id = ?", "args": [42]}'
curl -X POST localhost:8765/db/app.db/execute -d '{"sql": "UPDATE user SET premium = 1 WHERE id = ?", "args": [42]}'
```

행은 열 순서의 배열입니다. BLOB은 `{"blob": "<base64>"}`로 보이며, 인자로도 이렇게 넘길 수 있습니다.

Boggart는 데이터베이스를 처음 바꾸기 직전에 모든 테이블의 행을 복사해 두고, `GET /db`에 그 데이터베이스를 `"changed": true`로 표시합니다. `POST /storage/restore`나 `POST /reset`은 그 복사본을 트랜잭션 하나로 되돌려 놓으므로, 그 사이 앱이 쓴 행도 원래대로 돌아갑니다. 복사본은 앱 파일에 남아 앱을 다시 시작한 뒤에도 되돌릴 수 있습니다(`persistence = false`면 메모리). 큰 데이터베이스는 복사에 시간이 더 걸립니다. 전문 검색(FTS) 테이블은 복사하지 않으며, 다른 테이블을 색인하는 FTS 테이블은 그 테이블을 따라 돌아옵니다.

## 명령줄로 제어하기

화면에서 하는 일은 UI 없이 adb로도 할 수 있습니다. 명령은 모두 JSON을 주고받으므로 AI 에이전트나 테스트 스크립트가 Boggart를 직접 다룰 수 있습니다. 앱이 보낸 호출을 확인하고, 규칙을 추가·수정하고, 프리셋을 켜고 끄고, 모드를 바꾸고, [저장된 값](#저장된-값-바꾸기)을 바꿀 수 있습니다.

debug 앱이 시작되면 Boggart가 로컬 소켓을 엽니다. 기기마다 한 번 컴퓨터로 포워딩한 뒤 `curl`로 부릅니다.

```bash
adb forward tcp:8765 localabstract:boggart-<applicationId>
curl localhost:8765/            # 모든 명령과 파라미터
curl localhost:8765/status
```

정확한 `adb forward` 명령은 logcat의 `Boggart` 태그에도 찍힙니다. adb shell과 앱 자신만 연결할 수 있고, 기기의 다른 앱은 거절합니다. 컴퓨터에 열린 웹 페이지가 보내는 요청도 거절합니다.

| 명령 | 하는 일 |
|---|---|
| `GET /status` | 모드, 지연, 규칙 수, 마지막으로 캡처한 호출 id(`lastId`) |
| `GET /calls?since=&method=&host=&path=&limit=` | 바디를 뺀 호출 목록. 앱이 응답을 받은 순서이고, `startedAtMs`는 앱이 요청을 보낸 시각, `timestampMs`는 (지연까지 끝나) 응답을 받은 시각. `path`는 규칙과 같은 글롭 |
| `GET /calls/{id}` | 호출 하나의 요청, 서버 응답, 앱이 받은 응답 |
| `GET /calls/wait?since=&path=&timeoutMs=` | 앱이 조건에 맞는 응답을 (지연까지 끝나) 받을 때까지 기다렸다가 그 호출을 돌려줌. 시간 안에 안 오면 408 |
| `DELETE /calls` | 캡처한 호출 비우기 |
| `GET /rules?source=` | 적용을 시도하는 순서대로 규칙 목록. `source`는 `temporary`·`saved`·`preset`·`other` |
| `PUT /rules/{id}?target=` | 규칙 만들기·바꾸기. 바디는 `rules.json`의 규칙 하나. `target`은 `temporary`(기본) 또는 `saved` |
| `PATCH /rules/{id}` | `{"enabled": false}`로 끄기. 프리셋도 됨 |
| `DELETE /rules/{id}` | 임시·저장 규칙 지우기 |
| `POST /rules/import?target=&replace=` | 규칙 문서를 한 번에 적용(테스트 시나리오 단위) |
| `GET /mode`, `PUT /mode` | `{"mode": "offline"}`. `active`·`paused`·`offline`·`off` 중 하나 |
| `GET /delay`, `PUT /delay` | `{"delayMs": 3000}`이면 모든 호출이 그만큼 느려집니다. 0~60000. `0`이면 끕니다 |
| `POST /reset` | 임시 규칙 해제, 캡처한 호출 비우기, 순차 응답 처음으로, Boggart가 바꾼 저장 값·데이터베이스 되돌리기, 지연 끄기, 모드를 `active`로 |

테스트 한 단계의 예:

```bash
# 1. 사용자 API를 실패시키기
curl -X PUT localhost:8765/rules/user-500 -d '{"matcher":{"path":"/users/*"},"override":{"type":"replace","status":500}}'

# 2. 마지막 호출 id를 기억하고, 앱에서 화면을 연 뒤 그 호출을 기다리기
since=$(curl -s localhost:8765/status | jq .calls.lastId)
curl "localhost:8765/calls/wait?since=$since&path=/users/*&timeoutMs=10000"

# 3. 다음 테스트 전에 정리
curl -X POST localhost:8765/reset
```

`/calls/wait`에는 `since`를 넘겨야 기다리기 전에 이미 나간 호출을 놓치지 않습니다. 실패하면 2xx가 아닌 상태와 `{"error": {"code", "message"}}`를 돌려줍니다. 원격 제어를 끄려면 `remoteControl = false`로 둡니다([설정](#설정) 참고).

### AI 에이전트에서 쓰기 (MCP)

같은 소켓의 `/mcp`는 [MCP](https://modelcontextprotocol.io)로도 응답합니다. 에이전트는 명령을 입력 형식이 정해진 도구로 받고, 규칙은 전체 스키마까지 받습니다. `adb forward` 뒤 한 번 등록합니다. Claude Code라면:

```bash
claude mcp add --transport http boggart http://localhost:8765/mcp
```

Streamable HTTP 서버를 지원하는 다른 클라이언트도 같은 주소를 씁니다. 도구는 `boggart_status`, `boggart_set_mode`, `boggart_set_delay`, `boggart_reset`, `boggart_restart_app`, `boggart_list_calls`, `boggart_get_call`, `boggart_wait_for_call`, `boggart_list_rules`, `boggart_put_rule`, `boggart_set_rule_enabled`, `boggart_delete_rule`, `boggart_import_rules`, `boggart_get_storage`, `boggart_put_value`, `boggart_delete_value`, `boggart_apply_storage_preset`, `boggart_get_databases`, `boggart_query_database`, `boggart_execute_sql`입니다. 서버가 세션을 두지 않으므로 forward가 살아 있는 한 앱이 재시작돼도 그대로 동작합니다. 기기를 다시 연결했다면 `adb forward`를 다시 실행합니다.

**curl과 MCP 중 고르기.** 셸 명령을 실행할 수 있는 에이전트(Claude Code 등)나 테스트 스크립트라면 위의 curl 명령만으로 모든 기능을 쓸 수 있습니다. MCP는 셸이 없는 클라이언트에서 쓰거나, 규칙 스키마로 입력을 검증받고 싶을 때 유용합니다. 도구 정의는 규칙 스키마를 포함해 약 21KB이고, 클라이언트에 따라 이 정의가 세션 컨텍스트에 계속 실릴 수 있습니다.

## 설정

Boggart는 아래 기본값으로 시작합니다. 바꾸려면 `Application`에서 `BoggartAndroid.configure`를 부릅니다. 적지 않은 항목은 기본값 그대로입니다.

```kotlin
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        BoggartAndroid.configure {
            mode = Mode.Active       // Active / Paused / Offline / Off
            delayMs = 0              // 모든 호출에 더할 지연, 0..60000 ms
            overlay = true           // 버블 표시
            overlayWindowMs = 2_000  // 이 시간 안에 이어진 호출을 한 묶음으로 세어 버블에 표시
            overlayAnchor = OverlayAnchor.TopEnd  // 버블이 처음 놓이는 귀퉁이
            overlayExtraHorizontalDp = 0          // 귀퉁이에서 안쪽으로 더 띄우기, 0~64
            overlayExtraVerticalDp = 0            // 0~96
            assetsDir = "boggart"    // assets/<assetsDir>/rules.json과 storage.json
            loadAssets = true        // 규칙 프리셋과 저장소 프리셋 불러오기
            persistence = true       // 저장 규칙과 프리셋 켜짐 상태를 재시작 후에도 유지
            remoteControl = true     // adb로 명령 받기(위 참고)
            preferences = true       // SharedPreferences와 등록한 DataStore를 읽고 바꾸고 되돌리기
        }
    }
}
```

- **버블 위치.** 버블은 옆 가장자리에서 16dp, 화면 위에서 30%(아래쪽 귀퉁이면 아래에서 30%) 지점에 처음 놓여 툴바와 하단 내비게이션을 비켜 갑니다. 앱의 중요한 요소를 가리면 `overlayAnchor`(`TopStart`, `TopEnd`, `BottomStart`, `BottomEnd`)로 다른 귀퉁이를 고르거나 추가 마진으로 안쪽에 더 띄웁니다. 버블이 화면 가운데로 가지 않도록 추가 마진에는 상한이 있고, 범위를 넘으면 가까운 끝값으로 맞추고 로그로 알립니다. 버블을 끌어서 옮기는 것은 그대로 됩니다.
- **버블을 뺄 화면.** `overlayFilter`로 버블을 붙일 화면을 고릅니다. 로그인·결제 SDK처럼 다른 라이브러리의 화면을 빼려면 앱 코드의 패키지로 거릅니다: `overlayFilter = { it.javaClass.name.startsWith("com.example.") }`. 그 화면에서도 호출 기록과 원격 제어는 그대로입니다. 기본값은 모든 화면이고, `setContentView`를 부르지 않는 화면만 빠집니다.
- **바디 크기.** 1 MiB를 넘는 바디는 캡처하지 않고 빠른 편집·직접 편집도 적용하지 않습니다. 서버 대신 응답은 그대로 적용됩니다. 한도는 `BoggartInterceptor(maxBodyBytes = …)`, `OkHttp.withBoggart(maxBodyBytes = …)`로 바꾸며, 항상 이름 있는 인자(named argument)로 넘깁니다.
- **더 엄격한 검증.** 기본으로는 편집한 바디가 올바른 JSON이기만 하면 됩니다. 스키마로 검증하려면 debug 코드에서 `Boggart.configure { validator = BodyValidator { body, mediaType -> … } }`로 검증기를 지정합니다. `Boggart.configure`는 이런 엔진 설정을 바꾸고, 설치 설정은 위의 `BoggartAndroid.configure`에서 바꿉니다. 규칙 편집 화면에서 **검증에 실패하면 원본 전달**을 끄면 검증에 어긋난 바디도 그대로 전달합니다.
- **캡처한 호출.** 최근 200건을 메모리에만 두며 앱을 다시 시작하면 사라집니다. 저장 규칙과 프리셋 켜짐 상태는 앱 전용 저장소에 둡니다.
- **언어.** 기기 언어가 한국어면 한국어로, 그 밖에는 영어로 나옵니다.
- **리소스.** 리소스 이름은 모두 `boggart_`로 시작해 앱 리소스와 겹치지 않습니다.

### 자동 설치 끄기

Boggart는 [App Startup](https://developer.android.com/topic/libraries/app-startup)으로 스스로 설치됩니다. 일부 프로세스에서만 쓰는 등 직접 설치하려면 debug 매니페스트에서 초기화 항목을 지우고, 원하는 곳에서 `BoggartAndroid.install(context) { … }`를 부릅니다. 이때는 앱이 첫 요청을 보내기 전에 설치해야 합니다.

앱이 이미 App Startup의 `InitializationProvider`를 통째로 지워 두었다면(예: WorkManager를 직접 초기화하는 앱) Boggart도 자동으로 설치되지 않습니다. `Application`에서 `BoggartAndroid.install(this)`를 부르세요.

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

## release 빌드

`boggart-noop`은 `BoggartAndroid`(`configure`, `install`, `openUi`), `BoggartInterceptor`, `withBoggart`, `Mode`를 no-op으로 제공하므로, 위의 코드는 release 빌드에서도 그대로 컴파일됩니다. 아무것도 설치하지 않습니다.

그 밖의 API(규칙·검증을 코드로 다루는 `Boggart`, `Rule`, `BodyValidator` 등)는 debug용 아티팩트에만 있습니다. 이를 쓰는 코드는 debug 소스셋에 두어야 release 빌드가 컴파일됩니다.

이 저장소는 빌드할 때마다 샘플 앱의 release APK를 검사해, `boggart-noop` 밖의 Boggart 클래스가 들어 있으면 실패시킵니다.

## 샘플 앱

`sample` 모듈은 공개 테스트 API [JSONPlaceholder](https://jsonplaceholder.typicode.com/)를 호출하는 작은 할 일 앱입니다. 빈 목록·서버 오류·파싱 실패·연결 실패마다 다른 화면이 있고, 각 화면을 띄우는 프리셋이 들어 있습니다.

```bash
./gradlew :sample:installDebug
```

오른쪽 위 **Boggart** → **규칙**에서 프리셋을 하나 켜고, 목록을 당겨 새로고침하거나 할 일을 열어 보세요.

설정 없이 [저장된 값 바꾸기](#저장된-값-바꾸기)를 해 볼 수 있도록, 앱은 SharedPreferences 파일 `settings`에 설정 두 개를 둡니다. **완료 숨기기**(`hide_completed`)는 변경 리스너로 지켜보므로 값을 바꾸면 목록이 바로 바뀝니다. 제목 아래 실행 횟수(`launch_count`)는 앱이 시작할 때 한 번만 읽으므로 바꾼 값은 다시 시작해야 보입니다.

```bash
curl -X PUT localhost:8765/storage/sharedPreferences/settings/hide_completed -d '{"value": true}'
curl -X PUT localhost:8765/storage/sharedPreferences/settings/launch_count -d '{"value": 99}'   # 다시 시작하면 100
```

`withBoggart()`로 등록한 Preferences DataStore도 하나 있어 **DataStore** 아래 **userPrefs**로 보입니다. 그 안의 `show_ids` 값이 목록에 할 일 `#번호`를 보일지 정하고, 앱은 DataStore의 `data` 흐름으로 지켜봅니다.

```bash
curl -X PUT localhost:8765/storage/dataStore/userPrefs/show_ids -d '{"type": "boolean", "value": false}'
```

**저장소** 탭에는 이 세 값을 함께 바꾸는 [저장소 프리셋](#저장소-프리셋) **First launch**와 **Returning user**도 있습니다.

할 일마다 있는 ☆는 `withBoggart()`로 등록한 데이터베이스 `sample.db`의 Room 테이블 `star`에 별표를 남깁니다. [Room 데이터베이스](#room-데이터베이스)를 해 볼 때 씁니다:

```bash
curl -X POST localhost:8765/db/sample.db/query -d '{"sql": "SELECT * FROM star"}'
curl -X POST localhost:8765/db/sample.db/execute -d '{"sql": "DELETE FROM star"}'   # 별표가 바로 사라지고
curl -X POST localhost:8765/storage/restore                                        # 다시 돌아옵니다
```

## 알려진 제약

- **헤더 매칭이 클라이언트마다 다릅니다.** OkHttp에서는 앱이 직접 넣은 헤더만 보이고, OkHttp가 나중에 붙이는 `Content-Type`·`User-Agent` 등은 보이지 않습니다. Ktor에서는 플러그인이 붙인 헤더까지 보입니다. 헤더 조건은 인증·커스텀 헤더에 쓰기를 권장합니다.
- **Ktor 엔진 인스턴스.** 엔진 인스턴스를 감싸면(`HttpClient(engine.withBoggart())`) Ktor 관례대로 클라이언트가 엔진을 닫지 않습니다. 팩토리를 감싸면(`HttpClient(OkHttp.withBoggart())`) 클라이언트가 닫습니다.
- **다이얼로그 위 버블.** 버블은 다이얼로그·바텀시트 위에는 보이지 않습니다. 닫은 뒤 누르거나 `BoggartAndroid.openUi(context)`로 여세요.
- **내용이 없는 화면.** `setContentView`를 부르지 않는 Activity(커스텀 탭만 띄우는 로그인 SDK 화면 등)에는 버블을 붙이지 않습니다. 그 화면이 열려 있는 동안의 호출도 기록되고, 원격 제어도 그대로 동작합니다.
- **다른 프로세스의 SharedPreferences.** Boggart는 원격 제어에 응답하는 프로세스(보통 메인 프로세스)의 인스턴스를 바꿉니다. 이미 그 파일을 연 다른 프로세스는 파일을 다시 읽을 때 반영됩니다.
- **스트리밍·대용량 응답.** `text/event-stream` 응답과 바디 한도를 넘는 응답은 캡처하거나 편집할 수 없습니다. 서버 대신 응답은 쓸 수 있습니다.

## 라이선스

Boggart는 독립 프로젝트이며 J.K. Rowling, Warner Bros., Harry Potter 프랜차이즈와 관련이 없고 그들의 승인을 받지 않았습니다.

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
