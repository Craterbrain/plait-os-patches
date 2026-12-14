package app.plait.listen

import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.json.JSONException
import org.xmlpull.v1.XmlPullParserException

internal fun seededMutations(seed: Int, fixture: ByteArray, parse: (ByteArray) -> Unit) {
    val random = Random(seed)
    val worker = Executors.newSingleThreadExecutor { task -> Thread(task, "parser-audit").apply { isDaemon = true } }
    try {
        repeat(2_000) { index ->
            val bytes = when (index % 3) {
                0 -> fixture.copyOf(random.nextInt(fixture.size))
                1 -> fixture.copyOf().apply {
                    repeat(1 + random.nextInt(8)) {
                        val offset = random.nextInt(size)
                        this[offset] = (this[offset].toInt() xor (1 shl random.nextInt(8))).toByte()
                    }
                }
                else -> fixture.copyOf().apply {
                    val start = if (index % 2 == 0) random.nextInt(minOf(128, size)) else random.nextInt(size)
                    repeat(minOf(4, size - start)) { this[start + it] = random.nextInt(256).toByte() }
                }
            }
            val result = worker.submit(Callable { parse(bytes) })
            try {
                result.get(1, TimeUnit.SECONDS)
            } catch (e: java.util.concurrent.ExecutionException) {
                throw AssertionError("Seed $seed, mutation $index", e.cause)
            } catch (e: java.util.concurrent.TimeoutException) {
                result.cancel(true)
                throw AssertionError("Seed $seed, mutation $index exceeded the per-input deadline", e)
            }
        }
    } finally {
        worker.shutdownNow()
    }
}

internal fun refuseInvalidInput(parse: () -> Unit) {
    try {
        parse()
    } catch (_: IOException) {
        // Media and I/O parser rejection.
    } catch (_: JSONException) {
        // Malformed JSON or missing mandatory fields.
    } catch (_: XmlPullParserException) {
        // Malformed XML.
    }
}
