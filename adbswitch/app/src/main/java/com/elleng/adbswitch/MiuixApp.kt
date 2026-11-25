@file:OptIn(ExperimentalScrollBarApi::class)

package com.elleng.adbswitch

import android.graphics.drawable.Drawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.elleng.adbswitch.update.UpdateConfig
import com.elleng.adbswitch.util.DrawableUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.ScrollBarDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.SnackbarResult
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Locale

/** MIUIX 主题的根页面：所有可见控件均来自 MIUIX Compose 组件库。 */
@Composable
fun MiuixApp(state: MiuixAppState) {
    val snackbarHostState = remember { SnackbarHostState() }
    DisposableEffect(Unit) {
        val detach = state.attach()
        onDispose { detach() }
    }
    val retryLabel = stringResource(R.string.auth_retry)
    LaunchedEffect(state.authNotice) {
        state.authNotice?.let {
            val result = snackbarHostState.showSnackbar(
                message = it,
                actionLabel = retryLabel,
                duration = SnackbarDuration.Indefinite,
            )
            if (result == SnackbarResult.ActionPerformed) {
                state.authNotice = null
                state.onAuthRetry()
            }
        }
    }

    // 顶栏滚动折叠：与 HyperCeiler / KernelSU 的 MIUIX 接法一致——
    // MiuixScrollBehavior 传给 TopAppBar，滚动连接挂到内容 LazyColumn 上，
    // 上滑自动收起大标题、下滑到顶自动展开（含吸附动画）。
    val scrollBehavior = MiuixScrollBehavior()
    Scaffold(
        topBar = {
            TopAppBar(
                title = stringResource(R.string.app_name),
                largeTitle = stringResource(R.string.app_name),
                subtitle = stringResource(R.string.header_subtitle),
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        val listState = rememberLazyListState()
        val contentPadding = PaddingValues(
            top = innerPadding.calculateTopPadding() + 8.dp,
            bottom = 16.dp + if (state.authNotice != null) 56.dp else 0.dp,
        )
        Box(Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = contentPadding,
            ) {
                item(key = "debug") {
                    // 首个分组不设标题（MIUI 惯例），卡片直接顶到顶栏下方。
                    Card(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
                        val master = state.masterSummary()
                        AlignedSwitchRow(
                            title = stringResource(R.string.master_title),
                            summary = master.first,
                            checked = state.current.anyOn(SwitchConfig.followedItems(state.activity)),
                            enabled = state.privileged && !state.busy,
                            onCheckedChange = { state.onMasterChange(it) },
                            startAction = { LeadingSlot { StatusDot(master.second) } },
                            trailing = {
                                // 箭头旋转加过渡，与下方子项的展开/收起动画同步
                                val rotation by animateFloatAsState(
                                    targetValue = if (state.subShown) 90f else 270f,
                                    animationSpec = tween(220),
                                    label = "master-chevron",
                                )
                                IconButton(onClick = { state.toggleExpanded() }) {
                                    Icon(
                                        MiuixIcons.Basic.ArrowRight,
                                        contentDescription = stringResource(R.string.master_collapse_desc),
                                        modifier = Modifier.rotate(rotation),
                                    )
                                }
                            },
                        )
                        val followed = SwitchConfig.followedItems(state.activity)
                        for (item in state.shownItems()) {
                            val summary = state.subSummary(item)
                            val rowVisible = !followed.contains(item) || state.subShown
                            AnimatedVisibility(
                                visible = rowVisible,
                                enter = expandVertically(
                                    animationSpec = tween(220), expandFrom = Alignment.Top) +
                                        fadeIn(animationSpec = tween(180)),
                                exit = shrinkVertically(
                                    animationSpec = tween(200), shrinkTowards = Alignment.Top) +
                                        fadeOut(animationSpec = tween(120)),
                            ) {
                                AlignedSwitchRow(
                                    title = stringResource(subTitleRes(item)),
                                    summary = summary.first,
                                    checked = when (item) {
                                        SwitchItem.USB -> state.current.usb
                                        SwitchItem.WIRELESS -> state.current.wireless
                                        SwitchItem.DEV -> state.current.dev
                                        SwitchItem.A11Y -> state.current.a11yCount > 0
                                    },
                                    // 未授权时整行仍可点（进系统设置），由 onSubChange 分流，
                                    // 不能把整行置灰——原 NavSwitchPreference 也是这个口径。
                                    enabled = true,
                                    onCheckedChange = { state.onSubChange(item, it) },
                                    startAction = { LeadingSlot { StatusDot(summary.second) } },
                                    trailing = {
                                        IconButton(onClick = { state.navigate(navTargetOf(item)) }) {
                                            Icon(MiuixIcons.Basic.ArrowRight,
                                                contentDescription = stringResource(R.string.nav_chevron_desc))
                                        }
                                    },
                                )
                            }
                        }
                        AlignedArrowRow(
                            title = stringResource(R.string.manage_items_title),
                            summary = stringResource(R.string.manage_items_sum),
                            onClick = { state.dialog = MuDialog.MANAGE_ITEMS },
                            startAction = {
                                // 编辑语义用铅笔图标（向下箭头容易被误读为展开）
                                LeadingSlot {
                                    Icon(MiuixIcons.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp),
                                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
                                }
                            },
                        )
                    }
                }

                item(key = "linkage") {
                    SmallTitle(text = stringResource(R.string.card_linkage_title))
                    Card(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
                        AlignedSwitchRow(
                            title = stringResource(R.string.linkage_switch),
                            summary = stringResource(R.string.linkage_sum),
                            checked = state.linkageOn,
                            enabled = state.privileged,
                            onCheckedChange = { state.setLinkage(it) },
                        )
                        AlignedSwitchRow(
                            title = stringResource(R.string.kill_before_open_title),
                            summary = state.killSummary,
                            checked = state.killChecked,
                            enabled = state.killEnabled,
                            onCheckedChange = { state.setKillUserChoice(it) },
                        )
                        AlignedArrowRow(
                            title = stringResource(R.string.linkage_default_title),
                            summary = if (state.defaultApp.isEmpty()) {
                                stringResource(R.string.linkage_default_none)
                            } else {
                                state.labelFor(state.defaultApp)
                            },
                            enabled = state.privileged,
                            onClick = {
                                if (state.apps.isEmpty()) state.toast(R.string.linkage_apps_empty_toast, true)
                                else state.dialog = MuDialog.DEFAULT_PICKER
                            },
                            endAction = {
                                if (state.defaultApp.isNotEmpty()) {
                                    AppIcon(state.labelFor(state.defaultApp), state.iconFor(state.defaultApp), 20.dp)
                                }
                            },
                        )
                        for (pkg in state.apps) {
                            QuickAppRow(state, pkg)
                        }
                        AlignedArrowRow(
                            title = stringResource(R.string.linkage_manage_title),
                            summary = stringResource(
                                if (state.apps.isEmpty()) R.string.linkage_apps_empty
                                else R.string.linkage_manage_sum
                            ),
                            enabled = state.privileged,
                            onClick = { state.openAppPicker() },
                        )
                        AlignedSwitchRow(
                            title = stringResource(R.string.manage_shortcut_app),
                            summary = stringResource(R.string.manage_shortcut_app_sum),
                            checked = state.launchInMenu,
                            enabled = state.privileged,
                            onCheckedChange = { state.updateLaunchInMenu(it) },
                        )
                    }
                }

                item(key = "notify") {
                    SmallTitle(text = stringResource(R.string.card_notify_title))
                    Card(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
                        AlignedSwitchRow(
                            title = stringResource(R.string.btn_temp_close),
                            summary = stringResource(R.string.temp_close_sum),
                            checked = state.notifyOn,
                            onCheckedChange = { state.setNotify(it) },
                        )
                        if (state.showLiveUpdate()) {
                            AlignedArrowRow(
                                title = stringResource(R.string.live_update_title),
                                summary = stringResource(R.string.live_update_sum),
                                onClick = { state.openLiveUpdate() },
                            )
                        }
                    }
                }

                item(key = "settings") {
                    SmallTitle(text = stringResource(R.string.card_settings_title))
                    Card(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
                        val auth = state.authSummary()
                        AlignedArrowRow(
                            title = stringResource(R.string.auth_mode_title),
                            summary = auth.first,
                            summaryColor = if (auth.second) MiuixTheme.colorScheme.error
                            else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            onClick = { state.dialog = MuDialog.AUTH_MODE },
                        )
                        AlignedArrowRow(
                            title = stringResource(R.string.ui_theme_title),
                            summary = stringResource(
                                if (state.theme == ThemePrefs.MIUIX) R.string.ui_theme_sum_miuix
                                else R.string.ui_theme_sum
                            ),
                            onClick = { state.dialog = MuDialog.THEME },
                        )
                        AlignedArrowRow(
                            title = stringResource(R.string.about_title),
                            summary = state.aboutSummary,
                            onClick = { state.dialog = MuDialog.ABOUT },
                        )
                    }
                }
            }
            VerticalScrollBar(
                adapter = rememberScrollBarAdapter(listState),
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                trackPadding = contentPadding,
            )
        }

        AllDialogs(state)
    }
}

/** 统一的前置图标槽位（24dp）：调试卡片每行的状态圆点/编辑图标都居中放进来，
 *  保证文字起点一致、图标中心落在同一条中线上。 */
@Composable
private fun LeadingSlot(content: @Composable () -> Unit) {
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun StatusDot(colorRes: Int) {
    Box(
        Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(colorResource(colorRes))
    )
}

/**
 * 自绘对齐行：startAction / 文字 / 尾部内容全部 CenterVertically 排布，
 * 修复库 SwitchPreference 内 endActions 顶对齐导致的「开关、箭头与文字不在同一水平线」。
 */
@Composable
private fun AlignedRow(
    title: String,
    summary: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    titleColor: Color? = null,
    summaryColor: Color? = null,
    minHeight: androidx.compose.ui.unit.Dp = 56.dp,
    verticalPadding: androidx.compose.ui.unit.Dp = 12.dp,
    titleFontSize: androidx.compose.ui.unit.TextUnit = MiuixTheme.textStyles.headline1.fontSize,
    startAction: (@Composable () -> Unit)? = null,
    endAction: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    role: Role? = null,
) {
    val clickableModifier = if (enabled && onClick != null) {
        Modifier.clickable(role = role) { onClick() }
    } else Modifier
    val tColor = titleColor ?: if (enabled) MiuixTheme.colorScheme.onBackground
    else MiuixTheme.colorScheme.disabledOnSecondaryVariant
    val sColor = summaryColor ?: if (enabled) MiuixTheme.colorScheme.onSurfaceVariantSummary
    else MiuixTheme.colorScheme.disabledOnSecondaryVariant
    Row(
        modifier = modifier
            .heightIn(min = minHeight)
            .fillMaxWidth()
            .then(clickableModifier)
            .padding(horizontal = 16.dp, vertical = verticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (startAction != null) {
            startAction()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = titleFontSize,
                fontWeight = FontWeight.Medium,
                color = tColor,
            )
            if (summary != null) {
                Text(
                    text = summary,
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = sColor,
                )
            }
        }
        endAction?.invoke(this)
    }
}

/** 开关行：整行点击 = 拨动开关，trailing（如折叠箭头）在开关左侧。 */
@Composable
private fun AlignedSwitchRow(
    title: String,
    summary: String?,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
    startAction: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val rowClick: (() -> Unit)? = if (enabled) {
        { onCheckedChange(!checked) }
    } else null
    AlignedRow(
        title = title,
        summary = summary,
        enabled = enabled,
        startAction = startAction,
        onClick = rowClick,
        role = Role.Switch,
        endAction = {
            trailing?.invoke(this)
            if (trailing != null) Spacer(Modifier.width(4.dp))
            Switch(
                checked = checked,
                onCheckedChange = { on -> onCheckedChange(on) },
                enabled = enabled,
            )
        },
    )
}

/** 箭头行：右侧小箭头（样式对齐库 ArrowPreference），可带额外 endAction（如图标）。 */
@Composable
private fun AlignedArrowRow(
    title: String,
    summary: String?,
    enabled: Boolean = true,
    summaryColor: Color? = null,
    startAction: (@Composable () -> Unit)? = null,
    endAction: (@Composable RowScope.() -> Unit)? = null,
    onClick: () -> Unit,
) {
    AlignedRow(
        title = title,
        summary = summary,
        enabled = enabled,
        summaryColor = summaryColor,
        startAction = startAction,
        onClick = onClick,
        endAction = {
            endAction?.invoke(this)
            if (endAction != null) Spacer(Modifier.width(8.dp))
            Image(
                modifier = Modifier.size(width = 10.dp, height = 16.dp),
                imageVector = MiuixIcons.Basic.ArrowRight,
                contentDescription = null,
                colorFilter = ColorFilter.tint(
                    if (enabled) MiuixTheme.colorScheme.onSurfaceVariantActions
                    else MiuixTheme.colorScheme.disabledOnSecondaryVariant),
            )
        },
    )
}

/** 经典两列圆点拖拽柄：用户一眼能看出「按住拖动排序」。 */
@Composable
private fun DragGrip() {
    val color = MiuixTheme.colorScheme.onSurfaceVariantActions
    Canvas(Modifier.size(width = 12.dp, height = 18.dp)) {
        val r = 1.6.dp.toPx()
        listOf(size.width * 0.25f, size.width * 0.75f).forEach { x ->
            listOf(size.height * 0.12f, size.height * 0.5f, size.height * 0.88f).forEach { y ->
                drawCircle(color, radius = r, center = Offset(x, y))
            }
        }
    }
}

@Composable
private fun QuickAppRow(state: MiuixAppState, pkg: String) {
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier.combinedClickable(
            onClick = { state.quickLaunch(pkg) },
            onLongClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                state.createDesktopShortcut(pkg)
            },
        )
    ) {
        BasicComponent(
            title = state.labelFor(pkg),
            summary = stringResource(R.string.quick_hint),
            enabled = state.privileged,
            startAction = { AppIcon(state.labelFor(pkg), state.iconFor(pkg), 32.dp) },
        )
    }
}

