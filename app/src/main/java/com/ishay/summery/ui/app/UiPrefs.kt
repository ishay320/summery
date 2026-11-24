package com.ishay.summery.ui.app

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UiPrefs @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("ui_prefs", Context.MODE_PRIVATE)

    var firstRunDone: Boolean
        get() = prefs.getBoolean(KEY_FIRST_RUN_DONE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_FIRST_RUN_DONE, value).apply()
        }

    private companion object {
        const val KEY_FIRST_RUN_DONE = "first_run_done"
    }
}
