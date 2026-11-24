package com.ishay.summery.whisper

import java.io.File

internal object CpuInfo {
    private const val CPU_SYSFS = "/sys/devices/system/cpu"

    /** Feature flags from the `Features` line of /proc/cpuinfo (arm64). */
    val features: Set<String> by lazy {
        try {
            File("/proc/cpuinfo").useLines { lines ->
                lines.firstOrNull { it.startsWith("Features") }
                    ?.substringAfter(':')
                    ?.trim()
                    ?.split(Regex("\\s+"))
                    ?.toSet()
                    .orEmpty()
            }
        } catch (_: Exception) {
            emptySet()
        }
    }

    /**
     * The fp16 build is compiled with `-march=armv8.2-a+fp16+dotprod`, so it needs half-precision
     * vector arithmetic (fphp/asimdhp) and the dot-product extension (asimddp).
     */
    val supportsFp16Dot: Boolean
        get() = (features.contains("asimdhp") || features.contains("fphp")) && features.contains("asimddp")

    /** Number of performance cores: cores clocked above the slowest cluster, or all cores when homogeneous. */
    val performanceCoreCount: Int by lazy {
        val freqs = readMaxFrequencies()
        when {
            freqs.isEmpty() -> (Runtime.getRuntime().availableProcessors() / 2)
            else -> {
                val min = freqs.min()
                val above = freqs.count { it > min }
                if (above == 0) freqs.size else above
            }
        }
    }

    private fun readMaxFrequencies(): List<Long> {
        val cpuDirs = File(CPU_SYSFS).listFiles { f -> f.name.matches(Regex("cpu\\d+")) } ?: return emptyList()
        return cpuDirs.mapNotNull { dir ->
            listOf("cpufreq/cpuinfo_max_freq", "cpufreq/scaling_max_freq").firstNotNullOfOrNull { rel ->
                try {
                    File(dir, rel).readText().trim().toLongOrNull()
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
}
