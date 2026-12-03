package com.example.motibank.util

import android.app.ActivityManager
import android.content.Context

object Memory {

    /** 整机物理内存（MB） */
    fun totalRamMb(): Long {
        return try {
            val lines = java.io.File("/proc/meminfo").readLines()
            val line = lines.firstOrNull { it.startsWith("MemTotal:") } ?: return 0L
            val kb = line.filter { it.isDigit() }.toLongOrNull() ?: return 0L
            kb / 1024
        } catch (e: Exception) {
            0L
        }
    }

    /** 当前可用内存（MB） */
    fun availRamMb(context: Context): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem / (1024 * 1024)
    }

    /** 按内存给推荐档位，只是建议，不阻塞 */
    fun recommendModel(): String {
        val total = totalRamMb()
        return when {
            total >= 11_000 -> "Qwen3.5-4B（Q4_K_M ≈2.8GB）"
            total >= 7_000  -> "Qwen3.5-2B（Q4 ≈1.3GB）"
            total >= 4_000  -> "MNN-Pocket-0.3B（Q4_1 ≈192MB）"
            else -> "内存偏低，建议 0.3B"
        }
    }
}
