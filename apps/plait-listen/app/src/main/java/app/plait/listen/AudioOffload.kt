package app.plait.listen

import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Util
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class OffloadResult(val codec: String, val supportedRates: List<String>)

@Suppress("DEPRECATION")
@OptIn(UnstableApi::class)
internal suspend fun checkAudioOffload(): List<OffloadResult> = withContext(Dispatchers.IO) {
    val codecs = listOf(
        "MP3" to AudioFormat.ENCODING_MP3,
        "AAC-LC" to AudioFormat.ENCODING_AAC_LC,
        "HE-AAC" to AudioFormat.ENCODING_AAC_HE_V1,
        "HE-AAC v2" to AudioFormat.ENCODING_AAC_HE_V2,
        "xHE-AAC" to AudioFormat.ENCODING_AAC_XHE,
        "Opus" to AudioFormat.ENCODING_OPUS,
        "AC-3" to AudioFormat.ENCODING_AC3,
        "E-AC-3" to AudioFormat.ENCODING_E_AC3,
    )
    val rates = listOf(44_100 to "44.1", 48_000 to "48")
    codecs.map { (codec, encoding) ->
        OffloadResult(codec, rates.mapNotNull { (rate, label) ->
            label.takeIf { supportsAudioOffload(encoding, rate, AudioFormat.CHANNEL_OUT_STEREO) }
        })
    }
}

/** Ask about the selected stream's encoding, channel mask and rate, even if it currently uses PCM output. */
@OptIn(UnstableApi::class)
internal suspend fun checkAudioOffload(stream: Format): Boolean = withContext(Dispatchers.IO) {
    val mime = stream.sampleMimeType ?: return@withContext false
    val encoding = MimeTypes.getEncoding(mime, stream.codecs)
    val channels = Util.getAudioTrackChannelConfig(stream)
    supportsAudioOffload(encoding, stream.sampleRate, channels)
}

@Suppress("DEPRECATION")
@OptIn(UnstableApi::class)
private fun supportsAudioOffload(encoding: Int, rate: Int, mask: Int): Boolean {
    if (encoding == AudioFormat.ENCODING_INVALID || rate <= 0 || mask == 0) return false
    val format = AudioFormat.Builder().setEncoding(encoding).setSampleRate(rate).setChannelMask(mask).build()
    val attributes = AudioAttributes.DEFAULT.platformAudioAttributes
    return if (Build.VERSION.SDK_INT >= 33) {
        AudioManager.getDirectPlaybackSupport(format, attributes) and AudioManager.DIRECT_PLAYBACK_OFFLOAD_SUPPORTED != 0
    } else {
        AudioManager.getPlaybackOffloadSupport(format, attributes) != AudioManager.PLAYBACK_OFFLOAD_NOT_SUPPORTED
    }
}
