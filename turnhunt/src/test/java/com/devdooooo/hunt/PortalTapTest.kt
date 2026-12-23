package com.devdooooo.hunt

import org.junit.Assert.*
import org.junit.Test

class PortalTapTest {
    @Test fun wideSpotTapsAtOnceNarrowSpotIsCheckedTwice() {
        assertTrue(portalTapNow(45f, 0.8f, false))
        assertFalse(portalTapNow(18f, 0.8f, false)); assertTrue(portalTapNow(18f, 0.8f, true))
        assertFalse(portalTapNow(45f, 0.3f, false))
    }
}
