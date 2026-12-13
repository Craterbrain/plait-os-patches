package app.loudness

import android.content.Context
import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlin.math.sqrt

/**
 * The loudness chain: a 15-band EQ, gain, and a limiter to reduce clipping. With the EQ
 * on, the gain is folded into the band gains (one stage); with it off, it moves to the input gain.
 * Runs in Android's own DynamicsProcessing effect inside the audio HAL; this app only configures it.
 */
object Boost {
    const val MAX_GAIN_DB = 11f
    const val BAND_RANGE_DB = 12f

    val CENTERS = floatArrayOf(
        25f, 40f, 63f, 100f, 160f, 250f, 400f, 630f, 1000f, 1600f, 2500f, 4000f, 6300f, 10000f, 16000f
    )

    const val CUSTOM = "Custom"

    /** Preset name to band gains in dB (one per entry in [CENTERS]). */
    val PRESETS: Map<String, FloatArray> = linkedMapOf(
        "Flat" to FloatArray(CENTERS.size),
        "Bone conduction" to floatArrayOf(4f, 4f, 4f, 3.5f, 3f, 2f, 0.5f, 0f, 0f, 0f, 0.5f, 1f, 1f, 0.5f, 0f),
        "Bass" to floatArrayOf(6f, 6f, 5f, 4f, 3f, 1.5f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
        "Treble" to floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 2f, 3f, 4f, 4.5f, 5f),
        "Vocal / podcast" to floatArrayOf(-3f, -3f, -2f, -1f, 0f, 1f, 2f, 3f, 3.5f, 3f, 2f, 1f, 0f, -1f, -2f),
        "Loudness" to floatArrayOf(5f, 4.5f, 4f, 3f, 1.5f, 0f, -1f, -1.5f, -1f, 0f, 1.5f, 3f, 4f, 4.5f, 4f),
        // Curve carried over from the old JamesDSP setup
        "JamesDSP (old)" to floatArrayOf(-1.91f, -2.04f, -3f, -3f, -0.5f, 1.5f, 3.5f, 3.5f, 3.5f, 3f, 2f, 1.5f, 0f, 0f, -1.5f),
    )

    private const val LIMITER_ATTACK_MS = 1f
    private const val LIMITER_RELEASE_MS = 89.5f
    private const val LIMITER_RATIO = 10f
    private const val LIMITER_THRESHOLD_DB = -0.1f

    private const val TAG = "LoudnessBoost"

    // ---- settings ----

    class Settings(
        val processing: Boolean,
        val eqOn: Boolean,
        val gainOn: Boolean,
        val gainDb: Float,
        val bands: FloatArray,
        val preset: String
    )

    private const val PREFS = "boost"

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val worker by lazy {
        Handler(HandlerThread(TAG).apply { start() }.looper)
    }
    private val pendingSave = Any()

