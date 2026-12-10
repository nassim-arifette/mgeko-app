package app.mgeko.reader

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.mgeko.reader.site.SITE
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Lets the user complete a Cloudflare check on mgeko.cc and copies the resulting clearance cookie
 * into the app's HTTP client. Shares the system WebView User-Agent with OkHttp so the cookie stays valid.
 */
class SiteVerifyActivity : ComponentActivity() {
    private var web: WebView? = null
    private var done = false

    private fun clearance(header: String?): String? = header?.split(';')
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("cf_clearance=") }
        ?.substringAfter('=')
        ?.takeIf { it.isNotEmpty() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Verify on mgeko.cc"
        val app = application as App
        val cookies = CookieManager.getInstance().apply { setAcceptCookie(true) }
        val before = clearance(cookies.getCookie(SITE))
        var loaded = false

        fun check(view: WebView) {
            if (done) return
            cookies.flush()
            val header = cookies.getCookie(SITE) ?: return
            val now = clearance(header) ?: return
            val title = view.title.orEmpty()
            val challenge = title.contains("Just a moment", ignoreCase = true) ||
                title.contains("Attention Required", ignoreCase = true)
            if (now != before || (loaded && !challenge)) {
                done = true
                app.cookies.importHeader(SITE.toHttpUrl(), header)
                app.onVerified()
                setResult(RESULT_OK)
                finish()
            }
        }

        val view = WebView(this).apply {
            fitsSystemWindows = true
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = app.userAgent
            cookies.setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (url.startsWith(SITE)) loaded = true
                    check(view)
                }
            }
        }
        web = view
        setContentView(view)
        view.loadUrl(SITE)
        lifecycleScope.launch {
            while (isActive && !done) {
                delay(800)
                check(view)
            }
        }
    }

    override fun onDestroy() {
        web?.run { stopLoading(); destroy() }
        super.onDestroy()
    }
}
