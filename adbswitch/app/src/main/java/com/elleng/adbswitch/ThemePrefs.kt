package com.elleng.adbswitch

import android.content.Context

/**
 * 界面主题偏好：Material Design 为默认，MIUIX 为可选项。
 *
 * 与 App 其它开关一样以 "cfg" 为唯一数据源；两个 Activity 各自在入口按此值路由，
 * 切换主题只需保存 + recreate()，不需要重启进程。
 */
object ThemePrefs {
    const val KEY: String = "ui_theme"
    const val MATERIAL: String = "material"
    const val MIUIX: String = "miuix"

    @JvmStatic
    fun current(ctx: Context): String =
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
            .getString(KEY, MATERIAL) ?: MATERIAL

    @JvmStatic
    fun useMiuix(ctx: Context): Boolean = current(ctx) == MIUIX

    @JvmStatic
    fun save(ctx: Context, value: String) {
        ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, value).apply()
    }
}
