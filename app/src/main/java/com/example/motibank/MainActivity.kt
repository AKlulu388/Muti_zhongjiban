package com.example.motibank

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Activity.RESULT_OK
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.net.Uri
import android.util.Log
import android.widget.Toast
import android.webkit.ConsoleMessage
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.motibank.util.Diag
import com.example.motibank.util.Memory
import com.example.motibank.web.AndroidExportBridge
import com.example.motibank.web.AndroidFilesBridge

class MainActivity : Activity() {

    lateinit var webView: WebView
        private set

    private lateinit var exportBridge: AndroidExportBridge

    /** 网页里 <input type="file"> 的回调，没接住时系统文件框根本不会弹 */
    private var filePathCallback: ValueCallback<Array<Uri>>? = null

    private val REQ_FILE = 1001

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Diag.init(this)
        Diag.line("APP", "onCreate 进程启动 pid=" + android.os.Process.myPid())
        // 把未捕获异常写到磁盘，下次启动能读出来
        val prevHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { Diag.crash(e) } catch (_: Throwable) {}
            prevHandler?.uncaughtException(t, e)
        }

        webView = WebView(this)
        webView.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            textZoom = 100
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = false
        }

        webView.addJavascriptInterface(ShellBridge(), "AndroidShell")
        webView.addJavascriptInterface(DeviceBridge(), "Android")
        webView.addJavascriptInterface(AndroidFilesBridge(this), "AndroidFiles")
        exportBridge = AndroidExportBridge(this, webView)
        webView.addJavascriptInterface(exportBridge, "AndroidExport")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                return try {
                    // 优先走系统 SAF（DocumentsUI）：OPPO/ColorOS 上 GET_CONTENT 会被“OPPO Share”接管，
                    // 点文件只预览、不回传 Uri，表现为“点了没反应”。
                    val saf = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        // 显式放开 MIME：.md 在安卓里常被识别成 application/octet-stream，
                        // 任何白名单都会把它显示成灰色不可选
                        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("*/*"))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val ok = try {
                        startActivityForResult(saf, REQ_FILE); true
                    } catch (e: Exception) { false }
                    if (!ok) {
                        val fallback = params?.createIntent() ?: Intent(Intent.ACTION_GET_CONTENT).apply { type = "*/*" }
                        fallback.addCategory(Intent.CATEGORY_OPENABLE)
                        startActivityForResult(fallback, REQ_FILE)
                    }
                    true
                } catch (e: Exception) {
                    Log.e("MainActivity", "文件选择器启动失败", e)
                    filePathCallback = null
                    false
                }
            }

            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                val line = "${'$'}{m.messageLevel()} ${'$'}{m.message()} @${'$'}{m.sourceId()}:${'$'}{m.lineNumber()}"
                Log.d("WebView", line)
                Diag.line("WEB", line.take(400))
                return true
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                Diag.line(
                    "WEBVIEW",
                    "渲染进程消失 didCrash=${'$'}{detail?.didCrash()} rank=${'$'}{detail?.rendererPriorityAtExit()}"
                )
                return false
            }

            override fun onReceivedError(
                view: WebView?, request: android.webkit.WebResourceRequest?,
                error: android.webkit.WebResourceError?
            ) {
                Diag.line("WEBVIEW", "加载失败 ${'$'}{request?.url} ${'$'}{error?.description}")
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                Diag.line("WEBVIEW", "页面加载完成 " + (url ?: ""))
            }
        }

        // Android 13+ 前台服务的常驻通知需要通知权限，不然通知栏看不到（服务仍在跑）
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            try {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1004)
            } catch (_: Exception) {
            }
        }

        webView.loadUrl("file:///android_asset/index.html")
        setContentView(webView)
    }

    override fun onPause() {
        super.onPause()
        Diag.line("APP", "onPause 可用内存=" + Memory.availRamMb(this) + "MB")
    }

    /** 从「所有文件访问」设置页回来、或权限弹窗关掉后，让网页重算存储状态 */
    override fun onResume() {
        super.onResume()
        Diag.line("APP", "onResume 可用内存=" + Memory.availRamMb(this) + "MB")
        try {
            webView.evaluateJavascript(
                "try{window.dispatchEvent(new Event('mb:files'));}catch(e){}", null
            )
        } catch (_: Throwable) {}
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == AndroidFilesBridge.REQ_STORAGE) {
            val ok = grantResults.isNotEmpty() &&
                grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            Toast.makeText(this, if (ok) "存储已授权" else "未授权：数据只存应用内", Toast.LENGTH_SHORT).show()
            try {
                webView.evaluateJavascript(
                    "try{window.dispatchEvent(new Event('mb:files'));}catch(e){}", null
                )
            } catch (_: Throwable) {}
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (::exportBridge.isInitialized && exportBridge.handleResult(requestCode, resultCode, data)) return
        if (requestCode == REQ_FILE) {
            val cb = filePathCallback
            filePathCallback = null
            var uris: Array<Uri>? = null
            if (resultCode == RESULT_OK) {
                uris = when {
                    data?.clipData != null ->
                        Array(data.clipData!!.itemCount) { data.clipData!!.getItemAt(it).uri }
                    data?.data != null -> arrayOf(data.data!!)
                    else -> null
                }
            }
            if (uris == null && resultCode != RESULT_OK) {
                Toast.makeText(this, "没有拿到文件（选择被取消）", Toast.LENGTH_SHORT).show()
            }
            cb?.onReceiveValue(uris)
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }

    /** 稳定设备码来源：Widevine deviceUniqueId > ANDROID_ID */
    inner class DeviceBridge {
        @JavascriptInterface
        fun getDeviceId(): String {
            val wv = widevineId()
            if (!wv.isNullOrBlank() && wv.length >= 8) return "WV|$wv"
            val aid = try {
                Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: ""
            } catch (e: Throwable) { "" }
            return if (aid.length >= 8) "AID|$aid" else ""
        }

        private fun widevineId(): String? = try {
            val uuid = java.util.UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
            val drm = android.media.MediaDrm(uuid)
            try {
                val bytes = drm.getPropertyByteArray(android.media.MediaDrm.PROPERTY_DEVICE_UNIQUE_ID)
                if (bytes == null || bytes.isEmpty()) null else bytes.joinToString("") { String.format("%02x", it) }
            } finally { try { drm.release() } catch (e: Throwable) {} }
        } catch (e: Throwable) { null }

        @JavascriptInterface
        fun getDeviceModel(): String = try { android.os.Build.MODEL ?: "" } catch (e: Throwable) { "" }
    }

    /** 只保留与识别无关的系统能力（内存、电池白名单） */
    inner class ShellBridge {
        @JavascriptInterface
        fun totalRamMb(): Long = Memory.totalRamMb()

        @JavascriptInterface
        fun ignoringBattery(): Boolean {
            return try {
                val pm = getSystemService(android.os.PowerManager::class.java)
                pm != null && pm.isIgnoringBatteryOptimizations(packageName)
            } catch (e: Throwable) { false }
        }

        @JavascriptInterface
        fun requestIgnoreBattery() {
            runOnUiThread {
                try {
                    val pm = getSystemService(android.os.PowerManager::class.java)
                    if (pm != null && pm.isIgnoringBatteryOptimizations(packageName)) {
                        Toast.makeText(this@MainActivity, "已在电池优化白名单里", Toast.LENGTH_SHORT).show()
                        return@runOnUiThread
                    }
                    startActivity(
                        Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:$packageName")
                        )
                    )
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else finish()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // 本地模型已移除，内存回收时不再需要卸载模型
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
