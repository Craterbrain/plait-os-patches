package app.plait.music

import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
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
    val attributes = AudioAttributes.DEFAULT.platformAudioAttributes
    codecs.map { (codec, encoding) ->
        OffloadResult(codec, rates.mapNotNull { (rate, label) ->
            val format = AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()
            val supported = if (Build.VERSION.SDK_INT >= 33) {
                AudioManager.getDirectPlaybackSupport(format, attributes) and
                    AudioManager.DIRECT_PLAYBACK_OFFLOAD_SUPPORTED != 0
            } else {
                AudioManager.getPlaybackOffloadSupport(format, attributes) !=
                    AudioManager.PLAYBACK_OFFLOAD_NOT_SUPPORTED
            }
            label.takeIf { supported }
        })
    }
}
