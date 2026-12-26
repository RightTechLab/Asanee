package com.asanee.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.asanee.ffi.Theme

enum class Auth {
    Passed,
    /** Cancelled or not recognised. */
    Refused,
    /** The device has neither a biometric nor a passcode, so nothing was checked. */
    NotSetUp,
}

enum class CameraProblem { Denied, Missing }

/** What the app needs from the phone. */
interface Platform {
    val reduceMotion: Boolean

    suspend fun authenticate(reason: String): Auth

    /** `expiresAt` is in Unix seconds, for text that is useless after it. */
    fun copy(text: String, expiresAt: Long? = null)
    fun paste(): String?

    /** Empties the clipboard if it still holds what [paste] last gave. */
    fun clearPasted()
    fun openUrl(url: String)
    fun openAppSettings()

    /** Keeps a screen that shows a password or a token out of screenshots, where the system allows that. */
    fun setSecret(on: Boolean)

    /** Whether notices may be shown, asking the user if nobody has yet. */
    suspend fun allowNotices(): Boolean

    /** Whether swiping the app away ends the looking for income until it is opened again. */
    val closingStopsNotices: Boolean

    /** Looks for income while the app is closed, as often as the system lets it. */
    fun watchIncome(on: Boolean)

    /** For what the system draws: the clock over the app, the keyboard, its own questions. */
    fun showTheme(theme: Theme)

    /** The camera picture, asking for permission first. Reports each QR it reads. */
    @Composable
    fun Camera(modifier: Modifier, onText: (String) -> Unit, onProblem: (CameraProblem) -> Unit)
}
