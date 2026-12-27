package com.microphone.app.audio.dsp

import kotlin.math.abs

enum class EchoPreset(
    val id: String,
    val reverbMix: Float,
    val reverbSize: Float,
    val reverbDamping: Float,
    val preDelayMs: Float,
    val echoMix: Float,
    val echoDelayMs: Float,
    val echoFeedback: Float,
    val warmthDb: Float,
    val presenceDb: Float,
    val compressorAmount: Float,
    val noiseGateDb: Float,
) {
    DRY(
        id = "dry",
        reverbMix = 0f,
        reverbSize = 0.25f,
        reverbDamping = 0.6f,
        preDelayMs = 10f,
        echoMix = 0f,
        echoDelayMs = 180f,
        echoFeedback = 0f,
        warmthDb = 1.0f,
        presenceDb = 1.5f,
        compressorAmount = 0.25f,
        noiseGateDb = -48f,
    ),
    ROOM(
        id = "room",
        reverbMix = 0.20f,
        reverbSize = 0.42f,
        reverbDamping = 0.58f,
        preDelayMs = 16f,
        echoMix = 0.04f,
        echoDelayMs = 160f,
        echoFeedback = 0.14f,
        warmthDb = 2.0f,
        presenceDb = 2.0f,
        compressorAmount = 0.38f,
        noiseGateDb = -46f,
    ),
    STUDIO(
        id = "studio",
        reverbMix = 0.32f,
        reverbSize = 0.58f,
        reverbDamping = 0.48f,
        preDelayMs = 24f,
        echoMix = 0.08f,
        echoDelayMs = 210f,
        echoFeedback = 0.22f,
        warmthDb = 3.0f,
        presenceDb = 2.8f,
        compressorAmount = 0.52f,
        noiseGateDb = -44f,
    ),
    POETRY_HALL(
        id = "poetry_hall",
        reverbMix = 0.48f,
        reverbSize = 0.78f,
        reverbDamping = 0.38f,
        preDelayMs = 34f,
        echoMix = 0.18f,
        echoDelayMs = 270f,
        echoFeedback = 0.30f,
        warmthDb = 3.5f,
        presenceDb = 3.0f,
        compressorAmount = 0.55f,
        noiseGateDb = -44f,
    ),
    SOFT_ECHO(
        id = "soft_echo",
        reverbMix = 0.30f,
        reverbSize = 0.62f,
        reverbDamping = 0.44f,
        preDelayMs = 26f,
        echoMix = 0.28f,
        echoDelayMs = 260f,
        echoFeedback = 0.34f,
        warmthDb = 2.8f,
        presenceDb = 2.5f,
        compressorAmount = 0.50f,
        noiseGateDb = -44f,
    ),
    DEEP_ECHO(
        id = "deep_echo",
        reverbMix = 0.42f,
        reverbSize = 0.76f,
        reverbDamping = 0.34f,
        preDelayMs = 30f,
        echoMix = 0.46f,
        echoDelayMs = 360f,
        echoFeedback = 0.48f,
        warmthDb = 3.2f,
        presenceDb = 3.0f,
        compressorAmount = 0.58f,
        noiseGateDb = -44f,
    ),
    MOUNTAIN(
        id = "mountain",
        reverbMix = 0.45f,
        reverbSize = 0.86f,
        reverbDamping = 0.28f,
        preDelayMs = 45f,
        echoMix = 0.52f,
        echoDelayMs = 480f,
        echoFeedback = 0.54f,
        warmthDb = 2.5f,
        presenceDb = 3.2f,
        compressorAmount = 0.55f,
        noiseGateDb = -44f,
    ),
    DOME(
        id = "dome",
        reverbMix = 0.62f,
        reverbSize = 0.92f,
        reverbDamping = 0.24f,
        preDelayMs = 48f,
        echoMix = 0.26f,
        echoDelayMs = 330f,
        echoFeedback = 0.40f,
        warmthDb = 3.5f,
        presenceDb = 2.4f,
        compressorAmount = 0.50f,
        noiseGateDb = -45f,
    );

    companion object {
        fun fromId(id: String?): EchoPreset =
            entries.firstOrNull { it.id == id } ?: POETRY_HALL
    }
}

