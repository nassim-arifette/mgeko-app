package app.mgeko.reader

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.mgeko.reader.site.AccountPageUnavailable
import app.mgeko.reader.site.SITE
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * The only WebView of the app: the site's own sign-in page, so that the phone's password manager offers the
 * credentials saved for mgeko.cc. Its cookies are copied to the app's HTTP client once signed in.
 */
class SiteLoginActivity : ComponentActivity() {
    private var web: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Sign in on mgeko.cc"
        val app = application as App
        val host = SITE.toHttpUrl().host
        val cookies = CookieManager.getInstance().apply { setAcceptCookie(true) }
        val view = WebView(this).apply {
            fitsSystemWindows = true
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.host != host

                override fun onPageFinished(view: WebView, url: String) {
                    // The site's form opts out of autofill; opt back in so saved credentials are offered.
                    view.evaluateJavascript(
                        "(function(){var u=document.querySelector('input[name=user]'),p=document.querySelector('input[name=pass]');" +
                            "if(u){u.autocomplete='username';if(u.form)u.form.autocomplete='on';}if(p)p.autocomplete='current-password';})()",
                        null,
                    )
                    cookies.flush()
                    val header = cookies.getCookie(SITE) ?: return
                    if ("sessionid=" !in header) return
                    lifecycleScope.launch {
                        app.cookies.importHeader(SITE.toHttpUrl(), header)
                        app.cookies.importCheck(SITE.toHttpUrl(), header)
                        val session = try {
                            app.site.session()
                        } catch (_: java.io.IOException) {
                            return@launch
                        } catch (_: AccountPageUnavailable) {
                            return@launch
                        }
                        if (!session.loggedIn || session.user.isNullOrBlank()) return@launch
                        app.prefs.setUser(session.user)
                        setResult(RESULT_OK)
                        finish()
                    }
                }
            }
        }
        web = view
        setContentView(view)
        view.loadUrl("$SITE/portal/api/login/")
    }

    override fun onDestroy() {
        web?.run { stopLoading(); destroy() }
        super.onDestroy()
    }
}
