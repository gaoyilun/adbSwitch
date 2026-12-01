package com.elleng.adbswitch;

/**
 * 「管理开关项」弹窗的纯逻辑（Material / MIUIX 两套主题共用）。
 *
 * 两套界面各写一份规则必然会分叉（曾经 MIUIX 侧用 followsMaster / usesShortcut 初始化，
 * 把隐藏项的原配置覆盖掉了），故把「谁占快捷菜单槽位」「最多几个槽位」抽到这里，
 * 两侧共用同一口径。
 */
public final class ManageItemsLogic {

    private ManageItemsLogic() {
    }

    /**
     * 某一项是否占用桌面快捷菜单的槽位。
     *
     * 只有「受支持 + 显示中 + 勾了快捷菜单」才占槽位：
     *  - 隐藏项保留的原值不占槽位（隐藏一个已勾选项目应当释放槽位）；
     *  - 不受支持的项不发布到快捷菜单。
     */
    public static boolean occupiesShortcutSlot(boolean supported, boolean shown, boolean shortcut) {
        return supported && shown && shortcut;
    }

    /**
     * 桌面长按菜单能容纳的子开关数。
     *
     * 长按菜单实测最多显示 4 条：主开关占 1 条，「默认快捷应用」再占 0/1 条，
     * 其余留给子开关。
     *
     * @param launchInMenu 是否把「默认快捷应用」发布到快捷菜单
     * @param hasDefaultApp 是否已设置默认快捷应用
     */
    public static int maxShortcutSlots(boolean launchInMenu, boolean hasDefaultApp) {
        return 4 - 1 - (launchInMenu && hasDefaultApp ? 1 : 0);
    }

    /**
     * 「在快捷菜单中显示默认快捷应用」能否打开。
     *
     * <p>与 {@link #maxShortcutSlots} 是同一上限的两个方向：默认应用占位时，管理弹窗只允许勾
     * {@code maxShortcutSlots(true, true)} 个即 2 个子开关；反过来子开关已占满 3 个时，
     * 也不能再把默认应用塞进菜单。否则发布列表为「主开关 → 子开关 → 默认应用」共 5 条，
     * 超出后从尾部截断，被挤掉的恰好是排在最后的默认应用——用户看到开关是开的、菜单里却没有。
     *
     * @param linkage        快捷打开开启时子开关不发布，不占槽位
     * @param hasDefaultApp  未设置默认快捷应用时该条根本不发布，无需占位
     * @param occupiedSubSlots 当前真正会发布的子开关数
     */
    public static boolean canShowLaunchInMenu(boolean linkage, boolean hasDefaultApp,
                                              int occupiedSubSlots) {
        if (linkage || !hasDefaultApp) {
            return true;
        }
        return occupiedSubSlots < maxShortcutSlots(false, true);
    }
}
