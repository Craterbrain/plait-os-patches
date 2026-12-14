package app.plait.listen

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Retry durable listening changes when a connection is available, even if the activity has closed. */
class AbsSyncJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val work = JobRuns()

    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.jobId
        val task = scope.launch(start = CoroutineStart.LAZY) {
            val retry = try {
                val repository = ServerRepository.get(this@AbsSyncJob)
                if (id == MUSIC_ID || id == MUSIC_NOW_ID) repository.syncKeptMusic() else repository.flushPending()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                true
            }
            work.remove(id)
            jobFinished(params, retry)
        }
        work.start(id, task)
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work.stop(params.jobId)
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 23048
        private const val MUSIC_ID = 23049
        private const val MUSIC_NOW_ID = 23050

        internal fun scheduleMusicDownloads(context: Context, immediate: Boolean = false) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (immediate && scheduler.getPendingJob(MUSIC_NOW_ID) == null) {
                scheduler.schedule(JobInfo.Builder(MUSIC_NOW_ID, ComponentName(context, AbsSyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setPersisted(true).build())
            }
            if (scheduler.getPendingJob(MUSIC_ID) != null) return
            scheduler.schedule(JobInfo.Builder(MUSIC_ID, ComponentName(context, AbsSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                .setPeriodic(6 * 60 * 60 * 1000L)
                .setPersisted(true)
                .build())
        }

        internal fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(ID) != null) return
            scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, AbsSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build())
        }
    }
}


// Owned by the JobService main thread.
internal class JobRuns {
    private val jobs = mutableMapOf<Int, Job>()

    fun start(id: Int, task: Job) {
        jobs.put(id, task)?.cancel()
        task.start()
    }

    fun remove(id: Int) { jobs.remove(id) }
    fun stop(id: Int) { jobs.remove(id)?.cancel() }
}