data class DspConfig(
    val presetId: String = EchoPreset.POETRY_HALL.id,
    val voiceGain: Float = 1.0f,
    val reverbMix: Float = EchoPreset.POETRY_HALL.reverbMix,
    val reverbSize: Float = EchoPreset.POETRY_HALL.reverbSize,
    val reverbDamping: Float = EchoPreset.POETRY_HALL.reverbDamping,
    val preDelayMs: Float = EchoPreset.POETRY_HALL.preDelayMs,
    val echoMix: Float = EchoPreset.POETRY_HALL.echoMix,
    val echoDelayMs: Float = EchoPreset.POETRY_HALL.echoDelayMs,
    val echoFeedback: Float = EchoPreset.POETRY_HALL.echoFeedback,
    val warmthDb: Float = EchoPreset.POETRY_HALL.warmthDb,
    val presenceDb: Float = EchoPreset.POETRY_HALL.presenceDb,
    val compressorAmount: Float = EchoPreset.POETRY_HALL.compressorAmount,
    val noiseGateDb: Float = EchoPreset.POETRY_HALL.noiseGateDb,
    val backingVolume: Float = 0.35f,
    val backingLoop: Boolean = true,
    val backingDucking: Float = 0.45f,
    val ambientId: String = "none",
    val ambientVolume: Float = 0.30f,
    val ambientLoop: Boolean = true,
    val ambientDucking: Float = 0.20f,
    val fadeInSec: Float = 1.0f,
    val fadeOutSec: Float = 2.0f,
) {
    fun withPreset(preset: EchoPreset): DspConfig = copy(
        presetId = preset.id,
        reverbMix = preset.reverbMix,
        reverbSize = preset.reverbSize,
        reverbDamping = preset.reverbDamping,
        preDelayMs = preset.preDelayMs,
        echoMix = preset.echoMix,
        echoDelayMs = preset.echoDelayMs,
        echoFeedback = preset.echoFeedback,
        warmthDb = preset.warmthDb,
        presenceDb = preset.presenceDb,
        compressorAmount = preset.compressorAmount,
        noiseGateDb = preset.noiseGateDb,
    )

    fun sanitized(): DspConfig = copy(
        voiceGain = voiceGain.coerceIn(0f, 2.5f),
        reverbMix = reverbMix.coerceIn(0f, 0.9f),
        reverbSize = reverbSize.coerceIn(0.1f, 0.96f),
        reverbDamping = reverbDamping.coerceIn(0.05f, 0.95f),
        preDelayMs = preDelayMs.coerceIn(0f, 120f),
        echoMix = echoMix.coerceIn(0f, 0.9f),
        echoDelayMs = echoDelayMs.coerceIn(60f, 800f),
        echoFeedback = echoFeedback.coerceIn(0f, 0.78f),
        warmthDb = warmthDb.coerceIn(-6f, 8f),
        presenceDb = presenceDb.coerceIn(-6f, 8f),
        compressorAmount = compressorAmount.coerceIn(0f, 1f),
        noiseGateDb = noiseGateDb.coerceIn(-70f, -24f),
        backingVolume = backingVolume.coerceIn(0f, 1.5f),
        backingDucking = backingDucking.coerceIn(0f, 0.85f),
        ambientVolume = ambientVolume.coerceIn(0f, 1.5f),
        ambientDucking = ambientDucking.coerceIn(0f, 0.85f),
        fadeInSec = fadeInSec.coerceIn(0f, 10f),
        fadeOutSec = fadeOutSec.coerceIn(0f, 12f),
    )

    fun tailSeconds(): Float {
        if (reverbMix <= 0.01f && echoMix <= 0.01f) return 0.25f
        val revTail = if (reverbMix > 0.01f) 0.8f + reverbSize * 3.8f else 0f
        val echoTail = if (echoMix > 0.01f) {
            val repeats = if (echoFeedback <= 0.01f) 1.5f else (2.5f / (1f - echoFeedback.coerceAtMost(0.78f)))
            (echoDelayMs / 1000f) * repeats.coerceAtMost(10f)
        } else 0f
        return maxOf(revTail, echoTail, 0.4f).coerceAtMost(7.5f)
    }
}

internal fun sanitizeSample(x: Float): Float {
    if (!x.isFinite()) return 0f
    return if (abs(x) < 1e-18f) 0f else x.coerceIn(-8f, 8f)
}

internal fun softLimit(x: Float, ceiling: Float = 0.94f): Float {
    if (!x.isFinite()) return 0f
    val a = abs(x)
    if (a <= ceiling * 0.7f) return x
    val normalized = x / ceiling
    return (kotlin.math.tanh(normalized.toDouble()) * ceiling).toFloat()
}
