package com.ishay.summery.models

import com.ishay.summery.domain.ModelSpec

object ModelCatalog {
    private const val COMMUNITY = "https://huggingface.co/tagidu/ivrit-whisper-large-v3-turbo-ggml-quantized/resolve/main"

    const val DEFAULT_ID = "ivrit-turbo-q5_0"

    val builtIn: List<ModelSpec> = listOf(
        ModelSpec(
            id = "ivrit-turbo-q5_0",
            label = "ivrit.ai Hebrew large-v3-turbo (q5_0) - recommended",
            description = "Hebrew-tuned Whisper large-v3-turbo, 5-bit quantized (574 MB). Best balance of Hebrew accuracy, " +
                "speed and memory. Needs about 2.5 GB free RAM.",
            url = "$COMMUNITY/ggml-ivrit-large-v3-turbo-q5_0.bin",
            sizeBytes = 574_041_195L,
            sha256 = "6c1da92e8e41dd64b8cc402eee7eb7a433d2152567e1a4d9cf181fefcc67a572",
            minRamMb = 2500,
        ),
        ModelSpec(
            id = "ivrit-turbo-q8_0",
            label = "ivrit.ai Hebrew large-v3-turbo (q8_0)",
            description = "Hebrew-tuned Whisper large-v3-turbo, 8-bit quantized (874 MB). Slightly more accurate than q5_0, " +
                "slower and larger. Needs about 3.2 GB free RAM.",
            url = "$COMMUNITY/ggml-ivrit-large-v3-turbo-q8_0.bin",
            sizeBytes = 874_188_075L,
            sha256 = "123a936e686b06d45b52dc1790251a1418841352ca94079ae643d57893ffc9a6",
            minRamMb = 3200,
        ),
        ModelSpec(
            id = "ivrit-turbo-f16",
            label = "ivrit.ai Hebrew large-v3-turbo (full precision, large)",
            description = "Official ivrit.ai GGML export at full precision (1.6 GB). Highest quality, high RAM use " +
                "(about 4.5 GB free) and slowest. Only for high-end phones.",
            url = "https://huggingface.co/ivrit-ai/whisper-large-v3-turbo-ggml/resolve/main/ggml-model.bin",
            sizeBytes = 1_624_555_275L,
            sha256 = "c8090411113357097bfafc2b8e228ec1639fa7f5fe4ecb5d054ac0ccef8641b1",
            minRamMb = 4500,
        ),
        ModelSpec(
            id = "whisper-small-q5_1",
            label = "Whisper small multilingual (q5_1) - tests only",
            description = "Stock OpenAI Whisper small, 181 MiB. Hebrew quality is much weaker than the ivrit.ai models; " +
                "use for tests and fast drafts only. Needs about 1.2 GB free RAM.",
            url = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small-q5_1.bin",
            sizeBytes = 190_085_487L,
            sha256 = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb",
            minRamMb = 1200,
        ),
    )
}
