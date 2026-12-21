package app.pomnyu

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.pomnyu.sense.TrackerService
import app.pomnyu.ui.AppRoot
import app.pomnyu.ui.theme.PomnyuTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val quick = intent?.getStringExtra("quick")
        setContent { PomnyuTheme { AppRoot(startQuickAdd = quick) } }
    }

    override fun onResume() {
        super.onResume()
        TrackerService.start(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}
