package de.rezepte.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import android.graphics.Color
import android.os.Build
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dunkle Leisten oben und unten, auch wenn das Handy im hellen Modus läuft.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        IoBrokerLogin.init(this)
        AppState.init(this)
        if (savedInstanceState != null) {
            // Android hat die App im Hintergrund beendet oder neu aufgebaut: dort weitermachen, wo man war, und das alte Teilen nicht wiederholen.
            if (Nav.screen == Screen.Home && Nav.pendingDrafts.isEmpty()) UiState.restore(this)
        } else handleShare(intent)
        setContent { RezepteTheme { RezepteApp() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** Geteilter Text: Link wird als Webseite geladen, sonst als Rezepttext gelesen. */
    private fun handleShare(i: Intent?) {
        if (i?.action == Intent.ACTION_SEND_MULTIPLE) {
            val list = androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, android.net.Uri::class.java)
            if (!list.isNullOrEmpty()) Nav.pendingShareImages = list.toList()
            return
        }
        if (i?.action != Intent.ACTION_SEND) return
        if (i.type?.startsWith("image/") == true) {
            val uri = androidx.core.content.IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, android.net.Uri::class.java)
            if (uri != null) Nav.pendingShareImages = listOf(uri)
            return
        }
        val t = i.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        if (t.isNotEmpty()) Nav.pendingShare = t
    }

    override fun onDestroy() {
        if (isFinishing) Sync.stop()
        super.onDestroy()
    }
}
