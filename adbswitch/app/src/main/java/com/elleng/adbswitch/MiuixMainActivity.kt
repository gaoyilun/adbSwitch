package com.elleng.adbswitch

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/**
 * MIUIX 主题主页：所有控件均来自 Compose MIUIX 组件库。
 * launcher 仍指向 [MainActivity]；主题偏好为 miuix 时由它转发到这里，
 * 切回 Material 时本页反向转发，整个切换不需要重启进程。
 */
class MiuixMainActivity : ComponentActivity() {

    /** 快捷方式 / 通知入口可能在首帧组合前到达，先缓存，待 [MiuixApp] 首帧消费。 */
    private var pendingEntry: Intent? = null
    /** Compose 状态在 setContent 内创建，Activity 生命周期回调需要它来续装更新 APK。 */
    private var appState: MiuixAppState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ThemePrefs.useMiuix(this)) {
            forwardToMaterial()
            return
        }
        // 入口 Intent 只应被消费一次：
        //  - 冷启动：待处理入口就是启动 Intent；
        //  - 重建（旋转 / 日夜切换）：只恢复「尚未消费」的那一个。getIntent() 仍是当初的
        //    启动 Intent，重放它等于把一次已经执行过的联动再执行一遍（过时动作突然发生）。
        pendingEntry = EntryRouter.pendingEntry(intent, restoreSavedPending(savedInstanceState),
            savedInstanceState != null)
        setContent {
            val controller = remember { ThemeController(ColorSchemeMode.System) }
            MiuixTheme(controller = controller) {
                val state = remember { MiuixAppState(this@MiuixMainActivity) }
                appState = state
                MiuixApp(state = state)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // 只存「尚未消费」的入口：已消费过的置空，重建后不再重放副作用。
        outState.putParcelable(KEY_PENDING_ENTRY, pendingEntry)
    }

    override fun onResume() {
        super.onResume()
        appState?.onHostResumed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!ThemePrefs.useMiuix(this)) {
            forwardToMaterial()
            return
        }
        val state = appState
        when (EntryRouter.dispatch(state != null && state.entryReady)) {
            EntryRouter.Dispatch.HANDLE_NOW -> {
                // 首帧已就绪：立即处理本次入口。attach() 挂在 Compose 组合上，
                // onNewIntent 不会让它重跑 —— 继续缓存的话这次入口永远不会被消费
                // （桌面快捷方式 / 通知入口点了没反应），自动联动判断也被跳过。
                pendingEntry = null
                state?.handleEntry(intent)
            }
            EntryRouter.Dispatch.CACHE -> {
                // 首帧还没准备好（状态未初始化）：先缓存，等 attach() 消费。
                pendingEntry = intent
            }
        }
    }

    fun consumePendingEntry(): Intent? {
        val result = pendingEntry
        pendingEntry = null
        return result
    }

    /** 重建时从 savedInstanceState 恢复「尚未消费」的入口（消费过的为 null）。 */
    private fun restoreSavedPending(savedInstanceState: Bundle?): Intent? {
        if (savedInstanceState == null) {
            return null
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            savedInstanceState.getParcelable(KEY_PENDING_ENTRY, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            savedInstanceState.getParcelable(KEY_PENDING_ENTRY) as Intent?
        }
    }

    private fun forwardToMaterial() {
        val forward = Intent(this, MainActivity::class.java)
        intent.action?.let { forward.action = it }
        intent.data?.let { forward.data = it }
        forward.putExtras(intent)
        forward.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(forward)
        finish()
    }

    private companion object {
        /** savedInstanceState 里存放「尚未消费」的入口 Intent 的键 */
        const val KEY_PENDING_ENTRY = "miuix_pending_entry"
    }
}
