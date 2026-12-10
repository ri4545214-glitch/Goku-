package com.goku.code

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private var pendingText = ""

    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { selected ->
            try {
                val text = contentResolver.openInputStream(selected)?.bufferedReader()?.use { it.readText() } ?: ""
                val name = selected.lastPathSegment ?: "file.txt"
                if (::web.isInitialized) {
                    web.evaluateJavascript("receiveFile(${JSONObject.quote(name)},${JSONObject.quote(text)})", null)
                }
            } catch (error: Throwable) {
                showMessage("Could not open file: ${error.message}")
            }
        }
    }

    private val saveFile = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        uri?.let { selected ->
            try {
                contentResolver.openOutputStream(selected)?.bufferedWriter()?.use { it.write(pendingText) }
                showMessage("File saved.")
            } catch (error: Throwable) {
                showMessage("Could not save file: ${error.message}")
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Keep the editor launch independent from the optional Python native runtime.
        // If Python initialization fails on a device, the app should still open.
        try {
            web = WebView(this)
            web.settings.javaScriptEnabled = true
            web.settings.domStorageEnabled = true
            web.webChromeClient = WebChromeClient()
            web.addJavascriptInterface(Bridge(), "Goku")
            web.loadUrl("file:///android_asset/index.html")
            setContentView(web)
        } catch (error: Throwable) {
            val fallback = TextView(this).apply {
                text = "GOKU CODE could not start its editor view.\n\n${error.javaClass.simpleName}: ${error.message}"
                textSize = 16f
                setPadding(32, 48, 32, 32)
            }
            setContentView(fallback)
        }
    }

    private fun ensurePython(): Python {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(applicationContext))
        }
        return Python.getInstance()
    }

    private fun showMessage(message: String) {
        if (!::web.isInitialized) return
        runOnUiThread {
            try {
                web.evaluateJavascript("showOutput(${JSONObject.quote(message)})", null)
            } catch (_: Throwable) {
                // Activity may already be closing.
            }
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun runPython(code: String) {
            Thread {
                val output = try {
                    val py = ensurePython()
                    val io = py.getModule("io")
                    val contextlib = py.getModule("contextlib")
                    val stream = io.callAttr("StringIO")
                    val globals = py.getBuiltins().callAttr("dict")
                    val redirect = contextlib.callAttr("redirect_stdout", stream)
                    redirect.callAttr("__enter__")
                    try {
                        py.getBuiltins().callAttr("exec", code, globals)
                    } finally {
                        redirect.callAttr("__exit__", null, null, null)
                    }
                    stream.callAttr("getvalue").toString().ifBlank { "Finished (no output)." }
                } catch (error: Throwable) {
                    "Python runtime error: ${error.javaClass.simpleName}: ${error.message}"
                }
                showMessage(output)
            }.start()
        }

        @JavascriptInterface
        fun openFile() {
            runOnUiThread {
                try {
                    this@MainActivity.openFile.launch(arrayOf("text/*", "application/json", "application/javascript", "*/*"))
                } catch (error: Throwable) {
                    showMessage("File picker error: ${error.message}")
                }
            }
        }

        @JavascriptInterface
        fun saveFile(name: String, text: String) {
            pendingText = text
            runOnUiThread {
                try {
                    this@MainActivity.saveFile.launch(name.ifBlank { "code.txt" })
                } catch (error: Throwable) {
                    showMessage("Save dialog error: ${error.message}")
                }
            }
        }

        @JavascriptInterface
        fun installPackage(name: String) {
            Thread {
                val result = try {
                    ensurePython().getModule("pip._internal.cli.main")
                        .callAttr("main", listOf("install", name)).toString()
                } catch (error: Throwable) {
                    "pip error: ${error.javaClass.simpleName}: ${error.message}"
                }
                showMessage(result)
            }.start()
        }
    }
}
