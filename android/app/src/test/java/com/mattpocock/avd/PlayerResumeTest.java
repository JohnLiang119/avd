package com.mattpocock.avd;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PlayerResumeTest {
    @Test
    public void keepsMiddlePosition() {
        assertEquals(60_000, PlayerResume.positionToSave(60_000, 600_000));
        assertEquals(60_000, PlayerResume.positionToSave(60_000, -1));
    }

    @Test
    public void restartsNearTheEdges() {
        assertEquals(0, PlayerResume.positionToSave(5_000, 600_000));
        assertEquals(0, PlayerResume.positionToSave(595_000, 600_000));
    }
}
