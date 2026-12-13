package app.plait.scan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.plait.design.PlaitIcon

/** Keeps a packet capture going while another app is in front, with a notification that says so and stops it. */
class CaptureService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var run = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val name = intent?.getStringExtra(NAME)
        if (intent?.action == STOP || name == null) {
            CaptureSession.stop()
            if (CaptureSession.current?.running != true) stopSelf()
            return START_NOT_STICKY
        }
        val on = CaptureInterface(name, intent.getStringExtra(LABEL) ?: name)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Packet capture", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(PlaitIcon.Lan)
            .setContentTitle("Capturing packets")
            .setContentText(on.label)
            .setOngoing(true)
            .setUsesChronometer(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, PlaitIcon.Stop), "Stop",
                PendingIntent.getService(this, 1, Intent(this, CaptureService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, notification)
        val mine = ++run
        CaptureSession.start(this, on) { main.post { if (mine == run) stopSelf() } }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        CaptureSession.stop()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "capture"
        private const val STOP = "app.plait.scan.STOP_CAPTURE"
        private const val NAME = "name"
        private const val LABEL = "label"

        fun start(ctx: Context, on: CaptureInterface) {
            ctx.startForegroundService(Intent(ctx, CaptureService::class.java).putExtra(NAME, on.name).putExtra(LABEL, on.label))
        }
    }
}
