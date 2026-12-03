package net.vulkanmod.visuals.fsr;

import net.vulkanmod.visuals.VisualsLog;
import net.vulkanmod.visuals.framegen.PauseRules;
import net.vulkanmod.visuals.vk.VkFrameSpan;

import java.util.List;

/**
 * 2026-12-03 (the user's choice, after "FSR frame generation on top of FSR upscaling lags more than upscaling alone"): FSR frame
 * generation holds off while the game already reaches the monitor's refresh rate on its own. Generation caps the real frames at half
 * the refresh rate (GeneratorFrameCap) and shows each real frame after a generated one, so a game that renders more frames than the
 * monitor shows only gains latency from it: FSR upscaling's 313 real fps became 120 with generation on the 240 Hz monitor
 * (fg-up-lag-1).
 *
 * <p>Each frame that would generate (FSR's capture found no other pause reason) is weighed by what it would take without generation:
 * the render thread's time from the end of the last frame's cap to the end of this frame (the cap's wait left out), or its GPU time
 * (VkFrameSpan), whichever is longer. {@link Decider} averages these over half-second windows and holds generation off after
 * {@link Decider#OFF_WINDOWS} windows in a row at or below {@link Decider#OFF_AT} of the refresh interval; it comes back after
 * {@link Decider#ON_WINDOWS} windows above {@link Decider#ON_ABOVE}. While held off FSR's swapchain stays and the capture still runs
 * (FSR's history goes on), the frames' pause reason is {@link PauseRules#REFRESH}, and GeneratorFrameCap lifts its cap. Each switch off
 * waits for FSR's presents (FsrSwapchain.quiescePresents).
 *
 * <p>Never held off: with the refresh rate unknown, a frame limit below the refresh rate (generation shows more frames than the limit
 * lets the game make), or no GPU timestamps. Render thread.
 */
public final class FsrAutoOff {
    /** A frame whose work took longer than this is a stall (a minimised window, a world joining), not the game's pace: not weighed. */
    static final long STALL_NS = 250_000_000L;

    private static final Decider DECIDER = new Decider();
    /** The capture of the frame being ended found no other pause reason. */
    private static boolean weighable;
    /** When the cap of the last frame ended (System.nanoTime), 0 before the first frame. */
    private static long workStartNs;
    private static int refresh;

    private FsrAutoOff() {
    }

    /**
     * FsrCapture, on each frame it captures: the pause reason the other rules give (FrameGen.pauseReason, null when none); returns the
     * frame's pause reason, {@link PauseRules#REFRESH} instead of none while generation is held off.
     */
    static String reason(String other) {
        weighable = other == null;
        return other != null ? other : DECIDER.holding() ? PauseRules.REFRESH : null;
    }

    /**
     * GeneratorFrameCap, at the end of each frame while FSR's swapchain is live, before its cap: weighs the frame and returns whether
     * generation is held off (the cap is then lifted). allowed: the refresh rate is known and the frame limit is not below it.
     */
    public static boolean frameEnded(long nowNs, int refreshHz, boolean allowed) {
        boolean weigh = weighable;
        weighable = false;
        long work = workStartNs == 0L ? -1L : nowNs - workStartNs;
        refresh = refreshHz;
        if (!allowed) {
            if (DECIDER.holding()) VisualsLog.info("Visuals FSR: frame generation back on: the frame limit is below the refresh rate");
            DECIDER.release();
            return false;
        }
        long gpu = VkFrameSpan.lastNs();
        if (!weigh || work <= 0L || work > STALL_NS || gpu < 0L) {
            DECIDER.interrupt();
            return DECIDER.holding();
        }
        boolean was = DECIDER.holding();
        boolean held = DECIDER.frame(nowNs, Math.max(work, gpu), 1_000_000_000L / refreshHz);
        if (held != was) {
            VisualsLog.info(held
                    ? "Visuals FSR: frame generation holds off: the game alone makes about " + DECIDER.fps() + " fps, the monitor shows " + refreshHz
                    : "Visuals FSR: frame generation back on: the game alone makes about " + DECIDER.fps() + " fps, below the monitor's " + refreshHz + " Hz");
        }
        return held;
    }