    // The current settings and screen observers belong to the main thread.
    private var started = false
    private var current: Settings? = null
    private val observers = mutableSetOf<(Settings) -> Unit>()

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        worker.post {
            val settings = readSettings(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all)
            main.post { publish(settings) }
            applySettings(settings)
        }
    }

    fun observe(observer: (Settings) -> Unit) {
        observers.add(observer)
        current?.let(observer)
    }

    fun stopObserving(observer: (Settings) -> Unit) {
        observers.remove(observer)
    }

    internal fun readSettings(values: Map<String, *>): Settings {
        val gainDb = (values["gain_db"] as? Float)?.takeIf { it.isFinite() } ?: 0f
        return Settings(
            processing = values["processing"] as? Boolean ?: true,
            eqOn = values["eq_on"] as? Boolean ?: true,
            gainOn = values["gain_on"] as? Boolean ?: true,
            gainDb = gainDb.coerceIn(0f, MAX_GAIN_DB),
            bands = loadBands(values["bands"] as? String),
            preset = values["preset"] as? String ?: "Flat"
        )
    }

    private fun loadBands(saved: String?): FloatArray {
        val values = saved?.split(';')
        val bands = FloatArray(CENTERS.size)
        if (values?.size == bands.size) {
            for (i in bands.indices) {
                bands[i] = values[i].toFloatOrNull()?.takeIf { it.isFinite() }
                    ?.coerceIn(-BAND_RANGE_DB, BAND_RANGE_DB) ?: 0f
            }
        }
        return bands
    }

    internal fun encodeBands(bands: FloatArray): String = bands.joinToString(";")

    fun save(context: Context, settings: Settings) {
        val app = context.applicationContext
        // A drag can produce changes faster than disk and the audio service can handle them.
        // Each write contains the entire snapshot, so only the newest pending write is needed.
        worker.removeCallbacksAndMessages(pendingSave)
        worker.postAtTime({
            val saved = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("processing", settings.processing)
                .putBoolean("eq_on", settings.eqOn)
                .putBoolean("gain_on", settings.gainOn)
                .putFloat("gain_db", settings.gainDb)
                .putString("bands", encodeBands(settings.bands))
                .putString("preset", settings.preset)
                .commit()
            if (!saved) Log.e(TAG, "Could not save audio settings")
            applySettings(settings)
        }, pendingSave, SystemClock.uptimeMillis())
        publish(settings)
    }

    private fun publish(settings: Settings) {
        current = settings
        for (observer in observers.toList()) observer(settings)
    }

    // Effect ownership and callbacks stay on the worker for the life of the process.
    private var effect: DynamicsProcessing? = null
    private var requestedSettings: Settings? = null

    private fun applySettings(settings: Settings) {
        requestedSettings = settings
        try {
            if (!settings.processing) {
                releaseEffect()
                Log.i(TAG, "Processing off")
                return
            }
            val dp = effect ?: create().also { created ->
                effect = created
                created.setControlStatusListener { source, hasControl ->
                    if (hasControl && source === effect) requestedSettings?.let(::applySettings)
                }
            }
            if (!dp.hasControl()) return
            apply(dp, settings)
            Log.i(TAG, "Processing on, gain ${if (settings.gainOn) "+${settings.gainDb} dB" else "off"}, EQ ${if (settings.eqOn) settings.preset else "off"}")
        } catch (e: RuntimeException) {
            Log.e(TAG, "Could not configure DynamicsProcessing on the output mix", e)
            // Keep listening if another client took control during configuration.
            if (runCatching { effect?.hasControl() }.getOrNull() != false) {
                try {
                    releaseEffect()
                } catch (releaseError: RuntimeException) {
                    Log.e(TAG, "Could not release DynamicsProcessing", releaseError)
                }
            }
        }
    }

    private fun releaseEffect() {
        val previous = effect ?: return
        effect = null
        try {
            previous.setControlStatusListener(null)
        } finally {
            previous.release()
        }
    }

    /** DynamicsProcessing bands are defined by their upper cutoff; use the midpoint to the next centre. */
    internal fun cutoffHz(i: Int): Float =
        if (i == CENTERS.lastIndex) 20000f else sqrt(CENTERS[i] * CENTERS[i + 1])

    private fun create(): DynamicsProcessing {
        val config = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
            2,                   // stereo
            true, CENTERS.size,  // pre-EQ (in use so it can be switched on and off later)
            false, 0,            // no multiband compressor
            false, 0,            // no post-EQ
            true                 // limiter
        ).build()
        // Session 0 = the global output mix, so every app's playback goes through it
        return DynamicsProcessing(0, 0, config)
    }

    private fun apply(dp: DynamicsProcessing, s: Settings) {
        val gain = if (s.gainOn) s.gainDb else 0f
        val eq = DynamicsProcessing.Eq(true, s.eqOn, CENTERS.size)
        for (i in CENTERS.indices) {
            eq.setBand(i, DynamicsProcessing.EqBand(s.eqOn, cutoffHz(i), s.bands[i] + gain))
        }
        dp.setPreEqAllChannelsTo(eq)
        dp.setInputGainAllChannelsTo(if (s.eqOn) 0f else gain)
        dp.setLimiterAllChannelsTo(
            DynamicsProcessing.Limiter(
                true, true, 0,
                LIMITER_ATTACK_MS, LIMITER_RELEASE_MS, LIMITER_RATIO, LIMITER_THRESHOLD_DB, 0f
            )
        )
        val status = dp.setEnabled(true)
        check(status == AudioEffect.SUCCESS) { "Could not enable DynamicsProcessing (status $status)" }
    }
}
