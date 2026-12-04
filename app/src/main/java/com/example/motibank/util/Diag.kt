package com.example.motibank.util

import android.content.Context
import android.os.Build
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 落盘诊断日志：每次写都立刻 close，保证原生崩溃（SIGSEGV/abort）时
 * 崩溃前那几行已经在磁盘上，下次启动还能读出来发给我。
 */
object Diag {

    private const val TAG = "MotibankDiag"
    private var runFile: File? = null
    private var nativeFile: File? = null
    private var crashFile: File? = null
    private var stageFile: File? = null
    private val lock = Any()

    fun init(ctx: Context) {
        val dir = File(ctx.filesDir, "diag").apply { mkdirs() }
        runFile = File(dir, "run.log")
        nativeFile = File(dir, "native.log")
        crashFile = File(dir, "last_crash.txt")
        stageFile = File(dir, "native.stage")
        line("BOOT", "${Build.MANUFACTURER} ${Build.MODEL} SDK${Build.VERSION.SDK_INT} " +
                "ABI=${Build.SUPPORTED_ABIS.joinToString()} 堆上限=${Runtime.getRuntime().maxMemory() / 1048576}MB " +
                "构建=20261204-v51")
    }

    fun nativeLogPath(): String = nativeFile?.absolutePath ?: ""

    fun line(tag: String, msg: String) {
        val ts = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val s = "$ts [$tag] $msg\n"
        Log.i(TAG, s.trim())
        val f = runFile ?: return
        synchronized(lock) {
            try {
                f.appendText(s)
                if (f.length() > 2 * 1024 * 1024) {
                    val old = File(f.parentFile, "run.old.log")
                    if (old.exists()) old.delete()
                    f.renameTo(old)
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** 记录一次崩溃；崩溃标记会留存到下次启动被读到 */
    fun crash(t: Throwable) {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        val text = "崩溃时间：${Date()}\n${sw}"
        line("CRASH", text.take(3000))
        try {
            crashFile?.writeText(text)
        } catch (_: Throwable) {
        }
    }

    fun readLastCrash(): String = try {
        crashFile?.takeIf { it.exists() }?.readText().orEmpty()
    } catch (_: Throwable) {
        ""
    }

    fun clearLastCrash() {
        try {
            crashFile?.delete()
        } catch (_: Throwable) {
        }
    }

    private fun tail(f: File?, lines: Int): String = try {
        if (f == null || !f.exists()) "" else f.readLines().takeLast(lines).joinToString("\n")
    } catch (_: Throwable) {
        ""
    }

    fun exportText(): String {
        val sb = StringBuilder()
        sb.appendLine("=== 母题库 诊断日志 ===")
        sb.appendLine("${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()} / 堆上限 ${Runtime.getRuntime().maxMemory() / 1048576}MB")
        val crashed = readLastCrash()
        if (crashed.isNotBlank()) {
            sb.appendLine("\n=== 上次崩溃 ===")
            sb.appendLine(crashed)
        }
        sb.appendLine("\n=== 应用日志（最近 400 行）===")
        sb.appendLine(tail(runFile, 800))
        sb.appendLine("\n=== 原生最后阶段 ===")
        sb.appendLine(try { stageFile?.takeIf { it.exists() }?.readText().orEmpty() } catch (_: Throwable) { "" })
        sb.appendLine("\n=== 原生日志（最近 300 行）===")
        sb.appendLine(tail(nativeFile, 400))
        return sb.toString()
    }
}
