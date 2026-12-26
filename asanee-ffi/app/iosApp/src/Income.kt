package com.asanee.ios

import com.asanee.app.incomeNotice
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.BackgroundTasks.BGAppRefreshTaskRequest
import platform.BackgroundTasks.BGTaskScheduler
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSUUID
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationWillEnterForegroundNotification
import platform.UIKit.UIBackgroundTaskInvalid
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter

/** Also in Info.plist, without which iOS refuses it. */
private const val TASK = "com.krittakrub.asanee.income"
private const val SOONEST = 15 * 60.0
/** Seconds a look needs before iOS stops the app. */
private const val LAST_LOOK = 3.0

private val scope = MainScope()

/**
 * Tells about income while the app is closed, without a server that could push. iOS gives about half a minute after
 * the app is left, and from then on wakes it when it sees fit, which may be hours apart. To be called before the app
 * has finished launching.
 */
fun watchForIncome() {
    BGTaskScheduler.sharedScheduler.registerForTaskWithIdentifier(TASK, usingQueue = null) { task ->
        if (task == null) return@registerForTaskWithIdentifier
        core.note("woken by iOS")
        if (core.prefs().notify) askToBeWoken()
        var ended = false
        fun end(ok: Boolean) {
            if (ended) return
            ended = true
            core.note("woken: done, ok=$ok")
            task.setTaskCompletedWithSuccess(ok)
        }
        val look = scope.launch { end(look()) }
        task.expirationHandler = { scope.launch { look.cancel(); end(false) } }
    }
    val center = NSNotificationCenter.defaultCenter
    var watch: Job? = null
    center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { watch = scope.launch { lookAfterLeaving() } }
    center.addObserverForName(UIApplicationWillEnterForegroundNotification, null, null) { watch?.cancel() }
}

@OptIn(ExperimentalForeignApi::class)
private fun askToBeWoken() {
    val request = BGAppRefreshTaskRequest(TASK).apply { earliestBeginDate = NSDate.dateWithTimeIntervalSinceNow(SOONEST) }
    // Refused on a simulator, and where the user has turned background refresh off.
    memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        if (!BGTaskScheduler.sharedScheduler.submitTaskRequest(request, error.ptr)) core.note("iOS will not wake the app: ${error.value?.localizedDescription}")
    }
}

/** Someone who shows a QR and turns to another app is told when it is paid. */
private suspend fun lookAfterLeaving() {
    if (!core.prefs().notify) return
    askToBeWoken()
    val app = UIApplication.sharedApplication
    var lease = UIBackgroundTaskInvalid
    fun release() {
        if (lease != UIBackgroundTaskInvalid) app.endBackgroundTask(lease)
        lease = UIBackgroundTaskInvalid
    }
    // Written here, because iOS stops the app as soon as the lease is given back.
    lease = app.beginBackgroundTaskWithName("income") { core.note("left: iOS took the time away"); release() }
    core.note("left")
    noteSettings()
    try {
        while (true) {
            delay(4_000)
            if (lease == UIBackgroundTaskInvalid) return
            val time = app.backgroundTimeRemaining
            core.note("left: ${time.toInt()} s remain")
            if (time < LAST_LOOK) return
            look()
        }
    } finally {
        release()
    }
}

/** Statuses in Apple's numbers: permission 2 is granted, and 1 means off, 2 on for the ways to show a notice. */
private fun noteSettings() = UNUserNotificationCenter.currentNotificationCenter().getNotificationSettingsWithCompletionHandler { s ->
    if (s != null) core.note("notices: permission ${s.authorizationStatus}, banner ${s.alertSetting}, lock screen ${s.lockScreenSetting}, list ${s.notificationCenterSetting}")
}

private suspend fun look(): Boolean {
    val notice = withContext(Dispatchers.IO) { runCatching { incomeNotice(core) } }.getOrElse { core.note("look: broke, $it"); return false } ?: return true
    val content = UNMutableNotificationContent().apply {
        setTitle(notice.title)
        setBody(notice.text)
        setSound(UNNotificationSound.defaultSound)
    }
    UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(UNNotificationRequest.requestWithIdentifier(NSUUID().UUIDString, content, null)) { error ->
        core.note(if (error == null) "notice: iOS took it" else "notice: iOS refused it, ${error.localizedDescription}")
    }
    return true
}