@Composable
private fun AppIcon(label: String, drawable: Drawable?, size: androidx.compose.ui.unit.Dp) {
    val bitmap = remember(drawable) { drawable?.let { DrawableUtils.toBitmap(it, 96) } }
    if (bitmap != null) {
        Image(bitmap.asImageBitmap(), contentDescription = label,
            modifier = Modifier.size(size).clip(RoundedCornerShape(8.dp)))
    } else {
        Box(Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(MiuixTheme.colorScheme.secondaryContainer))
    }
}

private fun subTitleRes(item: SwitchItem): Int = when (item) {
    SwitchItem.USB -> R.string.usb_title
    SwitchItem.WIRELESS -> R.string.wireless_title
    SwitchItem.DEV -> R.string.devopts_title
    SwitchItem.A11Y -> R.string.a11y_title
}

private fun navTargetOf(item: SwitchItem): SettingsNav.Target = when (item) {
    SwitchItem.USB -> SettingsNav.Target.USB
    SwitchItem.WIRELESS -> SettingsNav.Target.WIRELESS
    SwitchItem.DEV -> SettingsNav.Target.DEV_OPTIONS
    SwitchItem.A11Y -> SettingsNav.Target.A11Y
}

@Composable
private fun AllDialogs(state: MiuixAppState) {
    // 所有弹窗常驻组合，由 show 标志驱动库内部 260ms 退出动画；
    // 用 when 直接卸载 OverlayDialog 会跳过退出动画（弹窗直接消失）。
    // 隐藏时 DialogContentLayout 会在内部提前 return，内容并不实际组合，无额外开销。
    OverlayDialog(
        show = state.dialog == MuDialog.THEME,
        title = stringResource(R.string.ui_theme_choose),
        onDismissRequest = { state.dialog = MuDialog.NONE },
    ) {
        ThemeDialogContent(state)
    }
    OverlayDialog(
        show = state.dialog == MuDialog.AUTH_MODE,
        title = stringResource(R.string.auth_choose_title),
        onDismissRequest = { state.dialog = MuDialog.NONE },
    ) {
        val modes = listOf(AuthManager.Mode.SECURE_SETTINGS, AuthManager.Mode.ROOT, AuthManager.Mode.SHIZUKU)
        val labels = listOf(R.string.auth_mode_wss, R.string.auth_mode_root, R.string.auth_mode_shizuku)
        val current = AuthManager.getMode(state.activity)
        modes.forEachIndexed { index, mode ->
            RadioButtonPreference(
                title = stringResource(labels[index]),
                selected = mode == current,
                onClick = { state.applyAuthMode(mode) },
            )
        }
    }
    OverlayDialog(
        show = state.dialog == MuDialog.WSS,
        title = stringResource(R.string.auth_bootstrap_title),
        onDismissRequest = { state.closeWssDialog() },
    ) { WssDialogContent(state) }
    OverlayDialog(
        show = state.dialog == MuDialog.APP_PICKER,
        title = stringResource(R.string.picker_title_multi_count, state.apps.size),
        onDismissRequest = { state.dialog = MuDialog.NONE },
    ) { AppPickerContent(state) }
    OverlayDialog(
        show = state.dialog == MuDialog.DEFAULT_PICKER,
        title = stringResource(R.string.linkage_default_title),
        onDismissRequest = { state.dialog = MuDialog.NONE },
    ) { DefaultPickerContent(state) }
    OverlayDialog(
        show = state.dialog == MuDialog.MANAGE_ITEMS,
        title = stringResource(R.string.manage_items_title),
        onDismissRequest = { state.dialog = MuDialog.NONE },
    ) { ManageItemsContent(state) }
    OverlayDialog(
        show = state.dialog == MuDialog.ABOUT,
        title = stringResource(R.string.about_title),
        onDismissRequest = { state.dialog = MuDialog.NONE },
    ) { AboutContent(state) }
    OverlayDialog(
        show = state.dialog == MuDialog.UPDATE,
        title = stringResource(R.string.update_found, state.updateInfo?.versionName.orEmpty()),
        // 强制更新不允许点外部 / 返回关闭（与 Material 的 setCancelable(!mandatory) 同口径）
        onDismissRequest = {
            if (state.updateInfo?.mandatory != true) state.dialog = MuDialog.NONE
        },
    ) { UpdateContent(state) }
    ConfirmDialog(
        shown = state.dialog == MuDialog.A11Y_CONFIRM,
        state = state,
        title = stringResource(R.string.a11y_hidden_title),
        message = stringResource(R.string.a11y_hidden_msg),
        positive = stringResource(R.string.a11y_hidden_continue),
        onPositive = { state.confirmA11yContinue() },
    )
    ConfirmDialog(
        shown = state.dialog == MuDialog.NAV_CONFIRM,
        state = state,
        title = stringResource(R.string.nav_confirm_title),
        message = stringResource(R.string.nav_confirm_msg),
        positive = stringResource(android.R.string.ok),
        onPositive = { state.navigateConfirmed() },
    )
    ConfirmDialog(
        shown = state.dialog == MuDialog.LINKAGE_HINT,
        state = state,
        title = stringResource(R.string.linkage_hint_title),
        message = stringResource(R.string.linkage_hint_body),
        positive = stringResource(android.R.string.ok),
        onPositive = null,
    )
    ConfirmDialog(
        shown = state.dialog == MuDialog.LIVE_UPDATE,
        state = state,
        title = null,
        message = stringResource(R.string.live_update_test_sent_plain) + "\n\n" +
                stringResource(R.string.live_update_grant),
        positive = stringResource(android.R.string.ok),
        onPositive = { state.openLiveUpdateSettings() },
    )
}

