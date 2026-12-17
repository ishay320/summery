package com.ishay.summery.recording

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Per watched folder: the lastModified high-water mark of what was handled. Folders no longer watched are dropped. */
@Singleton
class WatchedFolderState @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("recording_watched_folder", Context.MODE_PRIVATE)

    /** The mark of [folderUri], or null when the folder is not in the state. */
    fun highWaterMs(folderUri: String): Long? {
        val key = keyOf(folderUri)
        return if (prefs.contains(key)) prefs.getLong(key, 0L) else null
    }

    fun setHighWaterMs(folderUri: String, highWaterMs: Long) {
        prefs.edit().putLong(keyOf(folderUri), highWaterMs).apply()
    }

    /** Keeps only [folderUris]; a folder new to the state starts at [now] so only files appearing later are imported. */
    fun retain(folderUris: List<String>, now: Long) {
        val wanted = folderUris.map(::keyOf).toSet()
        val editor = prefs.edit()
        prefs.all.keys.filter { it !in wanted }.forEach { editor.remove(it) }
        wanted.filter { !prefs.contains(it) }.forEach { editor.putLong(it, now) }
        editor.apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun keyOf(folderUri: String) = KEY_PREFIX + folderUri

    private companion object {
        const val KEY_PREFIX = "mark:"
    }
}
