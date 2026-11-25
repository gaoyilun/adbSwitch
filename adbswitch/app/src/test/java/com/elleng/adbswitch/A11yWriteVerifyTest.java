package com.elleng.adbswitch;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 护栏：无障碍写入的「回读校验」判定。
 *
 * 老实现把「我们写下去的目标列表」直接当成真实状态提交 —— ROM 静默丢弃 / 裁剪
 * {@code settings put} 时，shell 调用照样成功返回，界面就会显示一个并未真实达到的状态
 * （关掉了却显示「已关闭」，实际服务还开着）。
 *
 * 判定只比第三方条目：系统预装服务（TalkBack 等）不归本 App 管，与开关语义无关。
 */
public class A11yWriteVerifyTest {

    private static final String A = "com.x8bit.bitwarden/.Accessibility";
    private static final String B = "com.foo.bar/.Service";

    private static List<String> list(String... items) {
        return Arrays.asList(items);
    }

    // —— 关闭路径：目标里没有第三方条目，回读里也不能再有 ——

    @Test
    public void closeFullyApplied() {
        // 目标 = 只剩系统服务；回读 = 同样没有第三方条目 → 达成
        assertTrue(DebugController.a11yWriteAchieved(
                Collections.emptyList(), Collections.emptyList()));
    }

    @Test
    public void closeDroppedByRom() {
        // 写入被丢弃：回读里第三方条目还在 → 没达成
        assertFalse(DebugController.a11yWriteAchieved(
                Collections.emptyList(), list(A)));
    }

    @Test
    public void closePartiallyApplied() {
        // 部分丢弃：还剩一条 → 没达成
        assertFalse(DebugController.a11yWriteAchieved(
                Collections.emptyList(), list(A, B)));
    }

    // —— 恢复路径：目标里的第三方条目必须都在回读里 ——

    @Test
    public void restoreFullyApplied() {
        assertTrue(DebugController.a11yWriteAchieved(list(A, B), list(A, B)));
    }

    @Test
    public void restorePartiallyApplied() {
        // 只写进去一条 → 没达成
        assertFalse(DebugController.a11yWriteAchieved(list(A, B), list(A)));
    }

    @Test
    public void restoreDroppedByRom() {
        assertFalse(DebugController.a11yWriteAchieved(list(A, B), Collections.emptyList()));
    }

    @Test
    public void restoreKeepsExtraEntries() {
        // 回读里多出别的第三方条目（用户期间新装了服务）→ 目标条目都在，仍算达成
        assertTrue(DebugController.a11yWriteAchieved(list(A), list(A, B)));
    }

    @Test
    public void nullActualCountsAsEmpty() {
        assertTrue(DebugController.a11yWriteAchieved(
                Collections.emptyList(), null));
        assertFalse(DebugController.a11yWriteAchieved(list(A), null));
    }

    // —— 回读可不可用（能否作为判定依据）——

    @Test
    public void emptyReadbackUsableForClosePath() {
        // 关闭路径：空回读也是有效答案（没有第三方条目 = 已关掉）
        assertTrue(DebugController.a11yReadbackUsable(Collections.emptyList(), true));
    }

    @Test
    public void emptyReadbackNotUsableForRestorePath() {
        // 恢复路径：空回读分不清「被丢弃」与「ROM 脱敏」，不作失败证据
        assertFalse(DebugController.a11yReadbackUsable(list(A), true));
        assertTrue(DebugController.a11yReadbackUsable(list(A), false));
    }
}
