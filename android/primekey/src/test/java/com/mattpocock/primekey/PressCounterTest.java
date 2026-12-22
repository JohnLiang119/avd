package com.mattpocock.primekey;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PressCounterTest {

    @Test
    public void singlePressFiresAfterTimeout() {
        PressCounter c = new PressCounter();
        assertEquals(PressCounter.WAIT, c.onRelease());
        assertEquals(PressCounter.SINGLE, c.onTimeout());
        assertEquals(PressCounter.NONE, c.onTimeout()); // 已判定過，不會再觸發
    }

    @Test
    public void secondPressWithinWaitIsDouble() {
        PressCounter c = new PressCounter();
        assertEquals(PressCounter.WAIT, c.onRelease());
        assertEquals(PressCounter.DOUBLE, c.onRelease());
        assertEquals(PressCounter.NONE, c.onTimeout()); // 被取消的計時即使跑到也不會變成單按
    }

    @Test
    public void thirdPressStartsNewRound() {
        PressCounter c = new PressCounter();
        c.onRelease();
        assertEquals(PressCounter.DOUBLE, c.onRelease());
        assertEquals(PressCounter.WAIT, c.onRelease()); // 雙按後的第三下是新一輪的第一下
        assertEquals(PressCounter.SINGLE, c.onTimeout());
    }

    @Test
    public void fiveQuickPressesAreDoubleDoubleSingle() {
        PressCounter c = new PressCounter();
        int doubles = 0;
        int singles = 0;
        for (int i = 0; i < 5; i++) {
            if (c.onRelease() == PressCounter.DOUBLE) doubles++;
        }
        if (c.onTimeout() == PressCounter.SINGLE) singles++;
        assertEquals(2, doubles);
        assertEquals(1, singles);
    }

    @Test
    public void resetDropsPendingPress() {
        PressCounter c = new PressCounter();
        c.onRelease();
        c.reset();
        assertEquals(PressCounter.NONE, c.onTimeout());
        assertEquals(PressCounter.WAIT, c.onRelease());
    }

    @Test
    public void waitTimeIs300ms() {
        assertEquals(300, PrimeKeyService.DOUBLE_PRESS_MS);
        assertEquals(191, PrimeKeyService.KEYCODE_PRIME);
    }
}
