package com.example.visualautomation

import org.junit.Assert.*
import org.junit.Test

class DesktopNameRulesTest {
    @Test fun exactUniqueTextOnly() {
        assertEquals(1, DesktopNameRules.uniqueIndex("示例工具", listOf("系统时间", "示例工具", "示例工具箱")))
        assertNull(DesktopNameRules.uniqueIndex("示例工具", listOf("示例工具箱")))
        assertNull(DesktopNameRules.uniqueIndex("示例工具", listOf("示例工具", "示例工具")))
        assertNull(DesktopNameRules.uniqueIndex("示例工具", listOf("示例工具 其他")))
    }

    @Test fun normalizesWhitespaceAndLetterCaseNotPunctuation() {
        assertEquals(0, DesktopNameRules.uniqueIndex("Test App", listOf("test  app")))
        assertEquals(0, DesktopNameRules.uniqueIndex("示例工具", listOf("示例 工具")))
        assertNull(DesktopNameRules.uniqueIndex("示例工具", listOf("示例工具-")))
    }

    @Test fun rejectsBlankAndTooLongNames() {
        assertFalse(DesktopNameRules.valid("  "))
        assertFalse(DesktopNameRules.valid("x".repeat(41)))
        assertNull(DesktopNameRules.uniqueIndex("", listOf("")))
        assertTrue(DesktopNameRules.valid("应用 A"))
    }
}
