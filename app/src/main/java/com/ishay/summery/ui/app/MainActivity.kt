package com.ishay.summery.ui.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.ishay.summery.recording.RecordingBootstrap
import com.ishay.summery.ui.app.theme.SummeryTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var recordingBootstrap: RecordingBootstrap

    private val quickTasks: QuickTaskViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        recordingBootstrap.start()
        // Only on a fresh launch: the launch intent is still attached after recreation.
        if (savedInstanceState == null) quickTasks.post(intent.toTasksQuickAction())
        setContent {
            SummeryTheme {
                AppNavHost(
                    quickAction = quickTasks.action,
                    onQuickActionHandled = quickTasks::consume,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        quickTasks.post(intent.toTasksQuickAction())
    }
}
