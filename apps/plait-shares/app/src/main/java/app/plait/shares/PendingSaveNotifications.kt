package app.plait.shares

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.job.JobWorkItem
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

internal object PendingSaveNotifications {
    const val RETRY = "app.plait.shares.RETRY_SAVE"
    const val DISCARD = "app.plait.shares.DISCARD_SAVE"
    private const val CHANNEL = "pending_saves"
    private const val NOTIFICATION_ID = 1
    private const val TAG = "SharesPendingSave"

    fun store(context: Context) = PendingSaveStore(File(context.filesDir, "pending-saves"))

    fun retain(context: Context, share: Share, path: String, name: String, scratch: File) {
        val save = store(context).retain(scratch, share.id, share.title, path, name, destination(share))
        show(context, save)
    }

    fun restore(context: Context) {
        store(context).all().forEach { show(context, it) }
    }

    fun act(context: Context, action: String?, id: String) {
        val store = store(context)
        if (action == DISCARD) {
            store.discard(id)
            dismiss(context, id)
        } else if (action == RETRY) {
            when (val result = store.retry(id) { save, file ->
                val share = ShareStore.get(context, save.shareId)
                if (share == null || destination(share) != save.destination) {
                    throw IOException("The saved share's destination changed")
                }
                val path = documentPath("${share.id}/${save.path}")?.takeIf { it.isNotEmpty() }
                    ?: throw IOException("Invalid pending-save path")
                retryPendingUpload(share, path, file)
            }) {
                PendingSaveStore.Retry.Missing, PendingSaveStore.Retry.Saved -> dismiss(context, id)
                is PendingSaveStore.Retry.Failed -> {
                    Log.w(TAG, "Pending upload failed", result.cause)
                    show(context, result.save)
                }
            }
        }
    }

    private fun destination(share: Share): String = with(share.server) {
        listOf(protocol.name, host, port.toString(), tls.toString(), login.user, share.name).joinToString("\u0000")
    }

    private fun dismiss(context: Context, id: String) {
        context.getSystemService(NotificationManager::class.java).cancel(id, NOTIFICATION_ID)
    }

    private fun show(context: Context, save: PendingSave) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            context.getString(R.string.pending_saves_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val text = context.getString(if (save.retryFailed) R.string.pending_save_retry_failed else R.string.pending_save_kept)
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(app.plait.design.R.drawable.ps_lan)
            .setContentTitle(context.getString(R.string.pending_save_title, save.name, save.shareTitle))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setWhen(save.time)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.pending_save_retry),
                operation(context, save.id, RETRY)).build())
            .addAction(Notification.Action.Builder(null, context.getString(R.string.pending_save_discard),
                operation(context, save.id, DISCARD)).build())
            .build()
        try {
            manager.notify(save.id, NOTIFICATION_ID, notification)
        } catch (failure: SecurityException) {
            // Permission may have been revoked after the check. The copy is already durable.
            Log.w(TAG, "Could not notify about pending save", failure)
        }
    }

    private fun operation(context: Context, id: String, action: String): PendingIntent =
        PendingIntent.getBroadcast(context, 0,
            Intent(context, PendingSaveReceiver::class.java).setAction(action)
                .setData(Uri.fromParts("plait-pending-save", id, null)),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

class PendingSaveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED) {
            val pending = goAsync()
            Thread {
                try {
                    PendingSaveNotifications.restore(app)
                } finally {
                    pending.finish()
                }
            }.start()
            return
        }

        if (action != PendingSaveNotifications.RETRY && action != PendingSaveNotifications.DISCARD) return
        val id = intent.data?.schemeSpecificPart ?: return
        val job = JobInfo.Builder(31020, ComponentName(app, PendingSaveJob::class.java)).build()
        val work = JobWorkItem(Intent().setAction(action).putExtra(PendingSaveJob.EXTRA_ID, id))
        if (app.getSystemService(JobScheduler::class.java).enqueue(job, work) != JobScheduler.RESULT_SUCCESS) {
            Log.w("SharesPendingSave", "Could not schedule pending-save operation")
        }
    }
}

/** Notification actions can outlast a broadcast timeout while a remote server is slow. */
class PendingSaveJob : JobService() {
    @Volatile private var active: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        active = params
        worker.execute {
            var drained = false
            try {
                while (active === params) {
                    val work = params.dequeueWork()
                    if (work == null) {
                        // The scheduler finishes a job once all queued work has been drained.
                        drained = true
                        break
                    }
                    val id = work.intent.getStringExtra(EXTRA_ID)
                    try {
                        if (id != null) PendingSaveNotifications.act(applicationContext, work.intent.action, id)
                    } catch (failure: Exception) {
                        Log.w("SharesPendingSave", "Could not finish pending-save operation", failure)
                    }
                    if (active === params) params.completeWork(work)
                }
            } catch (failure: Exception) {
                Log.w("SharesPendingSave", "Could not process pending-save work queue", failure)
            } finally {
                Handler(Looper.getMainLooper()).post {
                    if (active === params) {
                        active = null
                        if (!drained) jobFinished(params, true)
                    }
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active = null
        return true
    }

    companion object {
        internal const val EXTRA_ID = "pendingSaveId"
        private val worker = Executors.newSingleThreadExecutor()
    }
}
