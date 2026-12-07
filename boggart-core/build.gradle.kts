plugins {
    // 발행 플러그인을 먼저 적용한다. KMP가 먼저 있으면 발행 플러그인이 적용되면서 버전을 읽어 고정해,
    // 루트 빌드의 coordinates()가 "final" 오류로 실패한다.
    alias(libs.plugins.maven.publish)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// Boggart.VERSION을 발행 버전(VERSION_NAME, 릴리스는 태그 버전)에서 만든다. 손으로 고치다 낡는 일을 막는다.
val generateVersion by tasks.registering {
    val version = providers.gradleProperty("VERSION_NAME")
    val outputDir = layout.buildDirectory.dir("generated/boggartVersion")
    inputs.property("version", version)
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.get().file("io/github/hyunchan/boggart/BoggartVersion.kt").asFile
        file.parentFile.mkdirs()
        file.writeText("package io.github.hyunchan.boggart\n\ninternal const val BOGGART_VERSION: String = \"${version.get()}\"\n")
    }
}

// 로드맵 4단계: Kotlin Multiplatform 모듈. 타깃은 jvm 하나다. 안드로이드는 Kotlin 호환 규칙으로 jvm 변형을 받으므로
// android 타깃을 두지 않는다(AGP 9에서는 별도 플러그인이 필요해 얻는 것 없이 복잡해진다). iOS 타깃은 5단계에서 더한다.
// JVM 바이트코드 수준(Java 17)은 루트 빌드가 정한다.
kotlin {
    jvmToolchain(21)
    explicitApi()
    jvm()

    sourceSets {
        commonMain {
            kotlin.srcDir(generateVersion)
            dependencies {
                api(libs.kotlinx.coroutines.core)
                api(libs.kotlinx.serialization.json)
            }
        }
        jvmTest {
            // 테스트용 SQLite 백엔드. boggart-android 화면 테스트도 같은 파일을 쓴다.
            kotlin.srcDir("src/testShared/kotlin")
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.junit.jupiter)
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.sqlite.jdbc)
                runtimeOnly(libs.junit.platform.launcher)
            }
        }
    }
}

tasks.named<Test>("jvmTest") {
    useJUnitPlatform()
}

// core(commonMain)는 JVM 전용 API를 쓰지 않는다. 타깃이 jvm 하나라 commonMain도 JVM으로 컴파일돼 컴파일러가 막지 못한다.
// iOS 타깃이 생기는 5단계에서 commonMain 메타데이터 컴파일이 대신 막으면 이 검사를 지운다.
val checkCommonCode by tasks.registering {
    description = "Fails if boggart-core common sources use JVM-only APIs."
    group = "verification"
    val sources = fileTree("src/commonMain/kotlin") { include("**/*.kt") }
    val marker = layout.buildDirectory.file("checkCommonCode/ok")
    inputs.files(sources)
    outputs.file(marker)
    doLast {
        // 정규식 → 대신 쓸 것. Clock.System은 공통 API라 System. 앞에 점이 붙은 것은 잡지 않는다.
        val forbidden = mapOf(
            Regex("""^import javax?\.""") to "a common Kotlin or kotlinx API",
            Regex("""\bjava\.(util|io|nio|net|lang|time)\.""") to "a common Kotlin or kotlinx API",
            Regex("""\bCharsets\.""") to "encodeToByteArray() / decodeToString()",
            Regex("""\bsynchronized\(|@Synchronized""") to "MutableStateFlow.update / compareAndSet",
            Regex("""(^|[^.A-Za-z])System\.""") to "kotlin.time (Clock.System, TimeSource.Monotonic)",
            Regex("""::class\.java\b""") to "KClass",
            Regex("""\bString\.format\(|"\.format\(""") to "string templates",
            Regex("""\bThread(Local)?\b""") to "coroutines",
        )
        val problems = sources.files.sortedBy { it.path }.flatMap { file ->
            val lines = file.readLines()
            val volatile = if (lines.any { "@Volatile" in it } && lines.none { it.trim() == "import kotlin.concurrent.Volatile" }) {
                listOf("${file.path}: @Volatile without 'import kotlin.concurrent.Volatile' is the JVM one")
            } else {
                emptyList()
            }
            volatile + lines.withIndex().flatMap { (index, line) ->
                forbidden.filterKeys { it.containsMatchIn(line) }.values.distinct().map { use -> "${file.path}:${index + 1}: ${line.trim()}  (use $use)" }
            }
        }
        if (problems.isNotEmpty()) throw GradleException("JVM-only API in boggart-core:\n" + problems.joinToString("\n"))
        marker.get().asFile.apply { parentFile.mkdirs() }.writeText("ok\n")
    }
}

tasks.check { dependsOn(checkCommonCode) }
