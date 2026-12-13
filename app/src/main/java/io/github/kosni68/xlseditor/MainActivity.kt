package io.github.kosni68.xlseditor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import io.github.kosni68.xlseditor.editor.EditorViewModel
import io.github.kosni68.xlseditor.ui.XlsEditorApp
import io.github.kosni68.xlseditor.ui.theme.XlsEditorTheme

class MainActivity : ComponentActivity() {
    private val viewModel: EditorViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            XlsEditorTheme {
                XlsEditorApp(viewModel)
            }
        }
        // After a rotation the document is already open in the view model.
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * Files opened from another app (file manager, mail attachment, "Share"). Only the
     * content URI is read from the intent; nothing is launched from it.
     */
    private fun handleIntent(intent: Intent?) {
        val uri: Uri = when (intent?.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        } ?: return
        if (uri.scheme != "content") return
        viewModel.open(uri)
    }
}
