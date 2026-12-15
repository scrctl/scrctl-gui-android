package org.scrctl.android.gui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpiceViewerDocumentTest {
    @Test fun opaqueDocumentIdsUseTheRealNameAndDoNotOverrideTheExtension() {
        assertTrue(isSpiceViewerDocument("pve-spice (1).vv", "123"))
        assertTrue(isSpiceViewerDocument("PVE.VV", "123"))
        assertTrue(isSpiceViewerDocument(null, "desktop.vv"))
        assertFalse(isSpiceViewerDocument("desktop.vv.txt", "desktop.vv"))
        assertFalse(isSpiceViewerDocument(null, "123"))
        assertFalse(isSpiceViewerDocument(".vv", null))
    }
}
