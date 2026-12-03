package net.vulkanmod.visuals.fsr;

import net.vulkanmod.visuals.framegen.PauseRules;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 2026-12-03: FSR frame generation holds off while the game alone reaches the refresh rate, and comes back below it. */
class FsrAutoOffTest {
    /** 240 Hz. */
    private static final long REFRESH = 1_000_000_000L / 240;
    private static final long WINDOW = FsrAutoOff.Decider.WINDOW_NS;

    /** Feeds frames of cost costNs, one every stepNs, for durationNs from startNs; returns the time after the last. */
    private static long run(FsrAutoOff.Decider d, long startNs, long durationNs, long stepNs, long costNs) {
        long t = startNs;
        for (long end = startNs + durationNs; t < end; t += stepNs) d.frame(t, costNs, REFRESH);
        return t;
    }

    /** Feeds frames of cost costNs, one every stepNs from startNs, until generation is held off; returns the time of the next frame. */
    private static long untilHeld(FsrAutoOff.Decider d, long startNs, long stepNs, long costNs) {
        long t = startNs;
        while (!d.frame(t, costNs, REFRESH)) {
            t += stepNs;
            assertTrue(t - startNs < 120_000_000_000L, "held off within two minutes");
        }
        return t + stepNs;
    }

    @Test void heldOffAfterTwoSecondsOfFramesWellUnderTheRefresh() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        //fg-up-lag-1, both on: 8.33 ms frames capped, 2.8 ms of GPU work each (313 fps alone)
        long t = run(d, 0, 1_900_000_000L, 8_333_333L, 2_800_000L);
        assertFalse(d.holding(), "not before four windows");
        run(d, t, 700_000_000L, 8_333_333L, 2_800_000L);
        assertTrue(d.holding());
        assertEquals(357, d.fps());
    }

    @Test void staysOnBelowTheRefresh() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        //fg-up-lag-1, generation alone at native size: 4.8 ms of GPU work (about 208 fps)
        run(d, 0, 10_000_000_000L, 8_333_333L, 4_800_000L);
        assertFalse(d.holding());
        //just under 1.05x the refresh rate (4.0 ms > 0.95 x 4.17 ms) is not enough either
        run(d, 10_000_000_000L, 10_000_000_000L, 8_333_333L, 4_000_000L);
        assertFalse(d.holding());
    }

    @Test void backOnAfterASecondBelowTheRefreshAndNotBefore() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        long t = run(d, 0, 3_000_000_000L, 8_333_333L, 2_800_000L);
        assertTrue(d.holding());
        //held off: real frames uncapped; a frame time between the two thresholds keeps it off
        t = run(d, t, 5_000_000_000L, 4_500_000L, 4_500_000L);
        assertTrue(d.holding(), "4.5 ms (222 fps) is within the gap");
        //5.5 ms (182 fps): the first window settles nothing, the next two in a row bring it back
        t = run(d, t, WINDOW + 1_000_000L, 5_500_000L, 5_500_000L);
        assertTrue(d.holding());
        run(d, t, 2 * WINDOW + 20_000_000L, 5_500_000L, 5_500_000L);
        assertFalse(d.holding());
    }

    @Test void theWindowAfterASwitchIsNotJudged() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        long t = untilHeld(d, 0, 8_333_333L, 2_800_000L);
        //the switch's own stall (FSR's presents drained) falls in the first window and makes it slow...
        d.frame(t, 200_000_000L, REFRESH);
        t = run(d, t + 200_000_000L, WINDOW - 200_000_000L + 3_000_000L, 3_000_000L, 3_000_000L);
        assertTrue(d.fps() < 1e9 / (FsrAutoOff.Decider.ON_ABOVE * REFRESH), "the settling window was slow: " + d.fps() + " fps");
        //...and one slow window after it is not two in a row
        run(d, t, WINDOW + 10_000_000L, 5_500_000L, 5_500_000L);
        assertTrue(d.holding());
    }

    @Test void anInterruptionStartsTheRunOver() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        long t = run(d, 0, 1_600_000_000L, 8_333_333L, 2_800_000L);
        d.interrupt();//a screen opened
        t = run(d, t, 1_600_000_000L, 8_333_333L, 2_800_000L);
        assertFalse(d.holding(), "three windows, a pause, three windows");
        run(d, t, 1_000_000_000L, 8_333_333L, 2_800_000L);
        assertTrue(d.holding());
    }

    @Test void releaseTurnsItOnAtOnce() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        run(d, 0, 3_000_000_000L, 8_333_333L, 2_800_000L);
        assertTrue(d.holding());
        d.release();
        assertFalse(d.holding());
        assertEquals(FsrAutoOff.Decider.OFF_WINDOWS, d.offWindows());
    }

    @Test void aShortHoldMakesTheNextOneWaitLonger() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        //an edge scene: held off on the estimate, but uncapped frames come out at 5.5 ms
        long first = untilHeld(d, 0, 8_333_333L, 3_500_000L);
        long t = run(d, first, 2_000_000_000L, 5_500_000L, 5_500_000L);
        assertFalse(d.holding());
        assertEquals(2 * FsrAutoOff.Decider.OFF_WINDOWS, d.offWindows());
        //generation on again: the next hold needs eight windows, twice the first one's four
        long second = untilHeld(d, t, 8_333_333L, 3_500_000L) - t;
        assertTrue(first > 2_000_000_000L && first < 2_200_000_000L, "first hold after " + first);
        assertTrue(second > 4_000_000_000L && second < 4_800_000_000L, "second hold after " + second);
    }

    @Test void aLongHoldResetsTheWait() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        long t = untilHeld(d, 0, 8_333_333L, 3_500_000L);
        t = run(d, t, 2_000_000_000L, 5_500_000L, 5_500_000L);
        assertEquals(2 * FsrAutoOff.Decider.OFF_WINDOWS, d.offWindows());
        t = untilHeld(d, t, 8_333_333L, 3_500_000L);
        t = run(d, t, 30_000_000_000L, 3_000_000L, 3_000_000L);
        assertTrue(d.holding());
        run(d, t, 2_000_000_000L, 5_500_000L, 5_500_000L);
        assertFalse(d.holding());
        assertEquals(FsrAutoOff.Decider.OFF_WINDOWS, d.offWindows());
    }

    @Test void theWaitNeverGrowsPastItsLimit() {
        FsrAutoOff.Decider d = new FsrAutoOff.Decider();
        long t = 0;
        for (int i = 0; i < 8; i++) {
            t = untilHeld(d, t, 8_333_333L, 3_500_000L);
            t = run(d, t, 2_000_000_000L, 5_500_000L, 5_500_000L);
            assertFalse(d.holding(), "short hold " + i);
        }
        assertEquals(FsrAutoOff.Decider.MAX_OFF_WINDOWS, d.offWindows());
    }

    @Test void theCaptureNamesTheHoldAsTheFramesPauseReason() {
        FsrAutoOff.release();
        assertNull(FsrAutoOff.reason(null));
        assertEquals(PauseRules.SCREEN, FsrAutoOff.reason(PauseRules.SCREEN));
    }
}
