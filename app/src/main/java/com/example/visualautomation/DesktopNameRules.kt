package com.example.visualautomation

/** Exact visible desktop label matching; duplicates and partial matches are not accepted. */
internal object DesktopNameRules {
    fun normalized(value: String): String = value.filterNot { it.isWhitespace() }.lowercase()
    fun valid(value: String): Boolean = normalized(value).length in 1..40
    fun uniqueIndex(appName: String, visibleLines: List<String>): Int? {
        val target = normalized(appName)
        if (!valid(target)) return null
        return visibleLines.indices.filter { normalized(visibleLines[it]) == target }.singleOrNull()
    }
}
