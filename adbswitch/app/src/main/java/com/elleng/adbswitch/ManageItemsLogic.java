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
}
