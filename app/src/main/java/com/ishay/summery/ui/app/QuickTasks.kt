package com.ishay.summery.ui.app

import android.content.Intent
import androidx.lifecycle.ViewModel
import com.ishay.summery.ui.tasks.TasksQuickAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Must match res/xml/shortcuts.xml.
object QuickTaskActions {
    const val TEXT = "com.ishay.summery.action.QUICK_TASK_TEXT"
    const val VOICE = "com.ishay.summery.action.QUICK_TASK_VOICE"
}

fun Intent?.toTasksQuickAction(): TasksQuickAction? = when (this?.action) {
    QuickTaskActions.TEXT -> TasksQuickAction.TEXT
    QuickTaskActions.VOICE -> TasksQuickAction.VOICE
    else -> null
}

// Activity-scoped so a pending quick action survives rotation.
class QuickTaskViewModel : ViewModel() {
    private val _action = MutableStateFlow<TasksQuickAction?>(null)
    val action: StateFlow<TasksQuickAction?> = _action.asStateFlow()

    fun post(action: TasksQuickAction?) {
        if (action != null) _action.value = action
    }

    fun consume() {
        _action.value = null
    }
}
