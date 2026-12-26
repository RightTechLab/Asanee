package com.krittakrub.asanee

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.asanee.app.AppDirs
import com.asanee.app.KeystoreSecrets
import com.asanee.app.Notice
import com.asanee.app.incomeNotice
import com.asanee.app.t
import com.asanee.ffi.Asanee
import kotlin.concurrent.thread

private var core: Asanee? = null
private val opening = Any()

/** One for the process: opening the ledger again would take a payment being sent for one that was cut off. */
internal fun openCore(context: Context): Asanee = synchronized(opening) {
    core ?: run {
        AppDirs.data = context.filesDir.absolutePath
        Asanee.open("${AppDirs.data}/asanee.db", KeystoreSecrets(context.applicationContext)).also { core = it }
    }
}

/** Tells about income while the app is closed, without a server that could push. Android runs it every 15 minutes at best. */
class IncomeJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            // Unreachable now is no reason to hurry: the next run looks again.
            runCatching {
                val core = openCore(this)
                core.note("woken by Android")
                runCatching { incomeNotice(core)?.let { show(it); core.note("notice: shown, allowed=${getSystemService(NotificationManager::class.java).areNotificationsEnabled()}") } }
                    .onFailure { core.note("look: broke, $it") }
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    private fun show(notice: Notice) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, t("เงินเข้า", "Money received"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val shown = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notice).setContentTitle(notice.title).setContentText(notice.text)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE)).setAutoCancel(true).build()
        manager.notify(System.currentTimeMillis().toInt(), shown)
    }

    companion object {
        private const val CHANNEL = "income"
        private const val ID = 1

        fun schedule(context: Context, on: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!on) return jobs.cancel(ID)
            // Scheduling again would start its 15 minutes over each time the app opens.
            if (jobs.getPendingJob(ID) != null) return
            val job = JobInfo.Builder(ID, ComponentName(context, IncomeJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(JobInfo.getMinPeriodMillis()).setPersisted(true)
            jobs.schedule(job.build())
        }
    }
}
