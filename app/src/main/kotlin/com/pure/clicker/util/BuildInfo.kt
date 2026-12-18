package com.pure.clicker.util

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import com.pure.clicker.BuildConfig
import com.pure.clicker.ui.AppleMotion
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale

object BuildInfo {

    @Volatile
    private var cachedApkSha256: String? = null

    fun buildIdSummary(context: Context): String {
        val apkShaShort = apkSha256(context).take(12)
        return "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.BUILD_TYPE} · ${BuildConfig.BUILD_GIT_SHA} · $apkShaShort"
    }

    fun fullCopyableReport(context: Context): String {
        val shaFull = apkSha256(context)
        val sizeKb = apkSizeKb(context)
        return buildString {
            appendLine("应用：纯净连点器 (${context.packageName})")
            appendLine("版本：v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("构建类型：${BuildConfig.BUILD_TYPE}")
            appendLine("Git 提交：${BuildConfig.BUILD_GIT_SHA}")
            appendLine("构建时间：${BuildConfig.BUILD_TIME}")
            appendLine(String.format(Locale.US, "APK 体积：%.2f KB", sizeKb))
            append("APK SHA-256：$shaFull")
        }
    }

    fun apkSizeKb(context: Context): Double = runCatching {
        File(context.applicationInfo.sourceDir).length() / 1024.0
    }.getOrDefault(0.0)

    fun apkSha256(context: Context): String {
        cachedApkSha256?.let { return it }
        val computed = runCatching {
            val file = File(context.applicationInfo.sourceDir)
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = fis.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault("unknown")
        if (computed != "unknown") cachedApkSha256 = computed
        return computed
    }

    fun copyBuildInfo(context: Context) {
        val text = fullCopyableReport(context)
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("pure_clicker_build_info", text))
        Toast.makeText(context, "已复制构建编号与 APK 指纹", Toast.LENGTH_SHORT).show()
    }

    fun showAboutDialog(activity: Activity) {
        val info = fullCopyableReport(activity)
        val dlg = AlertDialog.Builder(activity)
            .setTitle("关于纯净连点器")
            .setMessage(
                "$info\n\n极简零广告连点器：无联网权限、无 .so 动态库，仅申请手势派发能力，不读取任何屏幕隐私内容。"
            )
            .setPositiveButton("复制构建编号") { _, _ -> copyBuildInfo(activity) }
            .setNegativeButton("关闭", null)
            .create()
        AppleMotion.showDepthDialog(activity, dlg)
    }
}
