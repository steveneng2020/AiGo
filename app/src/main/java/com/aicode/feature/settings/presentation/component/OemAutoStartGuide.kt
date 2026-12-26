package com.aicode.feature.settings.presentation.component

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.aicode.core.util.FileLogger

/**
 * 厂商自启动管理跳转：国内 ROM（MIUI/EMUI/ColorOS/OriginOS/Flyme）默认禁止应用自启动，
 * 后台进程与前台服务都会被系统回收。设置页「自启动管理」点击后按厂商逐个尝试候选 intent
 * （跳转前用 resolveActivity 校验存在性），全部不可用时回退到本应用详情页
 * （用户可手动开启后台运行/自启动），保证点击必有跳转。
 */
object OemAutoStartGuide {
    private const val TAG = "OemAutoStartGuide"

    private data class Candidate(
        val component: String,
        val action: String? = null,
        val pkgExtraKey: String? = null,
    )

    private data class VendorEntry(val candidates: List<Candidate>, val keywords: List<String>)

    // 各厂商自启动管理页（包名/Activity），按序尝试。跳转前用 resolveActivity 校验存在性。
    private val vendorEntries = listOf(
        VendorEntry(
            listOf(
                Candidate(
                    "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity"
                ),
                // HyperOS 部分版本不再提供自启动列表页；权限编辑页里同样有「自启动」开关，
                // 带上本应用包名直达，避免落在空白页。
                Candidate(
                    "com.miui.securitycenter/com.miui.permcenter.permissions.PermissionsEditorActivity",
                    action = "miui.intent.action.APP_PERM_EDITOR",
                    pkgExtraKey = "extra_pkgname",
                ),
                Candidate(
                    "com.miui.securitycenter/com.miui.permcenter.permissions.AppPermissionsEditorActivity",
                    action = "miui.intent.action.APP_PERM_EDITOR",
                    pkgExtraKey = "extra_pkgname",
                ),
            ),
            listOf("xiaomi", "redmi")
        ),
        VendorEntry(
            listOf(
                Candidate("com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            ),
            listOf("huawei", "honor")
        ),
        VendorEntry(
            listOf(
                Candidate("com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity")
            ),
            listOf("oppo", "realme", "oneplus")
        ),
        VendorEntry(
            listOf(
                Candidate("com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
            ),
            listOf("vivo", "iqoo")
        ),
        VendorEntry(
            listOf(Candidate("com.meizu.safe/com.meizu.safe.permission.SmartBGActivity")),
            listOf("meizu")
        )
    )

    /** 尝试跳转厂商自启动管理页；候选全部不可用时回退到应用详情页。 */
    fun openAutoStartSettings(context: Context) {
        val manufacturer = Build.MANUFACTURER.lowercase()
        val entry = vendorEntries.firstOrNull { vendor ->
            vendor.keywords.any { manufacturer.contains(it) }
        }
        if (entry != null) {
            for (candidate in entry.candidates) {
                if (startResolved(context, candidate)) return
            }
        }
        openAppDetails(context)
    }

    private fun startResolved(context: Context, candidate: Candidate): Boolean {
        val (pkg, cls) = candidate.component.split("/", limit = 2)
        // 调用方可能传 ApplicationContext（如 PermissionHealthViewModel），不带 NEW_TASK 时
        // startActivity 抛 AndroidRuntimeException，被 runCatching 吞掉后表现为静默不跳转。
        val intent = Intent(candidate.action)
            .setComponent(ComponentName(pkg, cls))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (candidate.pkgExtraKey != null) {
            intent.putExtra(candidate.pkgExtraKey, context.packageName)
        }
        if (intent.resolveActivity(context.packageManager) == null) {
            FileLogger.w(TAG, "自启动设置页不可用: ${candidate.component}")
            return false
        }
        return runCatching { context.startActivity(intent) }
            .onFailure { FileLogger.w(TAG, "跳转自启动设置失败: ${candidate.component}", it) }
            .isSuccess
    }

    /** 跳转到本应用的系统设置详情页（权限页）。供权限提醒弹窗复用。 */
    internal fun openAppDetails(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
            .onFailure { FileLogger.w(TAG, "跳转应用详情页失败", it) }
    }
}
