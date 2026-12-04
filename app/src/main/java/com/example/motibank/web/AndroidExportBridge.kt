package com.example.motibank.web

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.print.PrintAttributes
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.io.File

/**
 * 私有存储 + 导出：
 *  - 私有目录：/data/data/<pkg>/files/store（data.json、bank_images、exports、secret.json）
 *  - 导出走系统「保存到」（SAF），不需要「所有文件访问」权限
 *  - PDF：把离线渲染好的 HTML 交给 WebView 的 PrintDocumentAdapter 排版成 A4 多页 PDF
 */
class AndroidExportBridge(
    private val act: Activity,
    private val host: WebView
) {

    companion object {
        const val REQ_EXPORT = 1002
    }

    private var pendingBytes: ByteArray? = null
    private var pendingName: String = ""
    private var busyPdf = false

    fun storeDir(): File = File(act.filesDir, "store").apply { runCatching { mkdirs() } }

    private fun exportsDir(): File = File(storeDir(), "exports").apply { runCatching { mkdirs() } }

    private fun jsStr(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", " ").replace("\r", " ") + "\""

    /** 统一回调网页：window.mbExportDone(ok, msg) */
    private fun cb(ok: Boolean, msg: String) {
        val js = "try{window.mbExportDone&&window.mbExportDone($ok," + jsStr(msg) + ");}catch(e){}"
        act.runOnUiThread {
            try {
                host.evaluateJavascript(js, null)
            } catch (_: Throwable) {
            }
        }
    }

    private fun safeName(raw: String): String {
        val base = raw.replace('\\', '/').substringAfterLast('/').trim()
        val clean = base.replace(Regex("[^0-9A-Za-z\\u4e00-\\u9fa5._\\-（）()]+"), "_")
        return if (clean.isBlank()) "export_${System.currentTimeMillis()}.pdf" else clean
    }

    /* ---------------- 全 App 日志入口（网页侧调用） ---------------- */

    @JavascriptInterface
    fun log(level: String, msg: String) {
        try {
            com.example.motibank.util.Diag.line("JS/" + level, msg.take(500))
        } catch (_: Throwable) {
        }
    }

    /* ---------------- 私有目录 / 密钥 ---------------- */

    @JavascriptInterface
    fun getStorePath(): String = storeDir().absolutePath

    /** 密钥（API Key / 激活信息）单独落私有文件，不进 data.json、不进公共目录 */
    @JavascriptInterface
    fun putSecret(json: String): Boolean = try {
        val f = File(storeDir(), "secret.json")
        val tmp = File(f.absolutePath + ".tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (f.exists()) f.delete()
        tmp.renameTo(f)
        runCatching { f.setReadable(false, false); f.setReadable(true, true) }
        true
    } catch (e: Throwable) {
        false
    }

    @JavascriptInterface
    fun getSecret(): String = try {
        val f = File(storeDir(), "secret.json")
        if (f.exists()) f.readText(Charsets.UTF_8) else ""
    } catch (e: Throwable) {
        ""
    }

    /** 私有目录里的 data.json（不需要任何权限，永远可用） */
    @JavascriptInterface
    fun putData(json: String): Boolean = try {
        val f = File(storeDir(), "data.json")
        val tmp = File(f.absolutePath + ".tmp")
        tmp.writeText(json, Charsets.UTF_8)
        if (f.exists()) f.delete()
        tmp.renameTo(f)
        true
    } catch (e: Throwable) {
        false
    }

    @JavascriptInterface
    fun getData(): String = try {
        val f = File(storeDir(), "data.json")
        if (f.exists()) f.readText(Charsets.UTF_8) else ""
    } catch (e: Throwable) {
        ""
    }

    /* ---------------- 私有目录里的图片/附件 ---------------- */

    private fun resolveInStore(rel: String, mk: Boolean): File? {
        val clean = rel.replace('\\', '/').trim().trimStart('/')
        if (clean.isEmpty()) return null
        val parts = clean.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        val root = storeDir()
        val f = File(root, clean)
        if (!f.absolutePath.startsWith(root.absolutePath + File.separator)) return null
        if (mk) f.parentFile?.let { if (!it.exists()) it.mkdirs() }
        return f
    }

    @JavascriptInterface
    fun putFileB64(rel: String, b64: String): Boolean = try {
        val f = resolveInStore(rel, true) ?: return false
        val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
        val tmp = File(f.absolutePath + ".tmp")
        tmp.writeBytes(bytes)
        if (f.exists()) f.delete()
        tmp.renameTo(f)
    } catch (e: Throwable) {
        false
    }

    @JavascriptInterface
    fun getFileB64(rel: String): String? = try {
        val f = resolveInStore(rel, false)
        if (f == null || !f.exists()) null
        else android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
    } catch (e: Throwable) {
        null
    }

    @JavascriptInterface
    fun listStore(dir: String): String {
        val root = storeDir()
        val start = if (dir.isBlank()) root else (resolveInStore(dir, false) ?: return "[]")
        val out = ArrayList<String>()
        if (!start.exists()) return "[]"

        fun walk(f: File, depth: Int) {
            if (depth > 3 || out.size > 2000) return
            val list = f.listFiles() ?: return
            for (c in list) {
                if (c.isDirectory) walk(c, depth + 1)
                else {
                    if (c.name.endsWith(".tmp") || c.name == "data.json" || c.name == "secret.json") continue
                    out.add(c.absolutePath.substring(root.absolutePath.length + 1))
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

    /* ---------------- 文本导出（JSON / 备份） ---------------- */

    @JavascriptInterface
    fun exportText(name: String, text: String) {
        val safe = safeName(if (name.contains(".")) name else "$name.json")
        act.runOnUiThread {
            try {
                File(exportsDir(), safe).writeText(text, Charsets.UTF_8)
                val mime = when {
                    safe.endsWith(".json") -> "application/json"
                    safe.endsWith(".md") || safe.endsWith(".txt") -> "text/plain"
                    else -> "application/octet-stream"
                }
                send(safe, mime, text.toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                cb(false, e.message ?: "写文件失败")
            }
        }
    }

    private fun send(name: String, mime: String, bytes: ByteArray) {
        pendingBytes = bytes
        pendingName = name
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, name)
        }
        try {
            act.startActivityForResult(i, REQ_EXPORT)
        } catch (e: Exception) {
            pendingBytes = null
            cb(false, "系统保存对话框打不开")
        }
    }

    /** MainActivity 转发 onActivityResult，返回 true 表示已消费 */
    fun handleResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_EXPORT) return false
        val bytes = pendingBytes
        val uri = data?.data
        pendingBytes = null
        if (resultCode != Activity.RESULT_OK || uri == null || bytes == null) {
            cb(false, "已取消（文件已留在 App 私有目录）")
            return true
        }
        return try {
            act.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
            cb(true, pendingName)
            true
        } catch (e: Exception) {
            cb(false, e.message ?: "写入失败")
            true
        }
    }

    /* ---------------- 分享（日志等长文本） ---------------- */

    @JavascriptInterface
    fun shareText(name: String, text: String) {
        act.runOnUiThread {
            val title = safeName(if (name.contains(".")) name else "$name.txt")
            try {
                // Android 10+ 直接落到 下载/moti-logs，用文件分享（微信/QQ 都收得住长文本）
                val uri = saveToDownloads(title, text)
                val send = Intent(Intent.ACTION_SEND)
                if (uri != null) {
                    send.type = "text/plain"
                    send.putExtra(Intent.EXTRA_STREAM, uri)
                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else {
                    send.type = "text/plain"
                    send.putExtra(Intent.EXTRA_TEXT, text)
                }
                send.putExtra(Intent.EXTRA_SUBJECT, "母题库诊断日志")
                act.startActivity(Intent.createChooser(send, "分享日志"))
            } catch (e: Exception) {
                cb(false, "分享失败：" + (e.message ?: ""))
            }
        }
    }

    private fun saveToDownloads(name: String, text: String): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        return try {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/moti-logs")
            }
            val uri = act.contentResolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            )
            if (uri == null) null else {
                act.contentResolver.openOutputStream(uri)?.use {
                    it.write(text.toByteArray(Charsets.UTF_8))
                }
                uri
            }
        } catch (e: Throwable) {
            null
        }
    }

    /* ---------------- PDF ---------------- */

    @JavascriptInterface
    fun exportPdf(name: String, html: String) {
        act.runOnUiThread {
            if (busyPdf) {
                cb(false, "上一个 PDF 还在生成，稍等一下")
                return@runOnUiThread
            }
            busyPdf = true
            try {
                startPdf(name, html)
            } catch (e: Throwable) {
                busyPdf = false
                cb(false, e.message ?: "PDF 渲染启动失败")
            }
        }
    }

    // 上一个用于打印的 WebView：等打印服务取完内容再销毁
    private var lastBox: ViewGroup? = null
    private var lastWv: WebView? = null

    private fun dropLast() {
        try {
            (lastBox?.parent as? ViewGroup)?.removeView(lastBox)
        } catch (_: Throwable) {
        }
        try {
            lastWv?.destroy()
        } catch (_: Throwable) {
        }
        lastBox = null
        lastWv = null
    }

    private fun startPdf(rawName: String, html: String) {
        var name = safeName(rawName)
        if (name.lowercase().endsWith(".pdf")) name = name.dropLast(4)

        dropLast()
        val root = act.findViewById<ViewGroup>(android.R.id.content)
        if (root == null) {
            busyPdf = false
            cb(false, "界面未就绪")
            return
        }

        val width = 1240
        val height = 1754 // A4 比例，打印适配器自己会分页
        val box = FrameLayout(act)
        val wv = WebView(act)
        wv.setBackgroundColor(0xFFFFFFFF.toInt())
        wv.settings.apply {
            javaScriptEnabled = false
            allowFileAccess = true
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = true
            loadWithOverviewMode = false
            useWideViewPort = false
            textZoom = 100
        }
        box.addView(wv, FrameLayout.LayoutParams(width, height))
        box.translationX = -20000f
        root.addView(box, ViewGroup.LayoutParams(width, height))
        lastBox = box
        lastWv = wv

        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                view?.postDelayed({ openPrintPanel(wv, name, width, height) }, 1200)
            }
        }
        wv.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "utf-8", null)
    }

    /** 不再自己驱动 LayoutResultCallback（API35 里那两个构造函数是包私有），
     *  改为交给系统打印面板：用户选「保存为 PDF」即可，分页由系统负责。 */
    private fun openPrintPanel(wv: WebView, name: String, width: Int, height: Int) {
        try {
            wv.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
            )
            wv.layout(0, 0, width, height)

            val adapter = wv.createPrintDocumentAdapter(name)
            val attrs = PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setResolution(PrintAttributes.Resolution("pdf", "pdf", 300, 300))
                .setMinMargins(PrintAttributes.Margins(500, 500, 500, 500))
                .build()

            val pm = act.getSystemService(android.print.PrintManager::class.java)
            if (pm == null) {
                busyPdf = false
                cb(false, "系统打印服务不可用")
                return
            }
            pm.print(name, adapter, attrs)
            busyPdf = false
            cb(true, "已打开系统打印面板：选「保存为 PDF」即可")
        } catch (e: Throwable) {
            busyPdf = false
            dropLast()
            cb(false, e.message ?: "打开打印面板失败")
        }
    }
}