    /** GeneratorFrameCap, after its cap (or none): the next frame's work starts. */
    public static void workStarts(long nowNs) {
        workStartNs = nowNs;
    }

    /** FsrCapture.setLive(false): FSR's swapchain went; generation starts over on, weighed from scratch. */
    static void release() {
        DECIDER.release();
        weighable = false;
        workStartNs = 0L;
    }

    /** F3 while FSR's swapchain is live: whether generation runs or is held off, and the frame rate the game makes alone. */
    public static void addDebugInfo(List<String> lines) {
        if (!FsrSwapchain.live()) return;
        int fps = DECIDER.fps();
        lines.add("FSR frame generation: " + (DECIDER.holding() ? "held off (the game reaches the refresh rate)" : "on")
                + (fps > 0 ? ", the game alone ~" + fps + " fps" : "") + (refresh > 0 ? ", monitor " + refresh + " Hz" : ""));
    }

    /**
     * Whether generation is held off, from the frames' costs (pure; package-private for tests). Half-second windows are averaged; the
     * first window after a switch is not judged (it holds the switch itself). A hold that ends within {@link #SHORT_HOLD} judged
     * windows doubles the windows the next one needs (up to {@link #MAX_OFF_WINDOWS}), so a scene whose game alone sits at the edge
     * switches rarely; a hold that lasts resets it.
     */
    static final class Decider {
        static final long WINDOW_NS = 500_000_000L;
        /** Held off when the game alone takes at most this much of the refresh interval (makes at least 1.05x the refresh rate). */
        static final double OFF_AT = 0.95;
        /** Back on when a frame without generation takes more than this much of the refresh interval (under 0.87x the refresh rate). */
        static final double ON_ABOVE = 1.15;
        static final int OFF_WINDOWS = 4, ON_WINDOWS = 2, SHORT_HOLD = 20, MAX_OFF_WINDOWS = 120;

        private long windowStartNs = -1L, sumNs;
        private int count, run, heldWindows;
        private int offWindows = OFF_WINDOWS;
        private boolean holding, settle;
        private long lastMeanNs = -1L;

        boolean holding() {
            return holding;
        }

        /** The windows in a row the next hold needs. */
        int offWindows() {
            return offWindows;
        }

        /** The frame rate of the last judged window's mean cost, 0 before one. */
        int fps() {
            return lastMeanNs > 0L ? (int) Math.round(1e9 / lastMeanNs) : 0;
        }

        /** A weighed frame: when it ended, its cost and the refresh interval, in nanoseconds. Returns whether generation is held off. */
        boolean frame(long nowNs, long costNs, long refreshNs) {
            if (windowStartNs < 0L) {
                windowStartNs = nowNs;
                sumNs = 0L;
                count = 0;
            }
            sumNs += costNs;
            count++;
            if (nowNs - windowStartNs < WINDOW_NS) return holding;
            long mean = sumNs / count;
            lastMeanNs = mean;
            windowStartNs = -1L;
            if (settle) {
                settle = false;
                return holding;
            }
            if (holding) heldWindows++;
            boolean toward = holding ? mean > ON_ABOVE * refreshNs : mean <= OFF_AT * refreshNs;
            run = toward ? run + 1 : 0;
            if (run < (holding ? ON_WINDOWS : offWindows)) return holding;
            if (holding) offWindows = heldWindows < SHORT_HOLD ? Math.min(offWindows * 2, MAX_OFF_WINDOWS) : OFF_WINDOWS;
            holding = !holding;
            heldWindows = 0;
            run = 0;
            settle = true;
            return holding;
        }

        /** A frame that is not weighed (another pause reason, a stall, its cost unknown): the window and the run start over. */
        void interrupt() {
            windowStartNs = -1L;
            run = 0;
        }

        /** Generation may not be held off now, or FSR's swapchain went: on at once, and the next hold needs the usual windows. */
        void release() {
            interrupt();
            holding = false;
            settle = false;
            heldWindows = 0;
            offWindows = OFF_WINDOWS;
        }
    }
}
