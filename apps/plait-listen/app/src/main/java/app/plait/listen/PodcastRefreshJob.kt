package app.plait.listen

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal object PodcastSchedule {
    private const val JOB_ID = 30
    private const val HOURS = "podcastRefreshHours"
    val intervals = listOf(1, 3, 6, 12, 24)

    private fun preferences(context: Context) = context.getSharedPreferences("library", Context.MODE_PRIVATE)
    fun hours(context: Context) = preferences(context).getInt(HOURS, 6)
    fun setHours(context: Context, hours: Int) {
        require(hours in intervals)
        preferences(context).edit().putInt(HOURS, hours).apply()
    }

    fun update(context: Context, subscribed: Boolean, force: Boolean) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (!subscribed) {
            jobs.cancel(JOB_ID)
        } else if (force || jobs.getPendingJob(JOB_ID) == null) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, PodcastRefreshJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPeriodic(hours(context) * 3_600_000L)
                .setPersisted(true)
                .build()
            if (jobs.schedule(job) != JobScheduler.RESULT_SUCCESS) Log.w("Podcasts", "Could not schedule feed refresh")
        }
    }
}

class PodcastRefreshJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var refresh: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val network = params.network ?: return false
        refresh = scope.launch {
            val retry = try {
                PodcastRepository.get(this@PodcastRefreshJob).refresh(network) > 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Podcasts", "Feed refresh failed")
                true
            }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        refresh?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
