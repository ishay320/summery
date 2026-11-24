package com.ishay.summery.recording

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Which folder was last scanned and the lastModified high-water mark of what was handled. */
@Singleton
class WatchedFolderState @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("recording_watched_folder", Context.MODE_PRIVATE)

    val folderUri: String? get() = prefs.getString(KEY_FOLDER, null)

    var highWaterMs: Long
        get() = prefs.getLong(KEY_MARK, 0L)
        set(value) = prefs.edit().putLong(KEY_MARK, value).apply()

    fun reset(folderUri: String, highWaterMs: Long) {
        prefs.edit().putString(KEY_FOLDER, folderUri).putLong(KEY_MARK, highWaterMs).apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val KEY_FOLDER = "folder_uri"
        const val KEY_MARK = "high_water_ms"
    }
}
