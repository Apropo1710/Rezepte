package de.rezepte.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppState.init(this)
        handleShare(intent)
        setContent { RezepteTheme { RezepteApp() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** Geteilter Text: Link wird als Webseite geladen, sonst als Rezepttext gelesen. */
    private fun handleShare(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val t = i.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (t.isNotEmpty()) Nav.pendingShare = t
    }

    override fun onDestroy() {
        if (isFinishing) Sync.stop()
        super.onDestroy()
    }
}
