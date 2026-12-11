package app.mgeko.reader

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.mgeko.reader.site.SITE
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Cloudflare's human check done inside the app. The WebView earns a clearance cookie, we hand it to the
 * app client (same User-Agent, same IP), then a real request to mgeko decides: the screen only closes
 * once that request actually goes through.
 */
class SiteVerifyActivity : ComponentActivity() {
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Verify mgeko access"
        val app = application as App
        val site = SITE.toHttpUrl()
        val cookies = CookieManager.getInstance().apply { setAcceptCookie(true) }
        val status = TextView(this).apply {
            text = "Complete the check below. The app unlocks itself as soon as mgeko accepts it."
            setPadding(40, 28, 40, 28)
        }
        val view = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = app.userAgent
            cookies.setAcceptThirdPartyCookies(this, true)
            webViewClient = WebViewClient()
        }
        web = view
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })

        var lastProbe = 0L
        var probed: String? = null
        var probing = false
        lifecycleScope.launch {
            while (isActive) {
                // If the site already accepts the app there is nothing to wait for.
                if (lastProbe == 0L && !probing) {
                    probing = true
                    lastProbe = System.currentTimeMillis()
                    if (app.http.reachable()) {
                        app.onVerified()
                        setResult(RESULT_OK)
                        finish()
                        return@launch
                    }
                    probing = false
                }
                cookies.flush()
                val header = cookies.getCookie(SITE)
                val clearance = header?.split(';')?.map { it.trim() }
                    ?.firstOrNull { it.startsWith("cf_clearance=") }?.substringAfter('=')
                val now = System.currentTimeMillis()
                if (header != null && !clearance.isNullOrEmpty() && !probing && (clearance != probed || now - lastProbe > 15_000)) {
                    probing = true
                    lastProbe = now
                    status.text = "Checking that mgeko accepts the app…"
                    app.cookies.importCheck(site, header)
                    if (app.http.reachable()) {
                        app.onVerified()
                        setResult(RESULT_OK)
                        finish()
                        return@launch
                    }
                    probed = clearance
                    status.text = "mgeko still refuses the app. Finish the check below."
                    probing = false
                }
                delay(800)
            }
        }
        view.loadUrl(SITE)
    }

    override fun onDestroy() {
        web?.run { stopLoading(); destroy() }
        super.onDestroy()
    }
}
