package com.aicode.feature.settings.data.repository

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.aicode.MainActivity
import com.aicode.R

/**
 * 可切换的启动图标。每个选项对应 Manifest 里一个 activity-alias，
 * 切换时启用目标 alias、禁用其余全部，桌面入口随之变化。
 *
 * 排序即 UI 展示顺序：鲲（《山海经》神兽）六套配色。
 * KUN_GOLD 是声明顺序第一个，也就是「金黄色鲲」，与 manifest 里
 * android:enabled="true" 的 alias 保持一致。
 *
 * ## 为什么图标要挂在 activity-alias 上
 *
 * Android 没有运行时改应用图标的 API。唯一可行做法是：Manifest 里预先声明多个
 * activity-alias，每个 alias 带自己的 `android:icon`，同一时刻只启用其中一个。
 * 桌面看到的就是「当前启用的那个 alias」，图标随之变化。
 */
enum class AppIconOption(
    val id: String,
    val aliasSuffix: String,
    @param:StringRes val labelRes: Int,
    @param:DrawableRes val previewRes: Int,
    @param:DrawableRes val smallIconRes: Int
) {
    KUN_GOLD(
        "kun_gold", ".MainActivityKunGold",
        R.string.app_icon_kun_gold, R.mipmap.ic_launcher_kun_gold,
        R.drawable.kun_brand_fg_gold
    ),
    KUN_MOYU(
        "kun_moyu", ".MainActivityKunMoyu",
        R.string.app_icon_kun_moyu, R.mipmap.ic_launcher_kun_moyu,
        R.drawable.kun_brand_fg_moyu
    ),
    KUN_TIANQING(
        "kun_tianqing", ".MainActivityKunTianqing",
        R.string.app_icon_kun_tianqing, R.mipmap.ic_launcher_kun_tianqing,
        R.drawable.kun_brand_fg_tianqing
    ),
    KUN_ZHESHI(
        "kun_zheshi", ".MainActivityKunZheshi",
        R.string.app_icon_kun_zheshi, R.mipmap.ic_launcher_kun_zheshi,
        R.drawable.kun_brand_fg_zheshi
    ),
    KUN_BIYU(
        "kun_biyu", ".MainActivityKunBiyu",
        R.string.app_icon_kun_biyu, R.mipmap.ic_launcher_kun_biyu,
        R.drawable.kun_brand_fg_biyu
    ),
    KUN_ZISHOU(
        "kun_zishou", ".MainActivityKunZishou",
        R.string.app_icon_kun_zishou, R.mipmap.ic_launcher_kun_zishou,
        R.drawable.kun_brand_fg_zishou
    ),
    ;

    companion object {
        /** 首次安装与无法识别的 id 都落到金黄色鲲。 */
        fun byId(id: String?): AppIconOption = entries.firstOrNull { it.id == id } ?: KUN_GOLD

        /**
         * 把某个选项的图标渲染成位图，供 Compose 预览。
         *
         * 不能用 painterResource：鲲的六套是 mipmap-anydpi-v26 下的 adaptive-icon XML，
         * painterResource 只接受 VectorDrawable 与位图，遇到 adaptive-icon 会抛
         * IllegalArgumentException，导致图标设置页直接崩溃。
         * 这里用 Resources.getDrawable 拿到已适配的 Drawable 再画成位图。
         */
        fun previewBitmap(context: Context, option: AppIconOption, sizePx: Int): android.graphics.Bitmap? =
            runCatching {
                val side = sizePx.coerceAtLeast(1)
                val bitmap = android.graphics.Bitmap.createBitmap(
                    side, side, android.graphics.Bitmap.Config.ARGB_8888
                )
                val canvas = android.graphics.Canvas(bitmap)
                // AdaptiveIconDrawable 直接 draw 在部分 ROM 上会抛异常，故整体兜底。
                val drawable = androidx.core.content.ContextCompat.getDrawable(context, option.previewRes)
                    ?: return@runCatching null
                drawable.setBounds(0, 0, side, side)
                drawable.draw(canvas)
                bitmap
            }.getOrNull()
    }
}

object AppIconManager {
    private const val TAG = "AppIconManager"
    private const val PREFS = "app_icon_prefs"

    /** 历史版本提供过、现已移除的图标 alias。 */
    private val LEGACY_ALIAS_SUFFIXES = listOf(".MainActivityDefault")
    private const val KEY = "selected_icon"

