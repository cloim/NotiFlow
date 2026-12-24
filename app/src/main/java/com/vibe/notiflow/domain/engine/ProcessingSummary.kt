package com.vibe.notiflow.domain.engine

data class ProcessingSummary(
    val successfulActions: Int = 0,
    val failedActions: Int = 0,
    val duplicate: Boolean = false,
    /** Names of the rules whose actions ran, in execution order. */
    val ruleNames: List<String> = emptyList()
) {
    fun shareMessage(): String = when {
        successfulActions > 0 && failedActions > 0 -> "일부 실패: 성공 ${successfulActions}건, 실패 ${failedActions}건 · ${names()}"
        failedActions > 0 -> "실행 실패: ${names()} · 실행 기록을 확인해 주세요"
        successfulActions > 0 -> "실행 완료: ${names()}"
        else -> "공유 실패: 실행할 규칙이 없어요"
    }

    private fun names(): String = when {
        ruleNames.isEmpty() -> "규칙"
        ruleNames.size <= 2 -> ruleNames.joinToString(", ")
        else -> "${ruleNames.first()} 외 ${ruleNames.size - 1}개"
    }
}
