package com.store.autopost.whatsapp

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class WaController(
    private val app: Context,
    private val onTransfer: (files: List<File>, text: String, chat: String?) -> Unit,
    private val onProgress: (String?) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val origin = "https://web.whatsapp.com"
    private val io = Executors.newSingleThreadExecutor()
    private var assembler: IncomingAssembler? = null
    private var allowed: List<String> = emptyList()

    private val _activeChat = MutableStateFlow<String?>(null)
    val activeChat: StateFlow<String?> = _activeChat.asStateFlow()

    val webView: WebView = WebView(app).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            userAgentString = DESKTOP_UA
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val h = r.url.host.orEmpty()
                return !(h.endsWith("whatsapp.com") || h.endsWith("whatsapp.net"))
            }
            override fun onPageFinished(view: WebView, url: String) = pushAllowed()
        }
    }

    init {
        check(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) { "WebView too old: update Android System WebView" }
        WebViewCompat.addWebMessageListener(webView, "AndroidBridge", setOf(origin)) { _, msg: WebMessageCompat, _: Uri, _, _ ->
            msg.data?.let { d -> io.execute { runCatching { handle(JSONObject(d)) }.onFailure { onError("WA bridge: ${it.message}") } } }
        }
        val script = app.assets.open("wa_inject.js").bufferedReader().use { it.readText() }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(webView, script, setOf(origin))
        }
        webView.loadUrl("$origin/")
    }

    fun setAllowed(groups: List<String>) { allowed = groups.filter { it.isNotBlank() }; pushAllowed() }

    private fun pushAllowed() {
        val js = "window.__sa && window.__sa.setAllowed(${JSONArray(allowed)})"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    fun openGroup(name: String) {
        val js = "window.__sa && window.__sa.openChat(${JSONObject.quote(name)})"
        webView.post { webView.evaluateJavascript(js, null) }
    }

    private fun handle(m: JSONObject) {
        when (m.getString("t")) {
            "chat" -> _activeChat.value = if (m.isNull("title")) null else m.optString("title").ifBlank { null }
            "begin" -> { assembler?.abort(); assembler = IncomingAssembler(File(app.cacheDir, "incoming/${System.currentTimeMillis()}")) }
            "file" -> assembler?.begin(m.getString("id"), m.optString("mime"), m.optString("ext"))
            "chunk" -> assembler?.chunk(m.getString("id"), m.getString("b64"))
            "fileEnd" -> assembler?.end(m.getString("id"))
            "progress" -> onProgress(m.optString("msg"))
            "end" -> {
                val a = assembler ?: return
                assembler = null
                onTransfer(a.files(), m.optString("text"), m.optString("chat").ifBlank { null })
            }
            "error" -> { assembler?.abort(); assembler = null; onProgress(null); onError(m.optString("msg")) }
        }
    }

    companion object {
        const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
