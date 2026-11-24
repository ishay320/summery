package com.ishay.summery.ui.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ishay.summery.recording.RecordingBootstrap
import com.ishay.summery.ui.app.theme.SummeryTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var recordingBootstrap: RecordingBootstrap

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        recordingBootstrap.start()
        setContent {
            SummeryTheme {
                AppNavHost()
            }
        }
    }
}
