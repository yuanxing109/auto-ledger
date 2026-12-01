package com.eta.autoledger.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log

/** 用系统浏览器打开 GitHub Release，不接管 APK 下载与安装。 */
object ReleaseBrowser {

    private const val TAG = "AutoLedger"

    fun open(context: Context, url: String): Boolean = runCatching {
        if (url.isBlank()) return false
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrElse { error ->
        Log.w(TAG, "打开浏览器失败", error)
        false
    }
}
