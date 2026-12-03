package app.mgeko.reader;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Reads mgeko's "latest updates" pages and notifies about new chapters of library series. */
public class UpdateWorker extends Worker {
    private static final String CHANNEL = "new-chapters";
    private static final int PAGES = 4;
    private static final Pattern ITEM = Pattern.compile(
        "<a href=\"/manga/([^/\"]+)/\"[^>]*class=\"list-body\">.*?<h5 class=\"chapter-title[^\"]*\">\\s*(?:Chapter\\s+)?([^<]+?)\\s*</h5>",
        Pattern.DOTALL
    );

    public UpdateWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    /** "27-eng-li" -> "27", "44-5-eng-li" -> "44.5". */
    static String number(String raw) {
        String s = raw.trim().replaceAll("(?i)-eng.*$", "").replaceAll("(?i)^chapter\\s+", "");
        return s.matches("\\d+-\\d+") ? s.replace('-', '.') : s;
    }

    static double value(String n) {
        try {
            return Double.parseDouble(n);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    private String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124 Mobile Safari/537.36");
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    @NonNull
    @Override
    public Result doWork() {
        Context ctx = getApplicationContext();
        SharedPreferences prefs = ctx.getSharedPreferences(UpdatesPlugin.PREFS, Context.MODE_PRIVATE);
        try {
            JSONObject lib = new JSONObject(prefs.getString("library", "{}"));
            if (lib.length() == 0) return Result.success();
            JSONObject seen = new JSONObject(prefs.getString("notified", "{}"));
            for (int page = 1; page <= PAGES; page++) {
                Matcher m = ITEM.matcher(get("https://www.mgeko.cc/jumbo/manga/?results=" + page + "&filter=All"));
                while (m.find()) {
                    String slug = m.group(1);
                    JSONObject e = lib.optJSONObject(slug);
                    if (e == null) continue;
                    String num = number(m.group(2));
                    String known = seen.optString(slug, e.optString("latest", ""));
                    if (num.equals(known)) continue;
                    double a = value(num), b = value(known);
                    if (!Double.isNaN(a) && !Double.isNaN(b) && a <= b) continue;
                    seen.put(slug, num);
                    notify(ctx, slug, e.optString("title", slug), num);
                }
            }
            // Forget series that left the library.
            for (Iterator<String> it = seen.keys(); it.hasNext(); ) if (!lib.has(it.next())) it.remove();
            prefs.edit().putString("notified", seen.toString()).apply();
            return Result.success();
        } catch (Exception e) {
            return Result.retry();
        }
    }

    private void notify(Context ctx, String slug, String title, String num) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel(CHANNEL, "New chapters", NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse("mgeko://manga/" + slug), ctx, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, slug.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_chapter)
            .setContentTitle(title)
            .setContentText("Chapter " + num + " is out")
            .setAutoCancel(true)
            .setContentIntent(pi);
        try {
            nm.notify(slug.hashCode(), b.build());
        } catch (SecurityException ignored) {
            // Notification permission not granted.
        }
    }
}
