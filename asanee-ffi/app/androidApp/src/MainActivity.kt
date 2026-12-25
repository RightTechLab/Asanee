package com.krittakrub.asanee

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import com.asanee.app.AndroidPlatform
import com.asanee.app.App
import com.asanee.app.AppState

class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = appState ?: open().also { appState = it }
        (app.platform as AndroidPlatform).activity = this
        setContent { App(app) }
    }

    override fun onDestroy() {
        // A rotation keeps the prompt, which then answers to the next activity.
        if (!isChangingConfigurations) (appState?.platform as? AndroidPlatform)?.closed(this)
        super.onDestroy()
    }

    private fun open() = AppState(openCore(this), AndroidPlatform(applicationContext) { on -> IncomeJob.schedule(applicationContext, on) })

    private companion object {
        /** Of the process, not the activity: a payment under way must still have somewhere to report. */
        var appState: AppState? = null
    }
}
