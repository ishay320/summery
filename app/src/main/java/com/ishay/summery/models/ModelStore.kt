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

    init {
        // Retired models: their files are orphaned once the ids leave the catalog.
        ModelCatalog.retiredIds.forEach { deleteFiles(it) }
    }

    private val customFile = File(context.filesDir, "custom_models.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Volatile
    private var custom: List<ModelSpec> = loadCustom()

    val catalog: List<ModelSpec> get() = ModelCatalog.builtIn + custom

    private val _installed = MutableStateFlow(scan())
    val installed: StateFlow<List<InstalledModel>> = _installed.asStateFlow()

    fun find(id: String): ModelSpec? = catalog.firstOrNull { it.id == id }

    /** One downloadable file of a model: single-file models yield one entry at `<id>.bin`. */
    class Part(
        val url: String,
        val sizeBytes: Long,
        val sha256: String?,
        val part: File,
        val target: File,
    )

    fun parts(spec: ModelSpec): List<Part> =
        if (spec.files.isEmpty()) {
            listOf(Part(spec.url, spec.sizeBytes, spec.sha256, File(dir, "${spec.id}.bin.part"), File(dir, "${spec.id}.bin")))
        } else {
            val d = File(dir, spec.id)
            spec.files.map { Part(it.url, it.sizeBytes, it.sha256, File(d, "${it.name}.part"), File(d, it.name)) }
        }

    /** Directory for multi-file models, file for single-file ones. */
    fun modelPath(spec: ModelSpec): String =
        (if (spec.files.isEmpty()) File(dir, "${spec.id}.bin") else File(dir, spec.id)).absolutePath

    fun downloadedBytes(spec: ModelSpec): Long =
        parts(spec).sumOf { if (it.target.isFile) it.target.length() else if (it.part.isFile) it.part.length() else 0L }

    fun deleteFiles(id: String) {
        File(dir, "$id.bin").delete()
        File(dir, "$id.bin.part").delete()
        File(dir, id).deleteRecursively()
    }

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
        val parts = parts(spec)
        val complete = parts.all { it.target.isFile && (it.sha256 == null || it.target.length() == it.sizeBytes) }
        if (!complete) return@mapNotNull null
        InstalledModel(spec.id, modelPath(spec), parts.sumOf { it.target.length() })
    }
}