/** 确定类按钮：统一用主题强调色（primary），与普通灰底按钮区分。 */
@Composable
private fun PrimaryButton(
    text: String,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.buttonColorsPrimary(),
    ) { Text(text) }
}

/** 弹窗按钮区的统一版式：主按钮实心，次按钮文字样式，按钮之间留 8dp 呼吸间距。 */
@Composable
private fun DialogButtons(
    positive: String,
    negative: String? = null,
    positiveEnabled: Boolean = true,
    onPositive: () -> Unit,
    onNegative: (() -> Unit)? = null,
) {
    Spacer(Modifier.height(12.dp))
    PrimaryButton(text = positive, enabled = positiveEnabled, modifier = Modifier.fillMaxWidth(),
        onClick = onPositive)
    if (negative != null) {
        Spacer(Modifier.height(8.dp))
        TextButton(text = negative, onClick = { onNegative?.invoke() }, modifier = Modifier.fillMaxWidth())
    }
}

/** 单行双按钮版式：取消居左（文字样式），确定居右（强调色实心）。 */
@Composable
private fun InlineDialogButtons(
    positive: String,
    negative: String,
    positiveEnabled: Boolean = true,
    onPositive: () -> Unit,
    onNegative: () -> Unit,
) {
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(text = negative, onClick = onNegative, modifier = Modifier.weight(1f))
        PrimaryButton(text = positive, enabled = positiveEnabled, modifier = Modifier.weight(1f),
            onClick = onPositive)
    }
}

