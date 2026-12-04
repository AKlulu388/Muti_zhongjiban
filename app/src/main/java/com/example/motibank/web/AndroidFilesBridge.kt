package com.example.motibank.web

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Base64
import android.webkit.JavascriptInterface
import java.io.File

/**
 * 对应 index.html 里的 window.AndroidFiles：
 * 把题库/学习记录/试卷/图片落到「下载/moti」，卸载重装后能读回来。
 *
 * 约定：
 *  - 所有路径都只能是「下载/moti」内的相对路径，禁止 .. 与绝对路径；
 *  - 写入先写 .tmp 再 rename，避免断电/崩溃写出半个 data.json。
 */
class AndroidFilesBridge(private val ctx: Activity) {

    companion object {
        const val REQ_STORAGE = 1003
        private const val SUB = "moti"
    }

    @Suppress("DEPRECATION")
    private fun baseDir(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), SUB)

    /** 相对路径 → 文件；越界或非法返回 null */
    private fun resolve(rel: String, mkParent: Boolean): File? {
        val clean = rel.replace('\\', '/').trim().trimStart('/')
        if (clean.isEmpty()) return null
        val parts = clean.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        val root = baseDir()
        val f = File(root, clean)
        if (!f.absolutePath.startsWith(root.absolutePath + File.separator)) return null
        if (mkParent) {
            val p = f.parentFile
            if (p != null && !p.exists()) p.mkdirs()
        }
        return f
    }

    private fun writeBytes(rel: String, data: ByteArray): Boolean {
        val f = resolve(rel, true) ?: return false
        return try {
            val tmp = File(f.absolutePath + ".tmp")
            tmp.outputStream().use { it.write(data) }
            if (f.exists()) f.delete()
            tmp.renameTo(f)
        } catch (e: Throwable) {
            false
        }
    }

    private fun readBytes(rel: String): ByteArray? {
        val f = resolve(rel, false) ?: return null
        return try {
            if (!f.exists() || !f.isFile) null else f.readBytes()
        } catch (e: Throwable) {
            null
        }
    }

    /** 「下载/moti」的绝对路径，WebView 里拼 file:// 用 */
    @JavascriptInterface
    fun getBasePath(): String = try {
        baseDir().absolutePath
    } catch (e: Throwable) {
        ""
    }

    @JavascriptInterface
    fun hasAllFiles(): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    } catch (e: Throwable) {
        false
    }

    @JavascriptInterface
    fun requestAllFiles() {
        ctx.runOnUiThread {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    ctx.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${ctx.packageName}")
                        )
                    )
                } else {
                    ctx.requestPermissions(
                        arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE
                    )
                }
            } catch (e: Exception) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    @JavascriptInterface
    fun writeFile(rel: String, text: String): Boolean =
        writeBytes(rel, text.toByteArray(Charsets.UTF_8))

    @JavascriptInterface
    fun readFile(rel: String): String? =
        try {
            readBytes(rel)?.toString(Charsets.UTF_8)
        } catch (e: Throwable) {
            null
        }


    /* ---------- 备份加密（口令派生密钥，AES-GCM） ---------- */

    @JavascriptInterface
    fun encText(pwd: String, plain: String): String? =
        com.example.motibank.util.Mtx.encrypt(pwd, plain)

    @JavascriptInterface
    fun decText(pwd: String, cipher: String): String? =
        com.example.motibank.util.Mtx.decrypt(pwd, cipher)

    @JavascriptInterface
    fun deleteFile(rel: String): Boolean = try {
        val f = resolve(rel, false) ?: return false
        !f.exists() || f.delete()
    } catch (e: Throwable) {
        false
    }

    @JavascriptInterface
    fun writeFileB64(rel: String, b64: String): Boolean =
        try {
            writeBytes(rel, Base64.decode(b64, Base64.DEFAULT))
        } catch (e: Throwable) {
            false
        }

    @JavascriptInterface
    fun readFileB64(rel: String): String? =
        try {
            readBytes(rel)?.let { Base64.encodeToString(it, Base64.NO_WRAP) }
        } catch (e: Throwable) {
            null
        }

    /** 给图片仓库用：返回相对路径的 JSON 数组（不含 data.json / 临时文件） */
    @JavascriptInterface
    fun listFiles(dir: String): String {
        val root = baseDir()
        val start = if (dir.isBlank()) root else (resolve(dir, false) ?: return "[]")
        val out = ArrayList<String>()
        if (!start.exists()) return "[]"

        fun walk(f: File, depth: Int) {
            if (depth > 3 || out.size > 2000) return
            val list = f.listFiles() ?: return
            for (c in list) {
                if (c.isDirectory) {
                    walk(c, depth + 1)
                } else {
                    val name = c.name
                    if (name.endsWith(".tmp") || name == "data.json") continue
                    val rel = c.absolutePath.substring(root.absolutePath.length + 1)
                    out.add(rel)
                }
            }
        }
        try {
            walk(start, 0)
        } catch (e: Throwable) {
            return "[]"
        }
        return out.joinToString(prefix = "[", postfix = "]", separator = ",") {
            "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }
    }
}
