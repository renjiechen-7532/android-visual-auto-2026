package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test

class LauncherCompatibilityTest {
    private val sizes = listOf(720 to 1280, 1080 to 2400, 1440 to 3200,
        1536 to 2048, 2400 to 1080, 1800 to 1800)

    @Test fun launcherIdentityAndOverlayChecksAreVendorIndependent() {
        for (pkg in listOf("test.launcher.stock", "test.vendor.home", "test.custom.launcher"))
        for ((w,h) in sizes) {
            val home = WindowMetadata(10, 1, true, true, true, pkg,
                listOf(WindowRect(0,0,w,h)))
            val widget = WindowMetadata(11, 2, true, false, false, "test.search",
                listOf(WindowRect(0, h*3/4, w, h)))
            val label = WindowRect(w/3, h/3, w/2, h/2)
            val proof = WindowIdentityRules.verify(pkg, listOf(widget,home)).proof!!
            assertTrue(proof.allows(label))
            assertFalse(proof.allows(WindowRect(w/3,h*3/4,w/2,h)))
            assertFalse(proof.allows(WindowRect(w-2,1,w+1,3)))
            assertEquals(proof,WindowIdentityRules.verify(pkg,listOf(home,widget)).proof)
            assertNull(WindowIdentityRules.verify("test.other.home",listOf(home)).proof)
            assertNull(WindowIdentityRules.verify(pkg,listOf(home.copy(focused=false,active=false),
                widget.copy(focused=true,active=true))).proof)
        }
    }

    @Test fun changingTheDefaultLauncherInvalidatesOldIdentity() {
        val old = WindowMetadata(42,0,true,true,true,"test.home.a",listOf(WindowRect(0,0,100,200)))
        val replacement = old.copy(pkg="test.home.b")
        assertNull(WindowIdentityRules.verify("test.home.b",listOf(old)).proof)
        assertNotNull(WindowIdentityRules.verify("test.home.b",listOf(replacement)).proof)
    }
}
