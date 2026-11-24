package com.ishay.summery.models

import android.content.Context
import com.ishay.summery.domain.InstalledModel
import com.ishay.summery.domain.ModelSpec
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class CustomEntry(val id: String, val label: String, val url: String, val sizeBytes: Long)

/** Model files on disk, custom catalog entries and the installed-models snapshot. */
@Singleton
class ModelStore @Inject constructor(@ApplicationContext context: Context) {
    val dir: File = File(context.filesDir, "models").apply { mkdirs() }
    private val customFile = File(context.filesDir, "custom_models.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Volatile
    private var custom: List<ModelSpec> = loadCustom()

    val catalog: List<ModelSpec> get() = ModelCatalog.builtIn + custom

    private val _installed = MutableStateFlow(scan())
    val installed: StateFlow<List<InstalledModel>> = _installed.asStateFlow()

    fun find(id: String): ModelSpec? = catalog.firstOrNull { it.id == id }
    fun finalFile(id: String) = File(dir, "$id.bin")
    fun partFile(id: String) = File(dir, "$id.bin.part")

    fun refresh() {
        _installed.value = scan()
    }

    fun addCustom(label: String, url: String, sizeBytes: Long): ModelSpec = synchronized(lock) {
        val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(10)
        val spec = ModelSpec(
            id = "custom-$hash",
            label = label,
            description = "Custom model from $url",
            url = url,
            sizeBytes = sizeBytes,
            sha256 = null,
            minRamMb = 0,
        )
        custom = custom.filterNot { it.id == spec.id } + spec
        val tmp = File(customFile.path + ".tmp")
        tmp.writeText(json.encodeToString(custom.map { CustomEntry(it.id, it.label, it.url, it.sizeBytes) }))
        tmp.renameTo(customFile)
        spec
    }

    private fun loadCustom(): List<ModelSpec> {
        if (!customFile.exists()) return emptyList()
        val entries = runCatching { json.decodeFromString<List<CustomEntry>>(customFile.readText()) }
            .getOrDefault(emptyList())
        return entries.map {
            ModelSpec(it.id, it.label, "Custom model from ${it.url}", it.url, it.sizeBytes, null, 0)
        }
    }

    private fun scan(): List<InstalledModel> = catalog.mapNotNull { spec ->
        val f = finalFile(spec.id)
        if (!f.isFile) return@mapNotNull null
        val ok = spec.sha256 == null || f.length() == spec.sizeBytes
        if (ok) InstalledModel(spec.id, f.absolutePath, f.length()) else null
    }
}
