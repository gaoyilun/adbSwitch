package com.elleng.adbswitch

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ShortcutManager
import android.database.ContentObserver
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.MessageQueue
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.elleng.adbswitch.update.UpdateChecker
import com.elleng.adbswitch.update.UpdateConfig
import com.elleng.adbswitch.update.UpdateDownloader
import com.elleng.adbswitch.update.UpdateInfo
import com.elleng.adbswitch.util.NetworkUtil
import com.elleng.adbswitch.util.RootUtil
import com.elleng.adbswitch.util.ShizukuUtil
import rikka.shizuku.Shizuku
import java.io.File
import java.util.Locale

/** MIUIX 主题页的对话框枚举。 */
enum class MuDialog { NONE, THEME, AUTH_MODE, WSS, APP_PICKER, DEFAULT_PICKER, MANAGE_ITEMS,
    ABOUT, UPDATE, A11Y_CONFIRM, NAV_CONFIRM, LINKAGE_HINT, LIVE_UPDATE }

/** 应用选择器条目。图标在后台线程解码后缓存，避免列表滚动时重复跨进程取图。 */
data class MuAppEntry(val pkg: String, val label: String, val icon: Drawable?)

/**
 * MIUIX 主题页的状态与业务逻辑。
 *
 * 所有真实写入仍走 [DebugController] / [AuthManager] / [SwitchConfig] 这几个既有业务类；
 * 本类只承接原 MainActivity 中与界面绑定的编排：启动窗口期吞点击、写入回读校验、
 * 授权探测与失败分流、Settings/Wi-Fi/Shizuku 监听、刷新去抖、联动与更新流程。
 */
