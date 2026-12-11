package app.mgeko.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.mgeko.reader.site.SITE

/** Launch the site's own page. The browser owns its session and the result only signals a return. */
fun ActivityResultLauncher<Intent>.openSite(context: Context, path: String) {
    val uri = Uri.parse(SITE).buildUpon().encodedPath(path).build()
    try {
        launch(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No browser is available to open mgeko.cc.", Toast.LENGTH_LONG).show()
    }
}

@Composable
fun rememberOpenSite(returnRetriesLibrary: Boolean = false, onReturn: () -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (!returnRetriesLibrary) (context.applicationContext as App).retryPausedLibrary()
        onReturn()
    }
    return { path -> launcher.openSite(context, path) }
}
