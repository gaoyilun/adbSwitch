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
}
