package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test

class WindowIdentityRulesTest {
    private val app = WindowMetadata(1, 0, true, true, true, "test.app",
        listOf(WindowRect(0, 0, 100, 200)))
    private val bar = WindowMetadata(2, 1, false, false, false, null,
        listOf(WindowRect(0, 0, 100, 20)))
    @Test fun nonFocusedBarDoesNotReplaceApplicationIdentity() {
        val proof = WindowIdentityRules.verify("test.app", listOf(app, bar)).proof!!
        assertTrue(proof.allows(WindowRect(80, 160, 81, 161)))
        assertFalse(proof.allows(WindowRect(10, 10, 11, 11)))
    }
    @Test fun focusedSystemWindowBlocks() {
        assertNull(WindowIdentityRules.verify("test.app", listOf(app.copy(focused=false), bar.copy(focused=true))).proof)
    }
    @Test fun otherAppAndMissingIdentityBlock() {
        assertNull(WindowIdentityRules.verify("test.app", listOf(app.copy(pkg="other"))).proof)
        assertNull(WindowIdentityRules.verify("test.app", listOf(app.copy(pkg=null))).proof)
        assertNull(WindowIdentityRules.verify("test.app", emptyList()).proof)
    }
    @Test fun unknownOverlayBlocksAndFullscreenOverlayBlocksAllPoints() {
        assertNull(WindowIdentityRules.verify("test.app", listOf(app, bar.copy(regions=emptyList()))).proof)
        val proof = WindowIdentityRules.verify("test.app", listOf(app, bar.copy(regions=app.regions))).proof!!
        assertFalse(proof.allows(WindowRect(80, 160, 81, 161)))
    }
    @Test fun swipeMustStayInVerifiedRegion() {
        val proof = WindowIdentityRules.verify("test.app", listOf(app, bar)).proof!!
        assertFalse(proof.allows(WindowRect(10, 10, 90, 170)))
        assertFalse(proof.allows(WindowRect(99, 170, 101, 171)))
    }
    @Test fun launcherWithSearchWidget() {
        val home = app.copy(pkg="com.miui.home")
        val search = bar.copy(isApplication=true, pkg="com.android.quicksearchbox")
        val proof = WindowIdentityRules.verify("com.miui.home", listOf(home,search)).proof!!
        assertTrue(proof.allows(WindowRect(20,80,21,81)))
        assertFalse(proof.allows(WindowRect(20,10,21,11)))
        assertNull(WindowIdentityRules.verify("com.miui.home", listOf(home.copy(focused=false),
            search.copy(focused=true, active=true))).proof)
    }
}
