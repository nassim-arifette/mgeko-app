package app.mgeko.reader;

import android.app.Dialog;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * Shows the site's own sign-in page in a WebView. Because the page is on the site's domain,
 * the phone's password manager offers the credentials saved for it. Cookies are shared with the app.
 */
@CapacitorPlugin(name = "SiteLogin")
public class SiteLoginPlugin extends Plugin {

    private static final String HOST = "www.mgeko.cc";
    private Dialog dialog;
    private PluginCall pending;

    @PluginMethod
    public void open(PluginCall call) {
        String url = call.getString("url", "");
        boolean light = Boolean.TRUE.equals(call.getBoolean("light", false));
        if (!url.startsWith("https://" + HOST + "/")) {
            call.reject("Unsupported URL");
            return;
        }
        getActivity().runOnUiThread(() -> show(call, url, light));
    }

    @PluginMethod
    public void close(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            if (dialog != null) dialog.dismiss();
            call.resolve();
        });
    }

    private void show(PluginCall call, String url, boolean light) {
        if (dialog != null) dialog.dismiss();
        pending = call;
        int bg = Color.parseColor(light ? "#f5f6f9" : "#0d0e12");
        int fg = Color.parseColor(light ? "#14161c" : "#f2f3f7");
        float dp = getContext().getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(getContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bg);
        root.setFitsSystemWindows(true);

        FrameLayout bar = new FrameLayout(getContext());
        TextView title = new TextView(getContext());
        title.setText("Sign in on mgeko.cc");
        title.setTextColor(fg);
        title.setTextSize(17);
        title.setPadding((int) (16 * dp), 0, 0, 0);
        title.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(title, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView cancel = new TextView(getContext());
        cancel.setText("Cancel");
        cancel.setTextColor(fg);
        cancel.setTextSize(15);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding((int) (16 * dp), 0, (int) (16 * dp), 0);
        cancel.setOnClickListener((v) -> dialog.dismiss());
        bar.addView(cancel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (52 * dp)));

        WebView web = new WebView(getContext());
        web.setBackgroundColor(bg);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_YES);
        CookieManager.getInstance().setAcceptCookie(true);
        web.setWebViewClient(
            new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return !HOST.equals(request.getUrl().getHost());
                }

                @Override
                public void onPageFinished(WebView view, String loaded) {
                    // The site's form opts out of autofill; opt back in so saved credentials are offered.
                    view.evaluateJavascript(
                        "(function(){var u=document.querySelector('input[name=user]'),p=document.querySelector('input[name=pass]');" +
                        "if(u){u.autocomplete='username';if(u.form)u.form.autocomplete='on';}if(p)p.autocomplete='current-password';})()",
                        null
                    );
                    CookieManager.getInstance().flush();
                    JSObject data = new JSObject();
                    data.put("url", loaded);
                    notifyListeners("page", data);
                }
            }
        );
        root.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        dialog = new Dialog(getActivity(), android.R.style.Theme_DeviceDefault_NoActionBar);
        dialog.setContentView(root);
        dialog.setOnDismissListener((d) -> {
            web.stopLoading();
            web.destroy();
            dialog = null;
            if (pending != null) {
                pending.resolve();
                pending = null;
            }
        });
        dialog.show();
        web.loadUrl(url);
    }
}
