package com.elleng.adbswitch

import android.content.Intent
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
        pendingEntry = intent
        setContent {
            val controller = remember { ThemeController(ColorSchemeMode.System) }
            MiuixTheme(controller = controller) {
                val state = remember { MiuixAppState(this@MiuixMainActivity) }
                appState = state
                MiuixApp(state = state)
            }
        }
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
        pendingEntry = intent
    }

    fun consumePendingEntry(): Intent? {
        val result = pendingEntry
        pendingEntry = null
        return result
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
}
