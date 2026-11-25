package com.elleng.adbswitch;

/**
 * 入口 Intent 的分发规则（Material / MIUIX 两套主题共用）。
 *
 * 入口可能来自桌面快捷方式、通知栏、磁贴。这几种入口在 Activity 已存在时走
 * {@code onNewIntent}（不重建、不重新初始化），若只是把 Intent 缓存下来等人来消费，
 * 这次入口就永远不会被处理 —— 自动联动不执行、用户点了没反应。
 *
 * 只有「首帧状态还没准备好」（刚组合完、监听尚未注册）时才先缓存，
 * 等初始化完成后消费。
 */
public final class EntryRouter {

    private EntryRouter() {
    }

    /** 入口的处理时机 */
    public enum Dispatch {
        /** 状态已就绪：当场处理 */
        HANDLE_NOW,
        /** 状态未就绪：先缓存，待初始化完成后消费 */
        CACHE
    }

    /**
     * @param stateReady 首帧状态是否已就绪
     */
    public static Dispatch dispatch(boolean stateReady) {
        return stateReady ? Dispatch.HANDLE_NOW : Dispatch.CACHE;
    }

    /**
     * 冷启动 / 重建后的待处理入口。
     *
     * 冷启动：待处理入口就是启动 Intent。
     * 重建（旋转 / 日夜切换）：只恢复「尚未消费」的那一个 —— 此时 {@code getIntent()}
     * 仍是当初的启动 Intent，直接重放等于把一次已经执行过的联动再执行一遍
     * （过时动作在重建后突然发生）。
     *
     * @param launchIntent 启动 Intent
     * @param savedPending 重建时恢复出来的待处理入口（已消费的为 null）
     * @param hasSavedState 是否处于重建（savedInstanceState != null）
     */
    public static <T> T pendingEntry(T launchIntent, T savedPending, boolean hasSavedState) {
        return hasSavedState ? savedPending : launchIntent;
    }
}
