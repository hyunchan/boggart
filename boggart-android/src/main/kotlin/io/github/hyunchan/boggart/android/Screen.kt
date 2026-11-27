package io.github.hyunchan.boggart.android

import io.github.hyunchan.boggart.android.ui.home.HomeTab

/** 내부 내비게이션 대상. 상태 저장과 Intent 전달을 위해 문자열로 인코딩한다. */
internal sealed interface Screen {
    /** 첫 화면. [tab]은 처음 고를 영역이다. */
    data class Home(val tab: HomeTab = HomeTab.Network) : Screen
    data class CallDetail(val id: Long) : Screen
    data object Rules : Screen
    data class RuleEdit(val ruleId: String) : Screen
    data class PrefsFile(val name: String) : Screen

    fun encode(): String = when (this) {
        is Home -> if (tab == HomeTab.Storage) "storage" else "calls"
        Rules -> "rules"
        is CallDetail -> "call:$id"
        is RuleEdit -> "rule:$ruleId"
        is PrefsFile -> "prefs:$name"
    }

    companion object {
        fun decode(value: String): Screen = when {
            value == "rules" -> Rules
            value == "storage" -> Home(HomeTab.Storage)
            value.startsWith("prefs:") -> PrefsFile(value.substringAfter(':'))
            value.startsWith("call:") -> value.substringAfter(':').toLongOrNull()?.let(::CallDetail) ?: Home()
            value.startsWith("rule:") -> RuleEdit(value.substringAfter(':'))
            else -> Home()
        }
    }
}
