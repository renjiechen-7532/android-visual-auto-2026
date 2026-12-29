package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test

class DesktopFramePolicyTest {
    @Test fun noProofOrNoFrame() {
        assertFalse(DesktopFramePolicy.ready(100, 0, 0))
        assertFalse(DesktopFramePolicy.ready(0, 10, 0))
    }
    @Test fun rejectsFrameFromBeforeFocusOrSameTick() {
        assertFalse(DesktopFramePolicy.ready(90, 100, 0))
        assertFalse(DesktopFramePolicy.ready(100, 100, 0))
    }
    @Test fun onlyNewFramesAreRecognized() {
        assertTrue(DesktopFramePolicy.ready(101, 100, 0))
        assertFalse(DesktopFramePolicy.ready(101, 100, 101))
        assertTrue(DesktopFramePolicy.ready(102, 100, 101))
    }
}
