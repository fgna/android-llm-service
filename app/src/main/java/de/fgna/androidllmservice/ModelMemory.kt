package de.fgna.androidllmservice

import android.app.ActivityManager
import android.content.Context

/** Bytes of RAM; [free] includes what Android can reclaim from background apps. */
internal data class DeviceMemory(val free: Long, val total: Long)

internal enum class MemoryFit { OK, TIGHT, TOO_LARGE }

internal fun deviceMemory(context: Context): DeviceMemory {
    val info = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
    return DeviceMemory(info.availMem, info.totalMem)
}

/**
 * Compares a model file with the RAM of the phone. The file size is only an estimate: parts of a model
 * can stay on disk, so a model above the free RAM is a warning. One above the whole RAM cannot work.
 */
internal fun memoryFit(modelBytes: Long?, memory: DeviceMemory, releasedBytes: Long = 0): MemoryFit = when {
    modelBytes == null || memory.total <= 0 -> MemoryFit.OK
    modelBytes > memory.total -> MemoryFit.TOO_LARGE
    modelBytes > memory.free + releasedBytes -> MemoryFit.TIGHT
    else -> MemoryFit.OK
}
