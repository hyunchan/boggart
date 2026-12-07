plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.maven.publish)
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

kotlin {
    jvmToolchain(21)
    explicitApi()
    sourceSets.main { kotlin.srcDir(generateVersion) }
    // 테스트용 SQLite 백엔드. boggart-android 화면 테스트도 같은 파일을 쓴다.
    sourceSets.test { kotlin.srcDir("src/testShared/kotlin") }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.sqlite.jdbc)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.test {
    useJUnitPlatform()
}

// 로드맵 3단계: core는 KMP(commonMain)로 옮길 수 있게 JVM 전용 API를 쓰지 않는다. 4단계에서 core가 KMP 모듈이 되면
// 컴파일러가 대신 막으므로 이 검사를 지운다.
val checkCommonCode by tasks.registering {
    description = "Fails if boggart-core main sources use JVM-only APIs."
    group = "verification"
    val sources = fileTree("src/main/kotlin") { include("**/*.kt") }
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
