package com.example.visualautomation

internal object DesktopFramePolicy {
    fun ready(stamp: Long, epoch: Long, previous: Long): Boolean =
        epoch > 0 && stamp > epoch && stamp > previous
}