class MiuixAppState(val activity: ComponentActivity) {
    private val app: Context = activity.applicationContext
    private val cfg = app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())

    var privileged by mutableStateOf(AuthCoordinator.hasSessionChecked())
    var current by mutableStateOf(DebugController.read(app))
    var subShown by mutableStateOf(true)
    var manualExpanded: Boolean? = null
    var busy by mutableStateOf(false)

    var authProbeDone = false
    var wssBootstrapShown = false
    private var pendingWssGrantAfterShizuku = false
    private var lastShizukuRequestAt = 0L
    var authNotice by mutableStateOf<String?>(null)

    /**
     * 首帧初始化是否已完成（[attach] 已跑完）。
     *
     * 入口 Intent 只在就绪后才处理：状态未初始化时（刚组合完、监听还没注册）
     * 处理入口会拿到「授权未探测 / 状态未刷新」的中间态去跑联动，结果不可预期。
     */
    var entryReady = false
        private set

    var killUserDisabled by mutableStateOf(cfg.getBoolean("kill_before_open_user_disabled", false))
    var killEnabled by mutableStateOf(false)
    var killChecked by mutableStateOf(true)
    var killSummary by mutableStateOf(app.getString(R.string.kill_before_open_sum))

    var linkageOn by mutableStateOf(cfg.getBoolean("linkage_enabled", false))
    var notifyOn by mutableStateOf(cfg.getBoolean("notify_on_close", true))
    var launchInMenu by mutableStateOf(SwitchConfig.isLaunchInMenu(app))
    var apps by mutableStateOf(LinkagePrefs.getApps(app))
    var defaultApp by mutableStateOf(LinkagePrefs.getDefault(app))
    var theme by mutableStateOf(ThemePrefs.current(app))

    var aboutSummary by mutableStateOf(BuildConfig.VERSION_NAME)
    var dialog by mutableStateOf(MuDialog.NONE)
    var navTarget by mutableStateOf(SettingsNav.Target.USB)
    var updateInfo by mutableStateOf<UpdateInfo?>(null)
    var updateProgress by mutableStateOf("")
    var updateFraction by mutableStateOf<Float?>(null)
    var updateDownloading by mutableStateOf(false)
    private var awaitingInstallPermission = false

    private var lastLiveOpenAt = 0L
    private var lastPickerOpenAt = 0L
    private var a11yRecheckCount = 0
    private var a11yRecheckScheduled = false

    // —— 文本工具 ——
    private fun str(res: Int): String = app.getString(res)
    private fun str(res: Int, vararg args: Any): String = app.getString(res, *args)
    fun toast(res: Int, long: Boolean = false) {
        Toast.makeText(activity, res, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }
    private fun toast(text: String, long: Boolean = false) {
        Toast.makeText(activity, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }
    fun labelFor(pkg: String): String = try {
        val pm = app.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (t: Throwable) {
        pkg
    }

    // 快捷应用图标缓存：HashMap 允许 null 值（卸载/停用的包缓存 null 也能命中），
    // getOrPut 对 null 值会反复重查，故手写 get+put。
    private val iconCache = HashMap<String, Drawable?>()
    fun iconFor(pkg: String): Drawable? {
        if (iconCache.containsKey(pkg)) return iconCache[pkg]
        return try {
            val icon = app.packageManager.getApplicationIcon(pkg)
            iconCache[pkg] = icon
            icon
        } catch (t: Throwable) {
            iconCache[pkg] = null
            null
        }
    }

    fun authSummary(): Pair<String, Boolean> {
        val ok = privileged
        val res = when (AuthManager.getMode(app)) {
            AuthManager.Mode.SECURE_SETTINGS ->
                if (ok) R.string.auth_status_wss_ok else R.string.auth_status_wss_no
            AuthManager.Mode.SHIZUKU ->
                if (ok) R.string.auth_status_shizuku_ok else R.string.auth_status_shizuku_no
            else ->
                if (ok) R.string.auth_status_root_ok else R.string.auth_status_root_no
        }
        return str(res) to !ok
    }

    /** 主开关摘要与状态灯颜色资源（未授权时由授权提示覆盖，避免被状态广播冲掉）。 */
    fun masterSummary(): Pair<String, Int> {
        if (!privileged) return str(R.string.auth_no_priv) to R.color.error
        val known = DebugController.isCalibrated() || DebugController.hasConfirmedBefore(app)
        val followed = SwitchConfig.followedItems(app)
        val s = current
        return when {
            !known -> str(R.string.master_checking) to R.color.stateUnknown
            s.allOff(followed) -> str(R.string.master_off) to R.color.stateOff
            s.anyOn(followed) && allOn(followed, s) -> str(R.string.master_on) to R.color.stateOn
            else -> str(R.string.master_partial) to R.color.error
        }
    }

    fun subSummary(item: SwitchItem): Pair<String, Int> {
        val s = current
        return when (item) {
            SwitchItem.USB ->
                (if (s.usb) str(R.string.usb_on) else str(R.string.usb_off)) to
                        (if (s.usb) R.color.stateOn else R.color.stateOff)
            SwitchItem.WIRELESS -> when {
                !s.wireless -> str(R.string.wireless_off) to R.color.stateOff
                NetworkUtil.isWifiConnected(app) -> str(R.string.wireless_on) to R.color.stateOn
                else -> str(R.string.wireless_inactive) to R.color.stateOn
            }
            SwitchItem.DEV ->
                (if (s.dev) str(R.string.devopts_on) else str(R.string.devopts_off)) to
                        (if (s.dev) R.color.stateOn else R.color.stateOff)
            SwitchItem.A11Y -> {
                val pending = DebugController.a11yRestorePending(app)
                when {
                    pending > 0 ->
                        str(R.string.a11y_restore_pending, pending) to R.color.error
                    s.a11yCount > 0 ->
                        str(R.string.a11y_on, s.a11yCount) to R.color.stateOn
                    else ->
                        str(R.string.a11y_off) to R.color.stateOff
                }
            }
        }
    }

    fun visibleItems(): List<SwitchItem> {
        val followed = SwitchConfig.followedItems(app)
        return SwitchConfig.getOrder(app).filter { item ->
            item.supported() && SwitchConfig.isShown(app, item)
                    && (!followed.contains(item) || subShown)
        }
    }

    /**
     * 全部「显示中」的项（忽略折叠态）。UI 用它遍历、再对跟随主开关的项做
     * 展开/收起动画——直接按 visibleItems 渲染的话，折叠时整行会被摘掉、没有过渡。
     */
    fun shownItems(): List<SwitchItem> =
        SwitchConfig.getOrder(app).filter { it.supported() && SwitchConfig.isShown(app, it) }

    fun showLiveUpdate(): Boolean = Build.VERSION.SDK_INT >= 36 && notifyOn

    private fun allOn(items: Collection<SwitchItem>, s: DebugController.State): Boolean {
        if (items.isEmpty()) return false
        return items.all { s.isOn(it) }
    }

    // —— 生命周期监听 ——

    /** 注册所有外部监听，返回成对反注册函数（由 Compose DisposableEffect 调用）。 */
    fun attach(): () -> Unit {
        val stateListener = DebugController.StateListener { s ->
            if (activity.isDestroyed) return@StateListener
            if (DebugController.consumeKillDenied()) toast(R.string.kill_denied_toast, true)
            else if (DebugController.consumeKillSkipped()) toast(R.string.kill_unavailable_toast, true)
            refresh(s)
        }
        DebugController.addStateListener(stateListener)
        val busyListener = Runnable { handler.post { busy = DebugController.isMasterBusy() } }
        DebugController.addBusyListener(busyListener)

        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { scheduleResync() }
        }
        var observerRegistered = false
        try {
            for (key in arrayOf(DebugController.KEY_USB, DebugController.KEY_WIRELESS, DebugController.KEY_DEV)) {
                app.contentResolver.registerContentObserver(Settings.Global.getUriFor(key), false, observer)
            }
            app.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(A11yHelper.KEY), false, observer)
            observerRegistered = true
        } catch (t: Throwable) {
            android.util.Log.w("AdbSwitch", "observe settings failed", t)
        }

        val wifiCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { handler.post { refresh(DebugController.read(app)) } }
            override fun onLost(network: Network) { handler.post { refresh(DebugController.read(app)) } }
        }
        var wifiRegistered = false
        try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager?
            if (cm != null) {
                cm.registerDefaultNetworkCallback(wifiCallback, handler)
                wifiRegistered = true
            }
        } catch (t: Throwable) {
            android.util.Log.w("AdbSwitch", "observe network failed", t)
        }

        val deadListener = Shizuku.OnBinderDeadListener {
            handler.post {
                if (activity.isDestroyed || activity.isFinishing) return@post
                AuthCoordinator.resetSession()
                if (AuthManager.getMode(app) == AuthManager.Mode.SHIZUKU) {
                    privileged = false
                    applyRootState()
                }
            }
        }
        val binderListener = Shizuku.OnBinderReceivedListener {
            requestShizukuPermission(false)
            checkAuth(false)
        }
        val permListener = Shizuku.OnRequestPermissionResultListener { code, grantResult ->
            if (code == AuthManager.SHIZUKU_PERM_REQUEST) {
                checkAuth(true)
                onShizukuPermissionResult(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        try {
            Shizuku.addBinderDeadListener(deadListener)
            Shizuku.addBinderReceivedListenerSticky(binderListener)
            Shizuku.addRequestPermissionResultListener(permListener)
        } catch (t: Throwable) {
            android.util.Log.w("AdbSwitch", "initShizuku failed", t)
        }

        // 首帧初始化顺序与 MainActivity.runPrefsInit 一致
        LinkagePrefs.migrate(app)
        if (apps.size == 1 && defaultApp.isEmpty()) {
            defaultApp = apps[0]
            LinkagePrefs.setDefault(app, defaultApp)
        }
        if (Build.VERSION.SDK_INT >= 33
            && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        refresh(DebugController.read(app))
        checkAuth(true)
        checkUpdatesOnStart()
        refreshAboutSummary()
        if (DebugController.hasPersistedA11yPending(app)) {
            DebugController.recheckA11yRestore(app) { refresh(DebugController.read(app)) }
        }
        maybeCleanUninstalled()
        // 首帧就绪：此后到达的入口 Intent 由 Activity 直接交给 handleEntry 处理，
        // 不再依赖这里消费（attach 不会因 onNewIntent 重跑）。
        entryReady = true
        (activity as? MiuixMainActivity)?.consumePendingEntry()?.let { handleEntry(it) }

        return {
            handler.removeCallbacksAndMessages(null)
            DebugController.removeStateListener(stateListener)
            DebugController.removeBusyListener(busyListener)
            try {
                if (observerRegistered) app.contentResolver.unregisterContentObserver(observer)
                if (wifiRegistered) {
                    (app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager?)
                        ?.unregisterNetworkCallback(wifiCallback)
                }
                Shizuku.removeBinderDeadListener(deadListener)
                Shizuku.removeBinderReceivedListener(binderListener)
                Shizuku.removeRequestPermissionResultListener(permListener)
            } catch (t: Throwable) {
                android.util.Log.w("AdbSwitch", "detach listeners failed", t)
            }
        }
    }

    /** 从后台返回：强制重测授权 + 作废状态缓存（与 MainActivity.onResume 同口径）。 */
    fun onHostResumed() {
        if (!activity.isFinishing && !activity.isDestroyed) {
            // 回到前台是一次全新观察窗口：先重置无障碍懒复核配额并清掉待执行的复核，
            // 否则上次会话用完两次机会后，用户到系统设置手动修好再回来也永远不再重核。
            // 顺序要紧：必须在 refresh() 之前重置 —— refresh() 里的「有待办则排复核」
            // 会被这里的清理取消掉。
            a11yRecheckCount = 0
            a11yRecheckScheduled = false
            handler.removeCallbacks(a11yRecheckRun)
            AuthCoordinator.resetSession()
            checkAuth(true)
            DebugController.invalidateAndRefresh(app)
            refresh(DebugController.read(app))
            maybeCleanUninstalled()
            refreshAboutSummary()
            if (awaitingInstallPermission && updateDownloading.not()
                && Build.VERSION.SDK_INT >= 27
                && app.packageManager.canRequestPackageInstalls()) {
                awaitingInstallPermission = false
                startDownload()
            }
        }
    }

    private val resyncRunnable = Runnable { DebugController.invalidateAndRefresh(app) }
    private fun scheduleResync() {
        handler.removeCallbacks(resyncRunnable)
        handler.postDelayed(resyncRunnable, 300)
    }

    private val a11yRecheckRun = Runnable {
        a11yRecheckScheduled = false
        DebugController.recheckA11yRestore(app) { refresh(DebugController.read(app)) }
    }
    private fun scheduleA11yRecheck() {
        if (a11yRecheckScheduled || a11yRecheckCount >= 2) return
        a11yRecheckScheduled = true
        a11yRecheckCount++
        handler.postDelayed(a11yRecheckRun, 5000)
    }

    fun refresh(s: DebugController.State?) {
        val actual = if (!DebugController.isCalibrated()) DebugController.read(app) else (s ?: current)
        current = actual
        subShown = actual.anyOn(SwitchConfig.followedItems(app)) && (manualExpanded ?: true)
        updateKillState()
        syncLaunchInMenu()
        maybeToastA11yRestore()
        // 无障碍「仍需手动开启」的懒复核：调度放在这里（状态变更的唯一入口），
        // 不放在摘要 getter 里 —— 组合期读摘要带副作用会导致重组不安全、也不好测。
        if (DebugController.a11yRestorePending(app) > 0) {
            scheduleA11yRecheck()
        } else {
            a11yRecheckCount = 0 // 无待办：重置复核配额，日后真出待办还能再重核
        }
        ToggleShortcuts.markDirty(app)
    }

    fun toggleExpanded() {
        val followed = SwitchConfig.followedItems(app)
        if (!current.anyOn(followed)) return // 关闭态强制保持折叠
        // 原来写死 subShown = true，只会展开不能收起；与 Material 的 toggleExpanded 对齐：
        // 用 manualExpanded 记录用户意图，并立即反映到 subShown（不靠后续 refresh 兜底）。
        manualExpanded = !subShown
        subShown = current.anyOn(followed) && (manualExpanded ?: true)
    }

    // —— 写入 ——

    /** 启动窗口期（真值尚未经授权通道确认）吞掉点击，并给 2s 节流的一次性提示。 */
    private fun swallowIfUnconfirmed(): Boolean {
        if (DebugController.confirmedThisSession()) return false
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastReadingToastAt >= 2000) {
            lastReadingToastAt = now
            toast(R.string.master_checking)
        }
        return true
    }
    private var lastReadingToastAt = 0L

    fun onMasterChange(on: Boolean) {
        if (swallowIfUnconfirmed()) return
        DebugController.setMaster(app, on, DebugController.ResultCallback { ok, s, reason ->
            if (ok) {
                if (s != null && DebugController.masterAnyOn(app, s) != on) {
                    toast(R.string.toast_write_not_effective)
                }
                if (on) AdbToggleService.stop(app) else AdbToggleService.syncCloseNotification(app)
            } else if (!confirmA11yHidden(reason)) {
                handleMasterWriteFailure(reason)
            }
            refresh(s)
        })
    }

    fun toggleMaster() {
        if (swallowIfUnconfirmed()) return
        DebugController.toggleMaster(app, DebugController.ResultCallback { ok, s, reason ->
            if (ok) {
                if (s != null && DebugController.masterAnyOn(app, s)) AdbToggleService.stop(app)
                else AdbToggleService.syncCloseNotification(app)
            } else if (!confirmA11yHidden(reason)) {
                handleMasterWriteFailure(reason)
            }
            refresh(s)
        })
    }

    /**
     * 主开关写入失败的统一收口。
     *
     * 「写入被系统丢弃」不是授权问题：命令执行成功了，是 ROM 把这一条静默吞掉了。
     * 此时把界面标成「未授权」会误导用户去重新授权，只如实提示「写入未生效」即可。
     */
    private fun handleMasterWriteFailure(reason: Int) {
        if (reason != RootUtil.REASON_WRITE_DROPPED) {
            privileged = false
            AuthCoordinator.resetSession()
            applyRootState()
        }
        handleWriteFailure(reason)
    }

    fun onSubChange(item: SwitchItem, want: Boolean) {
        // 未授权时整行点击的含义是「跳系统设置」（与 Material 页 navigateMode 一致），
        // 不是拨动 App 内的开关，因此不能先吞掉点击再置灰。
        if (!privileged) {
            navigate(navTargetOf(item))
            return
        }
        if (swallowIfUnconfirmed()) return
        if (item == SwitchItem.A11Y) {
            if (want && !DebugController.hasA11ySave(app)) {
                toast(R.string.a11y_no_save, true)
                return
            }
            DebugController.setA11y(app, want, DebugController.ResultCallback { ok, s, reason ->
                if (!ok) {
                    if (!confirmA11yHidden(reason)) {
                        AuthCoordinator.resetSession()
                        handleWriteFailure(reason)
                    }
                } else if (s == null || s.isOn(item) != want) {
                    // 判据必须是「实际态 != 目标态」，不能写成 !s.isOn(item)：
                    // 关闭成功后 isOn 为 false，!isOn 恒为 true —— 关得越成功越会误报「写入未生效」。
                    toast(R.string.toast_write_not_effective)
                }
                refresh(s)
            })
            return
        }
        val writer: (Boolean, DebugController.ResultCallback) -> Unit = when (item) {
            SwitchItem.USB -> { v, cb -> DebugController.setUsb(app, v, cb) }
            SwitchItem.WIRELESS -> { v, cb -> DebugController.setWireless(app, v, cb) }
            SwitchItem.DEV -> { v, cb -> DebugController.setDev(app, v, cb) }
            SwitchItem.A11Y -> { _, _ -> }
        }
        writer(want, DebugController.ResultCallback { ok, s, reason ->
            if (!ok) {
                AuthCoordinator.resetSession()
                handleWriteFailure(reason)
            } else if (s == null || s.isOn(item) != want) {
                toast(R.string.toast_write_not_effective)
            } else if (item == SwitchItem.DEV && !want) {
                toast(R.string.toast_devopts_hidden, true)
            }
            refresh(s)
        })
    }

    fun confirmA11yContinue() {
        val dir = DebugController.a11yConfirmPendingDirection()
        if (dir < 0) return
        val want = dir == 1
        DebugController.setA11yConfirmed(app, want, DebugController.ResultCallback { ok, s, reason ->
            if (!ok) {
                if (!confirmA11yHidden(reason)) {
                    AuthCoordinator.resetSession()
                    handleWriteFailure(reason)
                }
            } else if (s == null || s.isOn(SwitchItem.A11Y) != want) {
                toast(R.string.toast_write_not_effective)
            }
            refresh(s)
        })
    }

    /** 系统隐藏无障碍列表时的二次确认。返回 true 表示已弹框，不再走通用失败处理。 */
    private fun confirmA11yHidden(reason: Int): Boolean {
        if (reason != RootUtil.REASON_READ_HIDDEN) return false
        if (DebugController.a11yConfirmPendingDirection() < 0 || activity.isFinishing) return false
        dialog = MuDialog.A11Y_CONFIRM
        return true
    }

    private fun maybeToastA11yRestore() {
        val pending = DebugController.a11yRestorePending(app)
        if (pending > 0 && DebugController.consumeA11yRestoreToast(app)) {
            toast(str(R.string.a11y_restore_partial, pending), true)
        }
    }

    private fun navTargetOf(item: SwitchItem): SettingsNav.Target = when (item) {
        SwitchItem.USB -> SettingsNav.Target.USB
        SwitchItem.WIRELESS -> SettingsNav.Target.WIRELESS
        SwitchItem.DEV -> SettingsNav.Target.DEV_OPTIONS
        SwitchItem.A11Y -> SettingsNav.Target.A11Y
    }

    fun navigate(target: SettingsNav.Target) {
        navTarget = target
        if (target == SettingsNav.Target.DEV_OPTIONS
            && !current.dev && !DebugController.hasConfirmedBefore(app)) {
            dialog = MuDialog.NAV_CONFIRM
            return
        }
        SettingsNav.navigate(app, target)
    }

    fun navigateConfirmed() { SettingsNav.navigate(app, navTarget) }

    // —— 授权 ——

    fun checkAuth(force: Boolean) {
        AuthCoordinator.check(app, force, AuthCoordinator.AuthCallback { result ->
            if (activity.isDestroyed || activity.isFinishing) return@AuthCallback
            authProbeDone = true
            privileged = result.available
            if (result.available) AuthCoordinator.markSessionChecked()
            applyRootState()
            if (!result.available) {
                if (result.mode == AuthManager.Mode.SECURE_SETTINGS) {
                    if (!wssBootstrapShown) {
                        wssBootstrapShown = true
                        dialog = MuDialog.WSS
                    } else {
                        showAuthNotice(str(R.string.toast_wss_no_perm))
                    }
                } else {
                    if (result.mode == AuthManager.Mode.SHIZUKU) requestShizukuPermission(false)
                    val textRes = when {
                        result.mode == AuthManager.Mode.SHIZUKU ->
                            if (result.shizukuRunning) R.string.auth_toast_shizuku_no else R.string.auth_need_start
                        result.rootStatus == RootUtil.RootStatus.NO_SU -> R.string.toast_no_su
                        else -> R.string.auth_toast_root_no
                    }
                    showAuthNotice(str(textRes))
                }
            } else {
                authNotice = null
            }
        })
    }

    fun applyRootState() {
        if (privileged) refresh(DebugController.read(app))
        updateKillState()
    }

    fun applyAuthMode(mode: AuthManager.Mode) {
        AuthManager.setMode(app, mode)
        DebugController.invalidateAndRefresh(app)
        AuthCoordinator.resetSession()
        DebugController.clearKillCapability(app)
        wssBootstrapShown = false
        dialog = MuDialog.NONE
        if (mode == AuthManager.Mode.SECURE_SETTINGS) {
            if (!AuthManager.hasWriteSecureSettings(app)) dialog = MuDialog.WSS
            else checkAuth(true)
        } else {
            requestShizukuPermission(true)
            checkAuth(true)
        }
    }

    fun handleWriteFailure(reason: Int) {
        if (reason == RootUtil.REASON_NEED_GRANT) {
            dialog = MuDialog.WSS
            return
        }
        toast(DebugController.failureMessage(app, reason))
        if (reason == RootUtil.REASON_NO_SU || reason == RootUtil.REASON_DENIED
            || reason == RootUtil.REASON_NO_BINDER || reason == RootUtil.REASON_NO_PERMISSION) {
            AuthCoordinator.resetSession()
            checkAuth(true)
        }
    }

    fun onAuthRetry() {
        when (AuthManager.getMode(app)) {
            AuthManager.Mode.SECURE_SETTINGS -> {
                if (!AuthManager.hasWriteSecureSettings(app)) {
                    dialog = MuDialog.WSS
                    return
                }
                checkAuth(true)
            }
            AuthManager.Mode.SHIZUKU -> {
                if (!ShizukuUtil.running()) {
                    toast(R.string.auth_need_start, true)
                    return
                }
                if (!ShizukuUtil.permissionGranted()) {
                    requestShizukuPermission(true)
                    return
                }
                checkAuth(true)
            }
            else -> checkAuth(true)
        }
    }

    private fun showAuthNotice(text: String) { authNotice = text }

    /** WSS 引导弹窗关闭后恢复底部常驻「重试」提示，避免用户关掉弹窗后没有任何恢复入口。 */
    fun restoreAuthNoticeIfNeeded() {
        if (!activity.isFinishing && !activity.isDestroyed
            && AuthManager.getMode(app) == AuthManager.Mode.SECURE_SETTINGS
            && !AuthManager.hasWriteSecureSettings(app)) {
            showAuthNotice(str(R.string.toast_wss_no_perm))
        }
    }

    /**
     * WSS 弹窗的唯一关闭出口（点外部 / 返回 / 取消按钮都走这里）。
     *
     * 只置 `dialog = NONE` 会让用户关掉弹窗后底部「重试」提示不再出现，
     * 只能再从授权模式行进去 —— 与「任何关闭路径都恢复入口」的约定不一致。
     */
    fun closeWssDialog() {
        dialog = MuDialog.NONE
        restoreAuthNoticeIfNeeded()
    }

    fun requestShizukuPermission(force: Boolean) {
        if (AuthManager.getMode(app) != AuthManager.Mode.SHIZUKU) return
        requestShizukuPermissionRaw(force)
    }

    private fun requestShizukuPermissionRaw(force: Boolean) {
        if (!ShizukuUtil.running() || ShizukuUtil.permissionGranted()) return
        try {
            if (Shizuku.shouldShowRequestPermissionRationale() && force) {
                toast(R.string.toast_shizuku_denied_forever, true)
            }
        } catch (t: Throwable) {
            android.util.Log.w("AdbSwitch", "rationale query failed", t)
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (!force && now - lastShizukuRequestAt < 5000) return
        lastShizukuRequestAt = now
        try { Shizuku.requestPermission(AuthManager.SHIZUKU_PERM_REQUEST) }
        catch (t: Throwable) { android.util.Log.w("AdbSwitch", "requestPermission failed", t) }
    }

    fun grantWssViaShizuku() {
        if (!ShizukuUtil.running()) {
            toast(R.string.auth_need_start, true)
            return
        }
        if (!ShizukuUtil.permissionGranted()) {
            pendingWssGrantAfterShizuku = true
            requestShizukuPermissionRaw(true)
            return
        }
        runGrantAsync(true)
    }

    private fun onShizukuPermissionResult(granted: Boolean) {
        if (pendingWssGrantAfterShizuku) {
            pendingWssGrantAfterShizuku = false
            if (granted) runGrantAsync(true)
        }
    }

    fun runGrantAsync(viaShizuku: Boolean) {
        Thread({
            val ok = if (viaShizuku) AuthManager.grantViaShizuku(app) else AuthManager.grantViaRoot(app)
            handler.post {
                if (activity.isDestroyed || activity.isFinishing) return@post
                toast(if (ok) R.string.auth_grant_ok else R.string.auth_grant_fail)
                if (!ok) dialog = MuDialog.WSS
                AuthCoordinator.resetSession()
                DebugController.invalidateAndRefresh(app)
                checkAuth(true)
            }
        }, "pm-grant").start()
    }

    fun copyGrantCommand() {
        try {
            val cm = app.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("pm grant", AuthManager.grantCommand(app)))
            toast(R.string.auth_copy_done)
        } catch (t: Throwable) {
            android.util.Log.w("AdbSwitch", "copy grant command failed", t)
        }
    }

    private fun updateKillState() {
        if (!authProbeDone) {
            // 与 Material 侧 updateKillPrefState 对齐：探测结论未回来前只按用户持久偏好摆显示值，
            // 可用性不按陈旧权限判定——prefs.xml 的 swKillPref 默认 enabled=true，探测未完成时不置灰。
            // killEnabled 初值为 false，漏掉这行会让开关在探测窗口期（或探测失败不回调时）一直点不动。
            killChecked = !killUserDisabled
            killEnabled = true
            return
        }
        val shizukuOk = ShizukuUtil.available()
        val canKill = privileged && (shizukuOk || DebugController.isRootCapable())
        killEnabled = canKill
        if (canKill) {
            killChecked = !killUserDisabled
            if (cfg.getBoolean("kill_before_open", true) != killChecked) {
                cfg.edit().putBoolean("kill_before_open", killChecked).apply()
            }
            val rootDenied = !shizukuOk && DebugController.killCapability(app) == DebugController.KILL_CAP_DENIED
            killSummary = str(if (rootDenied) R.string.kill_before_open_sum_last_failed
            else R.string.kill_before_open_sum)
        } else {
            killChecked = false
            killSummary = str(R.string.kill_before_open_sum_nocap)
        }
    }

    fun setKillUserChoice(on: Boolean) {
        if (!killEnabled) return
        killUserDisabled = !on
        // 自绘 Switch 的显示值直接绑定 killChecked，不像 SwitchPreferenceCompat 会自行切换。
        // 漏掉这行：cfg 已写入但界面弹回旧值，表现为开关点了没反应（MD3 主题无此问题）。
        killChecked = on
        cfg.edit().putBoolean("kill_before_open_user_disabled", killUserDisabled)
            .putBoolean("kill_before_open", on).apply()
    }

    // —— 快捷打开 ——

    fun setLinkage(on: Boolean) {
        if (on && defaultApp.isEmpty()) {
            toast(R.string.linkage_no_default, true)
            return
        }
        linkageOn = on
        cfg.edit().putBoolean("linkage_enabled", on).apply()
        // 关闭联动后子开关重新发布，可能挤掉默认应用：立即校正
        syncLaunchInMenu()
        ToggleShortcuts.markDirty(app)
        if (on) dialog = MuDialog.LINKAGE_HINT
    }

    fun setNotify(on: Boolean) {
        notifyOn = on
        cfg.edit().putBoolean("notify_on_close", on).apply()
        if (DebugController.masterAllOff(app, DebugController.read(app))) {
            if (on) AdbToggleService.start(app) else AdbToggleService.stop(app)
        }
        handler.post { /* 测试灵动焦点行的显隐由 notifyOn 直接派生，无需额外状态 */ }
    }

    fun updateLaunchInMenu(on: Boolean) {
        // 子开关已占满槽位时拒绝开启：显示值保持原样，Compose 侧开关自然回弹。
        // 否则发布列表被截尾，默认应用进不了菜单，开关却显示为开。
        if (!SwitchConfig.trySetLaunchInMenu(app, on)) {
            toast(R.string.shortcut_slots_full)
            return
        }
        launchInMenu = on
        ToggleShortcuts.markDirty(app)
    }

    /**
     * 校正「显示默认快捷应用」：子开关占满槽位时自动让位。
     *
     * 与 Material 侧 `LinkageController.rebuildList()` 里的校正同一口径：首次设置默认应用、
     * 关闭「快捷打开」后子开关重新发布等入口没有开关可拦，只能让默认应用让位，
     * 否则开关停在「开」而长按菜单里没有它（发布列表截尾丢的就是排在最后的默认应用）。
     */
    private fun syncLaunchInMenu() {
        if (SwitchConfig.normalizeLaunchInMenu(app)) {
            toast(R.string.shortcut_slots_auto_off, true)
        }
        launchInMenu = SwitchConfig.isLaunchInMenu(app)
    }

    fun updateDefaultApp(pkg: String) {
        defaultApp = pkg
        LinkagePrefs.setDefault(app, pkg)
        syncLaunchInMenu()
        ToggleShortcuts.markDirty(app)
    }

    fun applyApps(chosen: List<String>) {
        apps = chosen
        LinkagePrefs.setApps(app, chosen)
        defaultApp = LinkagePrefs.getDefault(app)
        syncLaunchInMenu()
        ToggleShortcuts.markDirty(app)
        maybeCleanUninstalled()
    }

    fun openAppPicker() {
        val now = android.os.SystemClock.uptimeMillis()
        if (lastPickerOpenAt > 0 && now - lastPickerOpenAt < 500) return
        lastPickerOpenAt = now
        dialog = MuDialog.APP_PICKER
    }

    fun launchApp(pkg: String): Boolean = try {
        val intent = app.packageManager.getLaunchIntentForPackage(pkg)
        if (intent == null) false
        else {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(intent)
            true
        }
    } catch (t: Throwable) {
        android.util.Log.w("AdbSwitch", "launchApp failed: $pkg", t)
        false
    }

    fun quickLaunch(pkg: String) {
        if (!privileged) {
            toast(R.string.auth_need_grant)
            return
        }
        runLinkage(pkg, false)
    }

    fun runLinkage(pkg: String, autoJump: Boolean) {
        DebugController.setMaster(app, false, DebugController.ResultCallback { ok, s, reason ->
            if (!ok) {
                privileged = false
                AuthCoordinator.resetSession()
                applyRootState()
                toast(DebugController.failureMessage(app, reason))
                return@ResultCallback
            }
            AdbToggleService.syncCloseNotification(app)
            if (!launchApp(pkg)) {
                if (isUninstalled(pkg)) {
                    applyApps(apps.filter { it != pkg })
                    toast(R.string.linkage_app_uninstalled, true)
                } else {
                    toast(R.string.linkage_app_unlaunchable, true)
                }
                return@ResultCallback
            }
            LinkageLauncher.markLaunched(autoJump)
            if (autoJump) toast(R.string.linkage_auto_jumped, true)
            activity.finish()
        })
    }

    private fun isUninstalled(pkg: String): Boolean = try {
        app.packageManager.getApplicationInfo(pkg, 0)
        false
    } catch (t: Throwable) {
        true
    }

    private fun maybeCleanUninstalled() {
        if (apps.isEmpty()) return
        Thread({
            val removed = apps.filter { isUninstalled(it) }
            handler.post {
                if (activity.isFinishing || activity.isDestroyed || removed.isEmpty()) return@post
                applyApps(apps - removed.toSet())
                toast(R.string.linkage_app_uninstalled, true)
            }
        }, "clean-apps").start()
    }

    fun queryApps(): List<MuAppEntry> {
        val pm = app.packageManager
        val launchable = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.toHashSet()
        val preselected = apps.toSet()
        val list = try {
            pm.getInstalledApplications(0)
                .filter { it.packageName != app.packageName && launchable.contains(it.packageName) }
                .map { info ->
                    val icon = try { pm.getApplicationIcon(info) } catch (t: Throwable) { null }
                    MuAppEntry(info.packageName, labelFor(info.packageName), icon)
                }
        } catch (t: Throwable) {
            emptyList()
        }
        return list.sortedWith(compareByDescending<MuAppEntry> { it.pkg in preselected }
            .thenBy { it.label.uppercase(Locale.getDefault()) })
    }

    fun createDesktopShortcut(pkg: String) {
        if (pkg.isEmpty()) return
        if (!privileged) {
            toast(R.string.auth_need_grant)
            return
        }
        // 复用与 Material 主题同一套逻辑：图标 = 目标应用图标 + 本 App 角标，
        // 钉选结果走 PinShortcutReceiver 回执（此前这里自己拼 ShortcutInfo，
        // 图标误用了本 App 图标，导致桌面快捷方式全变成「调试开关」的图标）。
        LinkageController.createDesktopShortcut(activity, pkg)
    }

    // —— 入口 intent ——

    fun handleEntry(intent: Intent?): Boolean {
        if (intent == null) return false
        val action = intent.action
        if (action == "launch_linkage_app") {
            val pkg = LinkagePrefs.getDefault(app)
            if (pkg.isEmpty()) {
                toast(R.string.linkage_no_default, true)
                activity.finish()
                return true
            }
            runLinkage(pkg, false)
            return true
        }
        val openSettings = ToggleShortcuts.ACTION_OPEN_HOME == action
                || "android.service.quicksettings.action.QS_TILE_PREFERENCES" == action
                || intent.getBooleanExtra(MainActivity.EXTRA_SETTINGS, false)
        if (MainActivity.ACTION_DESKTOP_LINKAGE == action) {
            val pkg = intent.getStringExtra(MainActivity.EXTRA_LINKAGE_PKG)
            if (pkg.isNullOrEmpty()) return false
            if (!hasNotificationPermission()) {
                toast(R.string.linkage_need_notif, true)
                return false
            }
            runLinkage(pkg, false)
            return true
        }
        if (linkageOn && !openSettings) {
            val pkg = defaultApp
            if (pkg.isNotEmpty()) {
                if (!hasNotificationPermission()) {
                    toast(R.string.linkage_need_notif, true)
                    return false
                }
                if (LinkageLauncher.hasLaunched()) {
                    if (LinkageLauncher.consumeAutoJumpHint()) toast(R.string.linkage_skipped, true)
                    return false
                }
                runLinkage(pkg, true)
                return true
            }
            toast(R.string.linkage_no_default, true)
        }
        return false
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
                activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    // —— 灵动焦点通知 ——

    fun openLiveUpdate() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastLiveOpenAt < 500) return
        lastLiveOpenAt = now
        if (Build.VERSION.SDK_INT < 36) {
            toast(R.string.live_update_unsupported)
            return
        }
        val nm = app.getSystemService(NotificationManager::class.java)
        val canPost = try {
            NotificationManager::class.java.getMethod("canPostPromotedNotifications").invoke(nm) as Boolean
        } catch (t: Throwable) { false }
        sendLiveUpdateTest(nm)
        if (canPost) toast(R.string.live_update_test_sent, true)
        else dialog = MuDialog.LIVE_UPDATE
    }

    private fun sendLiveUpdateTest(nm: NotificationManager?) {
        if (nm == null) return
        try {
            val ch = NotificationChannel("live_update_test", str(R.string.live_update_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        } catch (t: Throwable) { /* 渠道已存在时忽略 */ }
        val builder = Notification.Builder(app, "live_update_test")
            .setSmallIcon(R.drawable.ic_tile)
            .setOngoing(true)
            .setContentTitle(str(R.string.live_update_test_title))
            .setContentText(str(R.string.live_update_test_text))
            .setPriority(Notification.PRIORITY_LOW)
        try {
            Notification.Builder::class.java.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                .invoke(builder, true)
            Notification.Builder::class.java.getMethod("setShortCriticalText", String::class.java)
                .invoke(builder, "测试中")
        } catch (t: Throwable) { /* 系统未实现时按普通通知显示 */ }
        val main = Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_SETTINGS, true)
        builder.setContentIntent(PendingIntent.getActivity(app, 9, main, PendingIntent.FLAG_IMMUTABLE))
        try { nm.notify(99, builder.build()) } catch (t: Throwable) { return }
        // 10s 后自动取消必须用独立 Handler：共享 handler 在 Activity dispose 时会被
        // removeCallbacksAndMessages(null) 整体清空，取消任务一并被清，通知就常驻了。
        Handler(Looper.getMainLooper()).postDelayed(
            { try { nm.cancel(99) } catch (t: Throwable) {} }, 10_000)
    }

    fun openLiveUpdateSettings() {
        try {
            activity.startActivity(Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS")
                .setData(Uri.parse("package:${app.packageName}")))
        } catch (t: Throwable) {
            try {
                activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .setData(Uri.parse("package:${app.packageName}")))
            } catch (ignored: Throwable) {}
        }
    }

    // —— 关于 / 在线更新 ——

    fun refreshAboutSummary() {
        aboutSummary = if (UpdateChecker.hasKnownUpdate(app, BuildConfig.VERSION_CODE)) {
            val latest = UpdateChecker.getLatestVersionName(app).takeIf { !it.isNullOrBlank() }
                ?: UpdateChecker.getLatestVersionCode(app).toString()
            str(R.string.about_summary_update, BuildConfig.VERSION_NAME, latest)
        } else BuildConfig.VERSION_NAME
    }

    fun changeTheme(value: String) {
        if (value == theme) return
        theme = value
        ThemePrefs.save(app, value)
        if (value == ThemePrefs.MATERIAL) {
            val forward = Intent(activity, MainActivity::class.java)
            activity.intent.action?.let { forward.action = it }
            activity.intent.data?.let { forward.data = it }
            forward.putExtras(activity.intent)
            forward.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            activity.startActivity(forward)
            activity.finish()
        } else {
            activity.recreate()
        }
    }

    private fun checkUpdatesOnStart() {
        if (!UpdateChecker.isActive() || !UpdateChecker.shouldCheck(app)) return
        Looper.getMainLooper().queue.addIdleHandler(object : MessageQueue.IdleHandler {
            override fun queueIdle(): Boolean { autoCheck(); return false }
        })
    }

    private var updateInFlight = false

    private fun autoCheck() {
        if (updateInFlight) return
        updateInFlight = true
        Thread({
            try {
                val info = try {
                    UpdateChecker.check(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
                } catch (t: Throwable) {
                    android.util.Log.w("AdbSwitch", "update check failed", t)
                    null
                }
                if (info == null) return@Thread
                UpdateChecker.markChecked(app)
                if (info.hasUpdate) {
                    UpdateChecker.saveLatestKnown(app, info.versionCode, info.versionName)
                    if (info.versionCode != UpdateChecker.toastedVersion(app)) {
                        handler.post { toast(str(R.string.update_toast_new, info.versionName), true) }
                        UpdateChecker.markToasted(app, info.versionCode)
                    }
                }
                handler.post { refreshAboutSummary() }
            } finally {
                updateInFlight = false
            }
        }, "update-check").start()
    }

    fun manualUpdateCheck() {
        if (!UpdateChecker.isActive()) {
            toast(R.string.update_not_configured)
            return
        }
        if (updateInFlight) return
        updateInFlight = true
        toast(R.string.update_checking)
        Thread({
            try {
                val info = try {
                    UpdateChecker.check(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
                } catch (t: Throwable) {
                    android.util.Log.w("AdbSwitch", "manual check failed", t)
                    null
                }
                handler.post {
                    if (activity.isDestroyed) return@post
                    if (info == null) toast(R.string.update_check_failed)
                    else if (!info.hasUpdate) toast(R.string.update_already_latest)
                    else {
                        UpdateChecker.markChecked(app)
                        UpdateChecker.saveLatestKnown(app, info.versionCode, info.versionName)
                        refreshAboutSummary()
                        updateInfo = info
                        updateProgress = ""
                        updateFraction = null
                        dialog = MuDialog.UPDATE
                    }
                }
            } finally {
                updateInFlight = false
            }
        }, "update-check-manual").start()
    }

    fun openExternalUrl(url: String?) {
        if (url.isNullOrBlank()) return
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            toast(R.string.update_check_failed)
        }
    }

    fun canDirectDownload(info: UpdateInfo?): Boolean =
        info != null && info.apkUrls.isNotEmpty() && !info.sha256.isNullOrBlank()

    fun startDownload() {
        val info = updateInfo ?: return
        if (!canDirectDownload(info)) {
            openExternalUrl(info.fallbackUrl ?: UpdateConfig.PGYER_PAGE_URL)
            dialog = MuDialog.NONE
            return
        }
        if (updateDownloading) return
        updateDownloading = true
        updateFraction = null
        updateProgress = str(R.string.update_preparing)
        Thread({
            var failure: String? = null
            var installed = false
            try {
                val cached = UpdateDownloader.downloadedFile(app)
                val apk: File = if (!info.sha256.isNullOrBlank()
                    && UpdateDownloader.looksValid(cached)
                    && UpdateDownloader.sha256Matches(cached, info.sha256)) {
                    cached
                } else {
                    UpdateDownloader.download(app, info.apkUrls, info.sha256, { p ->
                        handler.post {
                            updateFraction = p.fraction().coerceIn(0f, 1f)
                            updateProgress = if (p.totalBytes > 0) {
                                str(R.string.update_progress, formatSize(p.downloadedBytes),
                                    formatSize(p.totalBytes), formatSize(p.speedBytesPerSec))
                            } else str(R.string.update_downloading)
                        }
                    })
                }
                installed = UpdateDownloader.install(app, apk)
            } catch (t: Throwable) {
                android.util.Log.w("AdbSwitch", "download failed", t)
                failure = t.message
            }
            handler.post {
                updateDownloading = false
                if (installed) {
                    dialog = MuDialog.NONE
                    return@post
                }
                if (failure == null) {
                    val missingPerm = !app.packageManager.canRequestPackageInstalls()
                    awaitingInstallPermission = missingPerm
                    updateProgress = str(if (missingPerm) R.string.update_need_install_permission
                    else R.string.update_download_failed)
                } else {
                    updateProgress = str(R.string.update_download_failed)
                }
            }
        }, "update-download").start()
    }

    private fun formatSize(bytes: Long): String = when {
        bytes <= 0 -> "0 B"
        bytes < 1024 * 1024 -> String.format(Locale.getDefault(), "%d KB", bytes / 1024)
        else -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    }

}
