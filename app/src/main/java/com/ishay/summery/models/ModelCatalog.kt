package com.ishay.summery.models

import com.ishay.summery.domain.ModelKind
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
        diaSeg(
            id = "dia-seg-pyannote3-int8",
            label = "Speaker segmentation: pyannote 3.0 (int8, small/fast)",
            file = "model.int8.onnx",
            sizeBytes = 1_540_506L,
            sha256 = "d582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d",
            precision = "int8-quantized (1.5 MB), fastest",
        ),
        diaSeg(
            id = "dia-seg-pyannote3",
            label = "Speaker segmentation: pyannote 3.0 (fp32)",
            file = "model.onnx",
            sizeBytes = 5_992_913L,
            sha256 = "220ad67ca923bef2fa91f2390c786097bf305bceb5e261d4af67b38e938e1079",
            precision = "full precision (6 MB)",
        ),
        diaEmb(
            id = "dia-emb-campplus-zhen",
            label = "Speaker embedding: 3D-Speaker CAM++ zh+en (default)",
            file = "3dspeaker_speech_campplus_sv_zh_en_16k-common_advanced.onnx",
            sizeBytes = 28_281_165L,
            sha256 = "53cab20ba8f2eb2f6e2d89ecc18e88ef3222169b61b4419cbc13666744a4574b",
            note = "Trained on Chinese and English (28 MB), good general-purpose choice.",
        ),
        diaEmb(
            id = "dia-emb-wespeaker-campp",
            label = "Speaker embedding: WeSpeaker CAM++ (VoxCeleb, en)",
            file = "wespeaker_en_voxceleb_CAM++.onnx",
            sizeBytes = 29_281_636L,
            sha256 = "7acd352a0372de23ce49379b02864833b7f3f501b4ea25248fc977389f08e5fc",
            note = "Trained on English VoxCeleb (29 MB).",
        ),
        diaEmb(
            id = "dia-emb-wespeaker-resnet34",
            label = "Speaker embedding: WeSpeaker ResNet34 (VoxCeleb, en)",
            file = "wespeaker_en_voxceleb_resnet34.onnx",
            sizeBytes = 26_534_365L,
            sha256 = "5ef208a9da1453335308a6b6f4e6dfbd7e183a38b604de0a57664f45d257fe94",
            note = "Trained on English VoxCeleb (26 MB).",
        ),
        diaEmb(
            id = "dia-emb-titanet-small",
            label = "Speaker embedding: NeMo TitaNet small (en)",
            file = "nemo_en_titanet_small.onnx",
            sizeBytes = 40_257_283L,
            sha256 = "ad4a1802485d8b34c722d2a9d04249662f2ece5d28a7a039063ca22f515a789e",
            note = "Trained on English data (40 MB).",
        ),
        diaEmb(
            id = "dia-emb-eres2netv2",
            label = "Speaker embedding: 3D-Speaker ERes2NetV2 (zh, larger)",
            file = "3dspeaker_speech_eres2netv2_sv_zh-cn_16k-common.onnx",
            sizeBytes = 71_441_527L,
            sha256 = "eda0bf86422a9725a3523d5a1d3d75dedf340664e0ba65cfc1c7b2a78b6cf0b5",
            note = "Trained on Mandarin Chinese; larger (71 MB), may be more accurate.",
        ),
    )

    private const val DIA_NOTE = " None of the diarization models were trained specifically on Hebrew. " +
        "They are largely language-independent in practice, but this is unverified: try more than one and compare. Needs about 600 MB RAM."

    private fun diaSeg(id: String, label: String, file: String, sizeBytes: Long, sha256: String, precision: String) = ModelSpec(
        id = id,
        label = label,
        description = "pyannote segmentation 3.0 ONNX export, $precision. Finds who speaks when." + DIA_NOTE,
        url = "https://huggingface.co/csukuangfj/sherpa-onnx-pyannote-segmentation-3-0/resolve/main/$file",
        sizeBytes = sizeBytes,
        sha256 = sha256,
        minRamMb = 600,
        kind = ModelKind.SPEAKER_SEGMENTATION,
    )

    private fun diaEmb(id: String, label: String, file: String, sizeBytes: Long, sha256: String, note: String) = ModelSpec(
        id = id,
        label = label,
        description = "Speaker embedding model (tells voices apart). $note" + DIA_NOTE,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/$file",
        sizeBytes = sizeBytes,
        sha256 = sha256,
        minRamMb = 600,
        kind = ModelKind.SPEAKER_EMBEDDING,
    )
}