    /** 图标变更广播：常驻通知的持有者收到后重建通知，否则状态栏仍是旧图标。 */
    const val ACTION_ICON_CHANGED = "com.aigo.action.APP_ICON_CHANGED"

    fun current(context: Context): AppIconOption =
        AppIconOption.byId(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        )

    /**
     * activity-alias 的组件名由「包名 + 类名」两部分拼成，二者在本项目里可以不同：
     * 包名是 applicationId，类名在源码 namespace。
     * 项目改名后两者可能不再一致（例如 applicationId 改成 com.aigo 而源码包名仍是 com.aicode），
     * 所以这里严格分两半填：`context.packageName` + `MainActivity 的包名 + alias 后缀`。
     *
     * 如果两半都用 aliasPackage() 拼，会得到不存在的组件名，
     * setComponentEnabledSetting 对不存在的组件不报错也不生效，表现为「切图标毫无变化」。
     */
    private fun aliasComponent(context: Context, option: AppIconOption): ComponentName =
        ComponentName(
            context.packageName,
            MainActivity::class.java.packageName + option.aliasSuffix
        )

    fun apply(context: Context, option: AppIconOption) {
        val pm = context.packageManager
        var failed = 0
        // 已删除的 alias 也要显式关掉：老版本装过「默认图标」的用户，
        // 桌面上启用的还是 .MainActivityDefault。新版本里该 alias 已从
        // Manifest 移除，但共享偏好里存的是 "default"，byId 会回退到
        // KUN_GOLD 并只启用金色鲲——旧 alias 的记录残留在 PackageManager 里，
        // 组件已不存在时 setComponentEnabledSetting 静默失败，不影响结果，
        // 这里主动关一遍是为了消除「桌面出现两个图标」的历史残留。
        LEGACY_ALIAS_SUFFIXES.forEach { suffix ->
            runCatching {
                pm.setComponentEnabledSetting(
                    ComponentName(context.packageName, MainActivity::class.java.packageName + suffix),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
        }
        AppIconOption.entries.forEach { candidate ->
            val component = aliasComponent(context, candidate)
            val newState = if (candidate == option) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            // 切换失败不能静默吞掉：组件名拼错时 setComponentEnabledSetting 不报错也不生效，
            // 用户只会看到「点了没反应」。失败时至少记录日志，便于定位。
            runCatching {
                pm.setComponentEnabledSetting(component, newState, PackageManager.DONT_KILL_APP)
            }.onFailure {
                failed++
                android.util.Log.w(TAG, "切换图标失败: $component", it)
            }
        }
        // 逐个核对是否真的落到目标状态，否则说明组件名或权限有问题。
        val effective = runCatching {
            pm.getComponentEnabledSetting(aliasComponent(context, option)) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }.getOrDefault(false)
        android.util.Log.i(TAG, "切换图标 ${option.id}: failed=$failed effective=$effective")
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, option.id)
            .apply()
        // 已发出的通知不会自己换图标，广播一句让常驻通知重建。
        context.sendBroadcast(Intent(ACTION_ICON_CHANGED).setPackage(context.packageName))
    }

    /**
     * 切完图标后把应用退到后台，让启动器重新读入口。
     *
     * 不需要真跳桌面：MIUI 等启动器会在 activity-alias 启用状态变化后
     * 自行刷新快捷方式，应用退到后台即可看到新图标。
     * 直接 startActivity(CATEGORY_HOME) 会强制跳到桌面，用户看到的就是
     * 「屏幕闪一下」——而且图标未必立刻变。
     */
    fun goHome(context: Context) {
        runCatching {
            var ctx: Context? = context
            while (ctx is android.content.ContextWrapper && ctx !is android.app.Activity) {
                ctx = ctx.baseContext
            }
            (ctx as? android.app.Activity)?.moveTaskToBack(true)
        }
    }

    /**
     * 当前图标对应的通知栏小图标。
     *
     * 必须能安全加载：通知小图标在系统进程里解析，拿到 adaptive-icon XML
     * （mipmap-anydpi-v26 下的 ic_launcher_*）会直接失败。所以给的是
     * drawable-nodpi 下的 PNG 位图，与桌面图标同一套配色。
     *
     * 逐层兜底：资源不可用时退回系统图标，不让通知构建失败。
     */
    fun smallIconRes(context: Context): Int {
        val candidate = current(context).smallIconRes
        val usable = runCatching {
            context.resources.getDrawable(candidate, null)
            true
        }.getOrDefault(false)
        return if (usable) candidate else android.R.drawable.stat_notify_chat
    }
}
