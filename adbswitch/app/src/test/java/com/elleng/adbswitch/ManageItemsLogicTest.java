package com.elleng.adbswitch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 护栏：「管理开关项」的槽位规则。
 *
 * 老实现把「隐藏项保留的原值」也算进快捷菜单槽位计数，于是隐藏一个已勾选项目
 * 不会释放槽位，其他项目仍被错误地置灰。
 */
public class ManageItemsLogicTest {

    @Test
    public void shownAndCheckedOccupiesSlot() {
        assertTrue(ManageItemsLogic.occupiesShortcutSlot(true, true, true));
    }

    @Test
    public void hiddenItemDoesNotOccupySlot() {
        // 隐藏项保留的原值不占槽位
        assertFalse(ManageItemsLogic.occupiesShortcutSlot(true, false, true));
    }

    @Test
    public void uncheckedItemDoesNotOccupySlot() {
        assertFalse(ManageItemsLogic.occupiesShortcutSlot(true, true, false));
    }

    @Test
    public void unsupportedItemDoesNotOccupySlot() {
        assertFalse(ManageItemsLogic.occupiesShortcutSlot(false, true, true));
    }

    @Test
    public void slotLimitWithoutLaunchApp() {
        // 主开关占 1 条，其余 3 条给子开关
        assertEquals(3, ManageItemsLogic.maxShortcutSlots(false, false));
        assertEquals(3, ManageItemsLogic.maxShortcutSlots(true, false));
    }

    @Test
    public void slotLimitWithLaunchApp() {
        // 「默认快捷应用」也发布到菜单时再占 1 条
        assertEquals(2, ManageItemsLogic.maxShortcutSlots(true, true));
    }

    /**
     * 反向漏洞：默认应用关着时子开关可勾满 3 个，此时再打开默认应用会让发布列表变 5 条，
     * 截尾丢掉的是排在最后的默认应用——开关显示为开、菜单里却没有。
     */
    @Test
    public void launchBlockedWhenSubSlotsFull() {
        assertFalse(ManageItemsLogic.canShowLaunchInMenu(false, true, 3));
    }

    @Test
    public void launchAllowedWhenSubSlotsAvailable() {
        assertTrue(ManageItemsLogic.canShowLaunchInMenu(false, true, 2));
        assertTrue(ManageItemsLogic.canShowLaunchInMenu(false, true, 0));
    }

    @Test
    public void launchAllowedWhenNoDefaultApp() {
        // 未设置默认应用时该条根本不发布，不必预留槽位
        assertTrue(ManageItemsLogic.canShowLaunchInMenu(false, false, 3));
    }

    @Test
    public void launchAllowedWhenLinkageOn() {
        // 快捷打开开启时子开关不发布，槽位不冲突
        assertTrue(ManageItemsLogic.canShowLaunchInMenu(true, true, 3));
    }
}
