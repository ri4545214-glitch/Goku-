package com.goku.code

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private var pendingText = ""
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            val text = contentResolver.openInputStream(it)?.bufferedReader()?.use { r -> r.readText() } ?: ""
            web.evaluateJavascript("receiveFile(${JSONObject.quote(it.lastPathSegment ?: "file.txt")},${JSONObject.quote(text)})", null)
        }
    }
    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        uri?.let { contentResolver.openOutputStream(it)?.bufferedWriter()?.use { w -> w.write(pendingText) } }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.webChromeClient = WebChromeClient()
        web.addJavascriptInterface(Bridge(), "Goku")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
    }

    inner class Bridge {
        @JavascriptInterface fun runPython(code: String) {
            Thread {
                val output = try {
                    val py = Python.getInstance()
                    val io = py.getModule("io")
                    val ctx = py.getModule("contextlib")
                    val stream = io.callAttr("StringIO")
                    val globals = py.getBuiltins().callAttr("dict")
                    val redirect = ctx.callAttr("redirect_stdout", stream)
                    redirect.callAttr("__enter__")
                    try { py.getBuiltins().callAttr("exec", code, globals) }
                    finally { redirect.callAttr("__exit__", null, null, null) }
                    stream.callAttr("getvalue").toString().ifBlank { "Finished (no output)." }
                } catch (e: Exception) { "ERROR: ${e.message}" }
                runOnUiThread { web.evaluateJavascript("showOutput(${JSONObject.quote(output)})", null) }
            }.start()
        }
        @JavascriptInterface fun openFile() { runOnUiThread { openFile.launch(arrayOf("text/*","application/json","application/javascript","*/*")) } }
        @JavascriptInterface fun saveFile(name: String, text: String) {
            pendingText = text
            runOnUiThread { saveFile.launch(name.ifBlank { "code.txt" }) }
        }
        @JavascriptInterface fun installPackage(name: String) {
            Thread {
                val result = try { Python.getInstance().getModule("pip._internal.cli.main").callAttr("main", listOf("install", name)).toString() }
                catch (e: Exception) { "pip error: ${e.message}" }
                runOnUiThread { web.evaluateJavascript("showOutput(${JSONObject.quote(result)})", null) }
            }.start()
        }
    }
}