/** 单行两个次级按钮（不带强调）。 */
@Composable
private fun InlineTextButtonRow(
    leftText: String,
    onLeft: () -> Unit,
    rightText: String,
    onRight: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(text = leftText, onClick = onLeft, modifier = Modifier.weight(1f))
        TextButton(text = rightText, onClick = onRight, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ConfirmDialog(
    shown: Boolean,
    state: MiuixAppState,
    title: String?,
    message: String,
    positive: String,
    onPositive: (() -> Unit)?,
) {
    OverlayDialog(
        show = shown,
        title = title,
        summary = message,
        onDismissRequest = { state.dialog = MuDialog.NONE },
    ) {
        DialogButtons(
            positive = positive,
            negative = stringResource(android.R.string.cancel),
            onPositive = {
                state.dialog = MuDialog.NONE
                onPositive?.invoke()
            },
            onNegative = { state.dialog = MuDialog.NONE },
        )
    }
}

@Composable
private fun ThemeDialogContent(state: MiuixAppState) {
    // 点了当前主题 = 直接确认关闭弹窗，不做切换。
    RadioButtonPreference(
        title = stringResource(R.string.ui_theme_material),
        selected = state.theme == ThemePrefs.MATERIAL,
        onClick = {
            if (state.theme == ThemePrefs.MATERIAL) state.dialog = MuDialog.NONE
            else state.changeTheme(ThemePrefs.MATERIAL)
        },
    )
    RadioButtonPreference(
        title = stringResource(R.string.ui_theme_miuix),
        selected = state.theme == ThemePrefs.MIUIX,
        onClick = {
            if (state.theme == ThemePrefs.MIUIX) state.dialog = MuDialog.NONE
            else state.changeTheme(ThemePrefs.MIUIX)
        },
    )
}

@Composable
private fun WssDialogContent(state: MiuixAppState) {
    Text(text = stringResource(R.string.auth_bootstrap_body), style = MiuixTheme.textStyles.main)
    Spacer(Modifier.height(8.dp))
    Text(text = stringResource(R.string.auth_bootstrap_cmd_label),
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    Text(text = AuthManager.grantCommand(state.activity), style = MiuixTheme.textStyles.main)
    Spacer(Modifier.height(12.dp))
    // 本弹窗刻意不用强调色：两条授权路径（root / Shizuku）权重相同，都是普通实心按钮。
    // 三个会关闭弹窗的动作都走 closeWssDialog()：关闭后按当前授权状态恢复底部「重试」提示，
    // 与 Material 的 onDismiss 回调同一口径（代跑失败时弹窗会再弹回来）。
    Button(onClick = { state.closeWssDialog(); state.runGrantAsync(false) },
        modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.auth_bootstrap_via_root))
    }
    Spacer(Modifier.height(8.dp))
    Button(onClick = { state.closeWssDialog(); state.grantWssViaShizuku() },
        enabled = com.elleng.adbswitch.util.ShizukuUtil.running(),
        modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.auth_bootstrap_via_shizuku))
    }
    Spacer(Modifier.height(8.dp))
    TextButton(text = stringResource(R.string.auth_bootstrap_copy),
        onClick = { state.copyGrantCommand() }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    TextButton(text = stringResource(android.R.string.cancel),
        onClick = { state.closeWssDialog() }, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun AppPickerContent(state: MiuixAppState) {
    // 应用列表在 IO 线程加载：组合先出弹窗+转圈，不再阻塞主线程（消除打开延迟）。
    var entries by remember { mutableStateOf<List<MuAppEntry>?>(null) }
    LaunchedEffect(Unit) {
        entries = withContext(Dispatchers.IO) { state.queryApps() }
    }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>().apply { addAll(state.apps) } }
    Spacer(Modifier.height(10.dp)) // 标题 → 搜索框
    TextField(value = query, onValueChange = { query = it },
        label = stringResource(R.string.picker_hint), modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(12.dp)) // 搜索框 → 应用列表
    val loaded = entries
    // 列表区域固定高度：加载占位与加载完成后同高，避免弹窗高度跳变闪一下。
    if (loaded == null) {
        Box(Modifier.fillMaxWidth().height(520.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else {
        val filtered = loaded.filter {
            query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true)
        }
        LazyColumn(Modifier.height(520.dp)) {
            items(filtered, key = { it.pkg }) { entry ->
                // 紧凑行：行高比库默认行小一半左右，列表不再稀疏
                AlignedRow(
                    title = entry.label,
                    summary = entry.pkg,
                    minHeight = 48.dp,
                    verticalPadding = 6.dp,
                    startAction = { AppIcon(entry.label, entry.icon, 32.dp) },
                    onClick = {
                        if (entry.pkg in selected) selected.remove(entry.pkg) else selected.add(entry.pkg)
                    },
                    endAction = {
                        Checkbox(state = androidx.compose.ui.state.ToggleableState(entry.pkg in selected), onClick = {
                            if (entry.pkg in selected) selected.remove(entry.pkg) else selected.add(entry.pkg)
                        })
                    },
                )
            }
        }
    }
    InlineDialogButtons(
        positive = stringResource(R.string.picker_confirm),
        negative = stringResource(android.R.string.cancel),
        onPositive = {
            state.applyApps(selected.toList())
            state.dialog = MuDialog.NONE
        },
        onNegative = { state.dialog = MuDialog.NONE },
    )
}

@Composable
private fun DefaultPickerContent(state: MiuixAppState) {
    val apps = remember { state.apps.toList() }
    // 无确认/取消按钮：点击即选中并关闭弹窗。
    // 行内三列并列且水平居中：对勾（固定槽位）→ 应用图标 → 名称/包名。
    LazyColumn(Modifier.heightIn(max = 520.dp)) {
        items(apps, key = { it }) { pkg ->
            val selected = pkg == state.defaultApp
            AlignedRow(
                title = state.labelFor(pkg),
                summary = pkg,
                minHeight = 52.dp,
                verticalPadding = 8.dp,
                startAction = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 固定 20dp 对勾槽位：未选中留空占位，保证每行三列同轴
                        Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                            if (selected) {
                                Icon(MiuixIcons.Basic.Check, contentDescription = null,
                                    tint = MiuixTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp))
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        AppIcon(state.labelFor(pkg), state.iconFor(pkg), 32.dp)
                    }
                },
                onClick = {
                    state.updateDefaultApp(pkg)
                    state.dialog = MuDialog.NONE
                },
            )
        }
    }
}

@Composable
private fun ManageItemsContent(state: MiuixAppState) {
    val order = remember { mutableStateListOf<SwitchItem>().apply { addAll(SwitchConfig.getOrder(state.activity)) } }
    // 三项配置以 (shown, follow, shortcut) 存在对话框局部状态里，确认时一次性落盘。
    // 草稿必须用 rawFollow / rawShortcut（原始值）初始化，不能用 followsMaster / usesShortcut：
    // 后者对隐藏项恒返回 false，隐藏项重新显示并确认后，原来的跟随 / 快捷菜单配置会被覆盖掉
    // （与 Material 的 ManageItemsDialog 同一口径）。
    val config = remember {
        mutableStateMapOf<SwitchItem, Triple<Boolean, Boolean, Boolean>>().apply {
            SwitchItem.values().forEach { item ->
                put(item, Triple(
                    SwitchConfig.isShown(state.activity, item),
                    SwitchConfig.rawFollow(state.activity, item),
                    SwitchConfig.rawShortcut(state.activity, item),
                ))
            }
        }
    }
    val maxShortcuts = ManageItemsLogic.maxShortcutSlots(
        state.launchInMenu, state.defaultApp.isNotEmpty())
    // 槽位只算「真正会发布的项」：隐藏项保留的原值不占槽位，不支持的项也不占。
    // 否则隐藏一个已勾选项目不会释放槽位，其他项目仍被错误地置灰。
    val shortcutCount = config.count { (item, v) ->
        ManageItemsLogic.occupiesShortcutSlot(item.supported(), v.first, v.third)
    }

    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    var draggingItem by remember { mutableStateOf<SwitchItem?>(null) }
    var dragOffset by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }

    /** 拖拽跨过相邻项中心时交换位置；换位后按新布局回填拖拽偏移，保证视觉连续。 */
    fun moveIfCrossed(item: SwitchItem, delta: Float) {
        val info = listState.layoutInfo.visibleItemsInfo
        val cur = info.firstOrNull { it.key == item.name } ?: return
        val idx = order.indexOf(item)
        val center = cur.offset + cur.size / 2f + dragOffset
        if (idx > 0) {
            val prev = info.firstOrNull { it.key == order[idx - 1].name }
            if (prev != null && center < prev.offset + prev.size / 2f) {
                order.removeAt(idx)
                order.add(idx - 1, item)
                // 换位后该项的基础 offset 变为原邻居的位置：按此回填偏移保持屏幕位置连续
                dragOffset = (cur.offset + dragOffset) - prev.offset
                return
            }
        }
        if (idx < order.size - 1) {
            val next = info.firstOrNull { it.key == order[idx + 1].name }
            if (next != null && center > next.offset + next.size / 2f) {
                order.removeAt(idx)
                order.add(idx + 1, item)
                dragOffset = (cur.offset + dragOffset) - next.offset
            }
        }
    }

    LazyColumn(state = listState, modifier = Modifier.heightIn(max = 520.dp)) {
        items(order, key = { it.name }) { item ->
            val (shown, follow, shortcut) = config[item] ?: Triple(false, false, false)
            fun update(change: (Triple<Boolean, Boolean, Boolean>) -> Triple<Boolean, Boolean, Boolean>) {
                config[item] = change(config[item] ?: Triple(false, false, false))
            }
            val dragModifier = if (draggingItem == item) {
                Modifier.zIndex(1f).graphicsLayer { translationY = dragOffset }
            } else Modifier
            Column(modifier = dragModifier) {
                // 紧凑标题行：行高与上下内边距均减半，缩短与下方子开关行的间距
                AlignedRow(
                    title = stringResource(subTitleRes(item)),
                    summary = null,
                    minHeight = 40.dp,
                    verticalPadding = 4.dp,
                    startAction = {
                        Checkbox(state = androidx.compose.ui.state.ToggleableState(shown),
                            enabled = item.supported(),
                            onClick = { if (item.supported()) update { it.copy(first = !it.first) } })
                    },
                    endAction = {
                        // 拖拽柄：长按拖动排序（对应原 ItemTouchHelper 拖拽语义）
                        Box(
                            modifier = Modifier.size(40.dp).pointerInput(item) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        draggingItem = item
                                        dragOffset = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        dragOffset += dragAmount.y
                                        moveIfCrossed(item, dragAmount.y)
                                    },
                                    onDragEnd = { draggingItem = null; dragOffset = 0f },
                                    onDragCancel = { draggingItem = null; dragOffset = 0f },
                                )
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            DragGrip()
                        }
                    },
                )
                // 两个从属开关：小字号、合并到一行，紧贴标题行
                Row(
                    modifier = Modifier.padding(start = 34.dp, end = 8.dp).height(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.manage_follow),
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = follow && shown,
                        enabled = shown && item.supported(),
                        onCheckedChange = { on -> update { it.copy(second = on) } },
                        modifier = Modifier.scale(0.8f),
                    )
                    if (!state.linkageOn) {
                        Spacer(Modifier.width(16.dp))
                        Text(
                            text = stringResource(R.string.manage_shortcut),
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(
                            checked = shortcut && shown,
                            enabled = shown && item.supported() && (shortcut || shortcutCount < maxShortcuts),
                            onCheckedChange = { on -> update { it.copy(third = on) } },
                            modifier = Modifier.scale(0.8f),
                        )
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp)) // 列表与按钮区之间留白
    InlineDialogButtons(
        positive = stringResource(R.string.picker_confirm),
        negative = stringResource(android.R.string.cancel),
        onPositive = {
            config.forEach { (item, value) ->
                SwitchConfig.setShown(state.activity, item, value.first)
                SwitchConfig.setFollowMaster(state.activity, item, value.second)
                SwitchConfig.setShortcut(state.activity, item, value.third)
            }
            SwitchConfig.setOrder(state.activity, order)
            ToggleShortcuts.markDirty(state.activity)
            state.refresh(DebugController.read(state.activity))
            state.dialog = MuDialog.NONE
        },
        onNegative = { state.dialog = MuDialog.NONE },
    )
}

@Composable
private fun AboutContent(state: MiuixAppState) {
    // 与「关于」标题拉开间距
    Spacer(Modifier.height(16.dp))
    // 头部：应用图标 + 名称/版本 + 包名，整组水平居中、整体加大；下方说明文字同样居中。
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val selfIcon = remember {
            try { state.activity.packageManager.getApplicationIcon(state.activity.packageName) }
            catch (t: Throwable) { null }
        }
        AppIcon(
            label = stringResource(R.string.app_name),
            drawable = selfIcon,
            size = 56.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                text = "${stringResource(R.string.app_name)} ${BuildConfig.VERSION_NAME}",
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = state.activity.packageName,
                fontSize = 14.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
    Spacer(Modifier.height(14.dp))
    // 两行说明水平居中：第一行 = 构建时间 + 空格 + 「构建」，第二行授权状态。
    Text(
        text = java.text.SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(java.util.Date(BuildConfig.BUILD_TIME_MS)) +
                " " + stringResource(R.string.about_build_time_suffix),
        fontSize = 14.sp,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.fillMaxWidth(),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    val auth = state.authSummary()
    Text(
        text = auth.first,
        fontSize = 14.sp,
        color = if (auth.second) MiuixTheme.colorScheme.error
        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.fillMaxWidth(),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
    )
    Spacer(Modifier.height(22.dp))
    // 四个按钮两行两列；确定按钮用实心强调，其余为文字按钮。
    InlineTextButtonRow(
        leftText = stringResource(R.string.update_check),
        onLeft = { state.dialog = MuDialog.NONE; state.manualUpdateCheck() },
        rightText = stringResource(R.string.about_credit),
        onRight = { state.openExternalUrl("https://elleng.eu.org") },
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(text = stringResource(R.string.about_info_desc),
            onClick = { state.openExternalUrl("https://github.com/gaoyilun/adbSwitch") },
            modifier = Modifier.weight(1f))
        PrimaryButton(text = stringResource(android.R.string.ok),
            modifier = Modifier.weight(1f),
            onClick = { state.dialog = MuDialog.NONE })
    }
}

@Composable
private fun UpdateContent(state: MiuixAppState) {
    val info = state.updateInfo ?: return
    // 强制更新：不允许点外部 / 返回 / 取消按钮关闭（与 Material 的 setCancelable(!mandatory) 同口径）
    val mandatory = info.mandatory
    // 更新说明全程保持显示（下载中也可见）
    if (info.notes.isNotBlank()) {
        // 长更新日志要能滚动阅读：只给最大高度会被截断且读不到后面的内容
        val notesScroll = rememberScrollState()
        Text(text = info.notes.trim(), style = MiuixTheme.textStyles.main,
            modifier = Modifier.heightIn(max = 240.dp).verticalScroll(notesScroll))
        Spacer(Modifier.height(12.dp))
    }
    if (state.updateDownloading) {
        LinearProgressIndicator(progress = state.updateFraction, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Text(text = state.updateProgress, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    } else if (state.updateProgress.isNotEmpty()) {
        Text(text = state.updateProgress, color = MiuixTheme.colorScheme.error)
    }
    Spacer(Modifier.height(14.dp))
    val direct = state.canDirectDownload(info)
    val positiveLabel = stringResource(if (direct && !state.updateDownloading) R.string.update_now
    else if (state.updateProgress.isNotEmpty()) R.string.update_retry else R.string.update_open_page)
    if (!info.fallbackUrl.isNullOrBlank()) {
        // 备用下载（文字样式）与立即更新（实心强调）同行
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(text = stringResource(R.string.update_backup),
                onClick = { state.openExternalUrl(info.fallbackUrl); state.dialog = MuDialog.NONE },
                modifier = Modifier.weight(1f))
            PrimaryButton(text = positiveLabel, enabled = !state.updateDownloading,
                modifier = Modifier.weight(1f),
                onClick = {
                    if (direct) state.startDownload()
                    else {
                        state.openExternalUrl(info.fallbackUrl ?: UpdateConfig.PGYER_PAGE_URL)
                        state.dialog = MuDialog.NONE
                    }
                })
        }
        if (!mandatory) {
            Spacer(Modifier.height(8.dp))
            TextButton(text = stringResource(android.R.string.cancel), modifier = Modifier.fillMaxWidth(),
                onClick = { state.dialog = MuDialog.NONE })
        }
    } else {
        DialogButtons(
            positive = positiveLabel,
            negative = if (mandatory) null else stringResource(android.R.string.cancel),
            positiveEnabled = !state.updateDownloading,
            onPositive = {
                if (direct) state.startDownload()
                else {
                    state.openExternalUrl(info.fallbackUrl ?: UpdateConfig.PGYER_PAGE_URL)
                    state.dialog = MuDialog.NONE
                }
            },
            onNegative = { state.dialog = MuDialog.NONE },
        )
    }
}
