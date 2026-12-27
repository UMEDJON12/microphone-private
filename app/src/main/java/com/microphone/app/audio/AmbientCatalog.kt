package com.microphone.app.audio

import android.content.Context
import com.microphone.app.R
import com.microphone.app.audio.dsp.AudioTranscoder
import java.io.File

enum class AmbientKind { NONE, REAL_CC0, SYNTH, CUSTOM }

data class AmbientTrack(
    val id: String,
    val kind: AmbientKind,
    val rawRes: Int = 0,
)

object AmbientCatalog {
    const val NONE = "none"
    const val CUSTOM = "custom"

    val realTracks: List<AmbientTrack> = listOf(
        AmbientTrack("real_rain", AmbientKind.REAL_CC0, R.raw.nature_rain),
        AmbientTrack("real_thunder_rain", AmbientKind.REAL_CC0, R.raw.nature_thunder_rain),
        AmbientTrack("real_waterfall", AmbientKind.REAL_CC0, R.raw.nature_waterfall),
        AmbientTrack("real_stream", AmbientKind.REAL_CC0, R.raw.nature_stream),
        AmbientTrack("real_water", AmbientKind.REAL_CC0, R.raw.nature_water),
        AmbientTrack("real_wind", AmbientKind.REAL_CC0, R.raw.nature_wind),
        AmbientTrack("real_night", AmbientKind.REAL_CC0, R.raw.nature_night),
    )

    val synthTracks: List<AmbientTrack> = listOf(
        AmbientTrack("synth_rain", AmbientKind.SYNTH),
        AmbientTrack("synth_waterfall", AmbientKind.SYNTH),
        AmbientTrack("synth_stream", AmbientKind.SYNTH),
        AmbientTrack("synth_wind", AmbientKind.SYNTH),
        AmbientTrack("synth_campfire", AmbientKind.SYNTH),
        AmbientTrack("synth_night", AmbientKind.SYNTH),
    )

    val all: List<AmbientTrack> = listOf(AmbientTrack(NONE, AmbientKind.NONE)) +
        realTracks + synthTracks + AmbientTrack(CUSTOM, AmbientKind.CUSTOM)

    fun byId(id: String): AmbientTrack =
        all.firstOrNull { it.id == id } ?: all.first()

    /**
     * Decodes a bundled CC0 nature recording into a cached 44.1 kHz stereo PCM WAV file
     * so live mixing, seeking, looping, and offline export are zero-latency and glitch-free.
     */
    fun resolveRealPcm(context: Context, id: String): File? {
        val track = realTracks.firstOrNull { it.id == id } ?: return null
        val dir = File(context.cacheDir, "ambient_pcm").apply { mkdirs() }
        val out = File(dir, "$id.wav")
        if (out.exists() && out.length() > 4096L) return out
        val ok = runCatching {
            context.resources.openRawResourceFd(track.rawRes).use { afd ->
                AudioTranscoder.decodeRawToStereoPcm(afd, out, maxSeconds = 60)
            }
        }.getOrDefault(false)
        return if (ok && out.exists()) out else null
    }
}
