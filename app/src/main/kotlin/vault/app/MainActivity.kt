package vault.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity

class MainActivity : FragmentActivity() {
    private val model: VaultModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No screenshots, screen recording or app-switcher preview.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = model.look.scheme()) {
                Surface(Modifier.fillMaxSize()) { App(model, this, Modifier.safeDrawingPadding()) }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!model.pickerOpen && !isChangingConfigurations) model.lock()
    }

    override fun onStart() {
        super.onStart()
        // If the picker was left open for a long time, lock anyway.
        if (model.pickerOpen && android.os.SystemClock.elapsedRealtime() - stoppedAt > 120_000) model.lock()
    }

    private var stoppedAt = 0L

    override fun onPause() {
        super.onPause()
        stoppedAt = android.os.SystemClock.elapsedRealtime()
    }
}
