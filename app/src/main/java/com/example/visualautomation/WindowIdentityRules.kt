package com.example.visualautomation

internal data class WindowRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun valid() = right > left && bottom > top
    fun contains(b: WindowRect) = valid() && b.valid() && left <= b.left && top <= b.top && right >= b.right && bottom >= b.bottom
    fun intersects(b: WindowRect) = valid() && b.valid() && left < b.right && b.left < right && top < b.bottom && b.top < bottom
}
internal data class WindowMetadata(val id: Int, val layer: Int, val isApplication: Boolean,
    val focused: Boolean, val active: Boolean, val pkg: String?, val regions: List<WindowRect>)
internal data class WindowProof(val id: Int, val pkg: String, val regions: List<WindowRect>,
    val higherRegions: List<WindowRect>) {
    fun allows(area: WindowRect) = regions.any { it.contains(area) } && higherRegions.none { it.intersects(area) }
}
internal data class WindowCheck(val proof: WindowProof?, val reason: String)

internal object WindowIdentityRules {
    fun verify(expected: String, windows: List<WindowMetadata>): WindowCheck {
        fun reject(reason: String) = WindowCheck(null, reason)
        val target = windows.filter { it.focused }.singleOrNull() ?: return reject("未取得唯一焦点窗口")
        if (!target.isApplication || target.pkg != expected) return reject("焦点窗口不是所选应用（或身份未知）")
        if (windows.any { it.id != target.id && it.isApplication && it.active }) return reject("存在其他活动应用窗口")
        if (target.regions.isEmpty() || target.regions.any { !it.valid() }) return reject("目标窗口区域未知")
        val higher = windows.filter { it.id != target.id && it.layer >= target.layer }
        if (higher.any { it.regions.isEmpty() || it.regions.any { r -> !r.valid() } }) return reject("上层窗口区域未知")
        val sort = compareBy<WindowRect>({ it.left }, { it.top }, { it.right }, { it.bottom })
        return WindowCheck(WindowProof(target.id, expected, target.regions.sortedWith(sort),
            higher.flatMap { it.regions }.sortedWith(sort)), "已核验焦点应用及上层窗口区域")
    }
}
