package com.wangzan101.ultronpro.ui.viewer

import com.wangzan101.ultronpro.R
import com.wangzan101.ultronpro.i18n.tr
import com.wangzan101.ultronpro.i18n.AppLanguage
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import kotlinx.coroutines.launch
import com.wangzan101.ultronpro.ui.theme.UltronProTheme
import com.wangzan101.ultronpro.ui.theme.animationsOff
import com.wangzan101.ultronpro.ui.theme.systemBarsFor

/**
 * File viewing page in the app: web pages, Markdown, PDFs, images, and text files can be viewed directly here, no need to look for another app.
 * It forms its own Activity; besides the file card in the conversation, other places (such as hover capsules and notifications) can also be opened using [FileViewer.open].
 */
class FileViewerActivity : ComponentActivity() {
    // For Android 12 and before, the language selected in the App is applied; from Android 13 onwards, the system can apply it by itself.
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (uri == null) { finish(); return }
        val name = intent.getStringExtra(EXTRA_NAME) ?: uri.lastPathSegment.orEmpty()
        val kind = FileViewer.kindOf(this, uri, name)
        setContent {
            val dark = com.wangzan101.ultronpro.ui.theme.appearanceDark()
            androidx.compose.runtime.LaunchedEffect(dark) { systemBarsFor(dark) }
            UltronProTheme(dark = dark, reduceMotion = animationsOff(this)) {
                com.wangzan101.ultronpro.ui.AdaptiveWindow {
                    FileViewerScreen(uri, name, kind, onBack = ::finish)
                }
            }
        }
    }

    companion object {
        const val EXTRA_NAME = "name"
    }
}

/** Entry to open files: Accessible in the app [FileViewerActivity]], the rest is left to the system app that can open it. */
object FileViewer {
    fun kindOf(context: Context, uri: Uri, name: String): ViewerKind? =
        ViewerKinds.of(runCatching { context.contentResolver.getType(uri) }.getOrNull(), name)

    fun open(context: Context, uri: Uri, name: String) {
        if (kindOf(context, uri, name) == null) { openElsewhere(context, uri, name); return }
        val intent = Intent(context, FileViewerActivity::class.java).setData(uri).putExtra(FileViewerActivity.EXTRA_NAME, name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Open with other apps: The system selection panel will prompt a message when no app can be opened. */
    fun openElsewhere(context: Context, uri: Uri, name: String) {
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(context, uri))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        start(context, Intent.createChooser(intent, name), tr(R.string.viewer_no_open_app))
    }

    /** Sharing: Sending files to other apps (with read permission). [exclude] is a target not listed in the sharing panel (for example, an entry that ULTRON-PRO cannot collect on its own). */
    fun share(context: Context, uri: Uri, name: String, exclude: List<ComponentName> = emptyList()) {
        val intent = Intent(Intent.ACTION_SEND).setType(mimeOf(context, uri)).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(intent, name)
        if (exclude.isNotEmpty()) chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, exclude.toTypedArray())
        start(context, chooser, tr(R.string.viewer_no_share_app))
    }

    /** Save to your phone: Copy one copy into "Download/ULTRON-PRO"; other apps can also be opened; Finally, a hint. */
    fun saveToPhone(context: Context, uri: Uri, name: String) {
        val app = context.applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main).launch {
            val ok = runCatching { com.wangzan101.ultronpro.cap.sandbox.ShareExporter(app).exportUri(uri, name) }.isSuccess
            Toast.makeText(app, tr(if (ok) R.string.viewer_saved_to_phone else R.string.viewer_save_failed), Toast.LENGTH_SHORT).show()
        }
    }

    private fun mimeOf(context: Context, uri: Uri): String =
        runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "*/*"

    private fun start(context: Context, chooser: Intent, failure: String) {
        try {
            context.startActivity(chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, failure, Toast.LENGTH_SHORT).show()
        }
    }
}
