package com.pomocard

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.pomocard.cloud.SyncWorker
import com.pomocard.ui.PomocardUi
import com.pomocard.update.UpdateWorker

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as PomocardApp
        UpdateWorker.plan(this)
        // Not again after turning the phone.
        if (savedInstanceState == null) app.updater.checkQuietly()
        setContent { PomocardUi(app) }
    }

    override fun onStart() {
        super.onStart()
        Notices.clearUpdate(this)
        SyncWorker.start(this)
    }

    override fun onStop() {
        SyncWorker.start(this)
        super.onStop()
    }
}
