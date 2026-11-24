package com.ishay.summery.whisper

/** Thrown by [WhisperContext.create] with `useGpu = true` when the GPU backend cannot be used for any reason. */
class GpuUnavailableException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

object WhisperGpu {
    /**
     * True if the Vulkan native library is packaged in the APK and loads. This only loads the library; it never
     * calls into Vulkan, so it cannot crash in a graphics driver. Whether a usable Vulkan device exists is only
     * known once [WhisperContext.create] succeeds with `useGpu = true`.
     */
    val availableInBuild: Boolean by lazy {
        try {
            WhisperNativeVk.ensureLoaded()
            true
        } catch (_: LinkageError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
