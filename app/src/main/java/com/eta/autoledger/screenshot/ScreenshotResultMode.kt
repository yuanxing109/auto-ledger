package com.eta.autoledger.screenshot

/** 识图结果的展示方式。旧版本没有该键时保持通知模式。 */
enum class ScreenshotResultMode(val storageValue: String) {
    NOTIFICATION("notification"),
    DIALOG("dialog"),
    ;

    companion object {
        fun fromStorage(raw: String?): ScreenshotResultMode =
            entries.firstOrNull { it.storageValue == raw } ?: NOTIFICATION
    }
}
