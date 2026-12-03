package app.mgeko.reader;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.provider.Settings;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import android.os.Build;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;
import java.util.concurrent.TimeUnit;

/** Lets the web app configure the background "new chapter" check. */
@CapacitorPlugin(
    name = "Updates",
    permissions = { @Permission(alias = "notifications", strings = { Manifest.permission.POST_NOTIFICATIONS }) }
)
public class UpdatesPlugin extends Plugin {
    static final String PREFS = "mgeko_updates";
    static final String WORK = "mgeko-new-chapters";

    /** library: JSON object {slug: {title, latest}} where latest is the newest known chapter number. */
    @PluginMethod
    public void setLibrary(PluginCall call) {
        getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("library", call.getString("library", "{}")).apply();
        call.resolve();
    }

    @PluginMethod
    public void configure(PluginCall call) {
        boolean enabled = Boolean.TRUE.equals(call.getBoolean("enabled", false));
        int hours = Math.max(1, call.getInt("hours", 3));
        WorkManager wm = WorkManager.getInstance(getContext());
        if (!enabled) {
            wm.cancelUniqueWork(WORK);
            call.resolve();
            return;
        }
        Constraints net = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        PeriodicWorkRequest req = new PeriodicWorkRequest.Builder(UpdateWorker.class, hours, TimeUnit.HOURS).setConstraints(net).build();
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req);
        call.resolve();
    }

    /** Downloads the release APK (url) into the cache and opens Android's installer. */
    @PluginMethod
    public void installUpdate(PluginCall call) {
        String url = call.getString("url", "");
        if (url == null || !url.startsWith("https://github.com/nassim-arifette/mgeko-app/releases/download/")) {
            call.reject("Unexpected download address");
            return;
        }
        Context ctx = getContext();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.getPackageManager().canRequestPackageInstalls()) {
            Intent s = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.getPackageName()));
            s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(s);
            JSObject r = new JSObject();
            r.put("needsPermission", true);
            call.resolve(r);
            return;
        }
        new Thread(() -> {
            try {
                File dir = new File(ctx.getCacheDir(), "update");
                dir.mkdirs();
                File apk = new File(dir, "mgeko-update.apk");
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                if (c.getResponseCode() != 200) throw new Exception("Download failed (" + c.getResponseCode() + ")");
                long total = c.getContentLengthLong();
                long done = 0;
                int last = -1;
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : 0;
                        if (pct != last) {
                            last = pct;
                            JSObject p = new JSObject();
                            p.put("percent", pct);
                            notifyListeners("updateProgress", p);
                        }
                    }
                }
                if (done < 500000) throw new Exception("Downloaded file is incomplete");
                try {
                    verifyUpdate(ctx, apk);
                } catch (Exception e) {
                    apk.delete();
                    throw e;
                }
                Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", apk);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                ctx.startActivity(i);
                call.resolve();
            } catch (Exception e) {
                call.reject(e.getMessage() == null ? "Download failed" : e.getMessage());
            }
        }).start();
    }

    /** Refuses an APK that is not this app, is older than it, or is not signed with the certificate of the installed app. */
    static void verifyUpdate(Context ctx, File apk) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo update = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (update == null) throw new Exception("Update rejected: the downloaded file is not a valid APK");
        if (!ctx.getPackageName().equals(update.packageName)) throw new Exception("Update rejected: the downloaded APK is for another app (" + update.packageName + ")");
        PackageInfo installed = pm.getPackageInfo(ctx.getPackageName(), flags);
        Set<String> trusted = certificates(installed);
        Set<String> offered = certificates(update);
        if (trusted.isEmpty() || offered.isEmpty() || !trusted.equals(offered)) {
            throw new Exception("Update rejected: the downloaded APK is not signed with the same certificate as the installed app");
        }
        if (versionCode(update) < versionCode(installed)) throw new Exception("Update rejected: the downloaded APK is older than the installed app");
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    /** SHA-256 digests of the current signing certificates of a package. */
    @SuppressWarnings("deprecation")
    private static Set<String> certificates(PackageInfo info) throws Exception {
        Signature[] signatures;
        if (Build.VERSION.SDK_INT >= 28) {
            if (info.signingInfo == null) return new HashSet<>();
            signatures = info.signingInfo.hasMultipleSigners() ? info.signingInfo.getApkContentsSigners() : info.signingInfo.getSigningCertificateHistory();
            // With a rotated key the history lists old certificates first: only the current one counts.
            if (signatures != null && signatures.length > 1 && !info.signingInfo.hasMultipleSigners()) signatures = new Signature[] { signatures[signatures.length - 1] };
        } else {
            signatures = info.signatures;
        }
        Set<String> out = new HashSet<>();
        if (signatures == null) return out;
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        for (Signature s : signatures) out.add(android.util.Base64.encodeToString(sha.digest(s.toByteArray()), android.util.Base64.NO_WRAP));
        return out;
    }

    @PluginMethod
    public void checkNow(PluginCall call) {
        WorkManager.getInstance(getContext()).enqueueUniqueWork(WORK + "-now", ExistingWorkPolicy.REPLACE, new OneTimeWorkRequest.Builder(UpdateWorker.class).build());
        call.resolve();
    }

    @PluginMethod
    public void requestPermission(PluginCall call) {
        if (Build.VERSION.SDK_INT < 33 || getPermissionState("notifications") == PermissionState.GRANTED) {
            call.resolve(new JSObject().put("granted", true));
            return;
        }
        requestPermissionForAlias("notifications", call, "permissionDone");
    }

    @PermissionCallback
    private void permissionDone(PluginCall call) {
        call.resolve(new JSObject().put("granted", getPermissionState("notifications") == PermissionState.GRANTED));
    }
}
