package app.plait.batterylab

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lets adb read the logs without root or a debuggable build. Only the shell (adb) and root may open them:
 *
 *   adb shell content read --uri content://app.plait.batterylab.logs/drain.csv   (every reading and change, raw)
 *   adb shell content read --uri content://app.plait.batterylab.logs/runs.csv    (the Drain tab's runs, newest first)
 */
class LogProvider : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val caller = Binder.getCallingUid()
        if (caller != Process.SHELL_UID && caller != Process.ROOT_UID && caller != Process.myUid()) {
            throw SecurityException("Battery Lab logs are for adb only")
        }
        val context = requireNotNull(context)
        val file = when (uri.lastPathSegment) {
            "drain.csv" -> File(context.filesDir, "drain.csv").also { if (!it.exists()) it.createNewFile() }
            "runs.csv" -> File(context.cacheDir, "runs.csv").also { it.writeText(runsCsv(DrainLog.runs(context))) }
            else -> throw IllegalArgumentException("Unknown log: $uri (drain.csv or runs.csv)")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun runsCsv(runs: List<Run>): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val out = StringBuilder("start,end,hours,readings,used_mah,used_pct,avg_ma,pct_per_h,screen_off_ma,screen_off_h,after,active\n")
        for (r in runs) {
            val off = r.screenOff
            out.append(time.format(Date(r.start.wall))).append(',')
                .append(time.format(Date(r.end.wall))).append(',')
                .append("%.2f".format(Locale.US, r.hours)).append(',')
                .append(r.samples.size).append(',')
                .append("%.0f".format(Locale.US, r.usedMah)).append(',')
                .append(r.start.level - r.end.level).append(',')
                .append("%.0f".format(Locale.US, r.averageMa)).append(',')
                .append("%.1f".format(Locale.US, r.percentPerHour)).append(',')
                .append(off?.let { "%.0f".format(Locale.US, it.first) }.orEmpty()).append(',')
                .append(off?.let { "%.2f".format(Locale.US, it.second) }.orEmpty()).append(',')
                .append(r.after?.text.orEmpty().replace(',', ';')).append(',')
                .append(r.after?.active.orEmpty().joinToString(";")).append('\n')
        }
        return out.toString()
    }

    override fun getType(uri: Uri) = "text/csv"
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
