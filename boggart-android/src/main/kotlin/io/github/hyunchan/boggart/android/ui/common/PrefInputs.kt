package io.github.hyunchan.boggart.android.ui.common

import io.github.hyunchan.boggart.control.PrefValue

/** 값 편집 입력이 그 타입에 맞지 않는 이유. 문구는 화면이 리소스에서 고른다. */
internal enum class PrefInputError { NotInt, NotLong, NotFloat }

/** 새 키 이름이 쓸 수 없는 이유. */
internal enum class PrefKeyError { Empty, Exists }

/** SharedPreferences 값과 편집 입력 텍스트 사이의 변환. 화면과 무관한 순수 함수라 JVM 테스트로 검증한다. */
internal object PrefInputs {
    /** 새 키를 만들 때 [typeName] 타입의 빈 값. 입력 형식(키보드·검사)을 고르는 데 쓴다. */
    fun blank(typeName: String): PrefValue = when (typeName) {
        "int" -> PrefValue.IntValue(0)
        "long" -> PrefValue.LongValue(0)
        "float" -> PrefValue.FloatValue(0f)
        "boolean" -> PrefValue.BooleanValue(false)
        "stringSet" -> PrefValue.StringSetValue(emptySet())
        else -> PrefValue.StringValue("")
    }

    /** 새 키 이름이 쓸 수 없는 이유. 쓸 수 있으면 null. */
    fun keyError(key: String, existing: Collection<String>): PrefKeyError? = when {
        key.isEmpty() -> PrefKeyError.Empty
        key in existing -> PrefKeyError.Exists
        else -> null
    }

    /** 편집을 시작할 때의 텍스트. stringSet은 한 줄에 항목 하나(정렬). */
    fun text(value: PrefValue): String = when (value) {
        is PrefValue.StringValue -> value.value
        is PrefValue.IntValue -> value.value.toString()
        is PrefValue.LongValue -> value.value.toString()
        is PrefValue.FloatValue -> value.value.toString()
        is PrefValue.DoubleValue -> value.value.toString()
        is PrefValue.BooleanValue -> value.value.toString()
        is PrefValue.StringSetValue -> value.value.sorted().joinToString("\n")
        is PrefValue.BytesValue -> ""
    }

    /** [like]와 같은 타입으로 [text]를 읽는다. 맞지 않으면 [PrefInputError]. boolean은 텍스트로 편집하지 않는다. */
    fun parse(like: PrefValue, text: String): Result = when (like) {
        is PrefValue.StringValue -> Result.Ok(PrefValue.StringValue(text))
        is PrefValue.IntValue -> text.trim().toIntOrNull()?.let { Result.Ok(PrefValue.IntValue(it)) } ?: Result.Invalid(PrefInputError.NotInt)
        is PrefValue.LongValue -> text.trim().toLongOrNull()?.let { Result.Ok(PrefValue.LongValue(it)) } ?: Result.Invalid(PrefInputError.NotLong)
        is PrefValue.FloatValue -> text.trim().toFloatOrNull()?.takeIf { it.isFinite() }?.let { Result.Ok(PrefValue.FloatValue(it)) }
            ?: Result.Invalid(PrefInputError.NotFloat)
        is PrefValue.DoubleValue -> text.trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.let { Result.Ok(PrefValue.DoubleValue(it)) }
            ?: Result.Invalid(PrefInputError.NotFloat)
        is PrefValue.BooleanValue -> Result.Ok(PrefValue.BooleanValue(text.trim().toBooleanStrict()))
        // 바이트 배열은 고치지 않는다. 화면은 편집기를 열지 않는다.
        is PrefValue.BytesValue -> Result.Ok(like)
        // 빈 줄은 항목으로 보지 않는다. 앞뒤 공백은 값의 일부일 수 있어 남긴다.
        is PrefValue.StringSetValue -> Result.Ok(PrefValue.StringSetValue(text.lines().filter { it.isNotEmpty() }.toSet()))
    }

    /**
     * 목록에 보이는 값. 문자열은 따옴표로 감싸 숫자·참거짓과 구별하고(빠른 편집 트리의 값 알약과 같은 표기),
     * stringSet은 `[a, b]`로 줄인다.
     */
    fun preview(value: PrefValue): String = when (value) {
        is PrefValue.StringValue -> "\"${value.value}\""
        is PrefValue.StringSetValue -> value.value.sorted().joinToString(", ", prefix = "[", postfix = "]")
        is PrefValue.BytesValue -> "${value.value.size} B"
        else -> text(value)
    }

    sealed interface Result {
        data class Ok(val value: PrefValue) : Result
        data class Invalid(val error: PrefInputError) : Result
    }
}
