package com.eta.autoledger.data

/** 导入流程对 UI 暴露的稳定阶段，避免界面自行推断业务进度。 */
enum class ImportStage {
    READING,
    PARSING,
    CHECKING_DUPLICATES,
    AI_REVIEW,
    WRITING,
}

data class ImportProgress(
    val stage: ImportStage,
    val current: Long = 0L,
    val total: Long? = null,
    val indeterminate: Boolean = false,
)
