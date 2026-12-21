package com.collection.tracker.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

const val WARP_PACKAGE = "com.cloudflare.onedotonedotonedotone"

fun isWarpInstalled(context: Context): Boolean = try {
    context.packageManager.getApplicationInfo(WARP_PACKAGE, 0)
    true
} catch (_: Exception) {
    false
}

/** Chỉ gọi khi người dùng bấm Mở WARP; app không bao giờ tự bật WARP. */
fun openWarpApp(context: Context): Boolean = try {
    val intent = context.packageManager.getLaunchIntentForPackage(WARP_PACKAGE)
    if (intent == null) {
        false
    } else {
        context.startActivity(intent)
        true
    }
} catch (_: Exception) {
    false
}

fun openXiaomiAutoStart(context: Context): Boolean {
    val candidates = listOf(
        Intent().setComponent(
            ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
        ),
        Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)
    )
    for (intent in candidates) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: Exception) {
            // Thử trang thông tin ứng dụng nếu máy không có Activity HyperOS này.
        }
    }
    return openAppDetails(context)
}

fun openXiaomiBattery(context: Context): Boolean {
    val candidates = listOf(
        Intent().setComponent(
            ComponentName(
                "com.miui.powerkeeper",
                "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"
            )
        ).putExtra("package_name", context.packageName).putExtra("package_label", "Collection"),
        Intent("miui.intent.action.HIDDEN_APPS_CONFIG_ACTIVITY").apply {
            putExtra("package_name", context.packageName)
            putExtra("package_label", "Collection")
        }
    )
    for (intent in candidates) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: Exception) {
            // Máy không có Activity pin MIUI → mở thông tin ứng dụng theo yêu cầu.
        }
    }
    return openAppDetails(context)
}

private fun openAppDetails(context: Context): Boolean = try {
    context.startActivity(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
    )
    true
} catch (_: Exception) {
    false
}
