package com.elleng.adbswitch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 护栏：入口 Intent 的分发规则。
 *
 * 入口（桌面快捷方式 / 通知 / 磁贴）在 Activity 已存在时走 onNewIntent，不重建也不
 * 重新初始化 —— 只把 Intent 缓存下来等人消费的话，这次入口永远不会被处理
 * （桌面快捷方式点了没反应、自动联动不执行）。
 */
public class EntryRouterTest {

    @Test
    public void handlesImmediatelyWhenStateReady() {
        assertEquals(EntryRouter.Dispatch.HANDLE_NOW, EntryRouter.dispatch(true));
    }

    @Test
    public void cachesWhenStateNotReady() {
        assertEquals(EntryRouter.Dispatch.CACHE, EntryRouter.dispatch(false));
    }

    @Test
    public void coldStartUsesLaunchIntent() {
        assertEquals("launch", EntryRouter.pendingEntry("launch", null, false));
    }

    @Test
    public void recreateRestoresUnconsumedEntry() {
        // 配置变更前存在未消费的 Intent：重建后仍要处理它，不能丢
        assertEquals("pending", EntryRouter.pendingEntry("launch", "pending", true));
    }

    @Test
    public void recreateDoesNotReplayConsumedEntry() {
        // 已消费过的入口在重建后为 null：不得重放（否则一次联动会被执行两遍）
        assertNull(EntryRouter.pendingEntry("launch", null, true));
    }
}
