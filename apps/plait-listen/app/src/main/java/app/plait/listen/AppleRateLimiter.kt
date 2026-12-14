package app.plait.listen

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** All Apple search and lookup requests use the same serial gate. Cached responses bypass it. */
internal class AppleRateLimiter(
    private val now: () -> Long,
    private val wait: suspend (Long) -> Unit,
    private val spacing: Long = 3_100L,
) {
    private val requests = Mutex()
    private var next = Long.MIN_VALUE

    suspend fun <T> request(send: suspend ((Long?) -> Unit) -> T): T = requests.withLock {
        val time = now()
        if (next > time) wait(next - time)
        next = now() + spacing
        send { retryAfter ->
            val delay = (retryAfter ?: 60_000L).coerceAtLeast(60_000L)
            val at = now()
            next = maxOf(next, (at + delay.coerceAtMost(Long.MAX_VALUE - at)))
        }
    }
}
