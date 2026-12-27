package app.thaivocab.practice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import app.thaivocab.practice.ui.PracticeScreen
import app.thaivocab.practice.ui.PracticeViewModel
import app.thaivocab.practice.ui.Screen

class MainActivity : ComponentActivity() {
    private val vm: PracticeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(primary = Color(0xFF8AB4F8))
                else lightColorScheme(primary = Color(0xFF13315C)),
            ) {
                // The Back button of Android closes the open item, then the statistics screen.
                val screen by vm.screen.collectAsState()
                val stats = screen as? Screen.Stats
                BackHandler(enabled = screen is Screen.MyList) { vm.closeList() }
                BackHandler(enabled = stats != null) {
                    if (stats?.detail != null) vm.closeItem() else vm.closeStats()
                }
                PracticeScreen(vm)
            }
        }
    }

    /** A recording ends and the sound stops when the app leaves the foreground. */
    override fun onStop() {
        super.onStop()
        vm.leaveForeground()
    }
}
