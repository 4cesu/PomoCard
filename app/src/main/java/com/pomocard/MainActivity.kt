package com.pomocard

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.pomocard.cloud.SyncWorker
import com.pomocard.ui.PomocardUi

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as PomocardApp
        setContent { PomocardUi(app) }
    }

    override fun onStart() {
        super.onStart()
        SyncWorker.start(this)
    }

    override fun onStop() {
        SyncWorker.start(this)
        super.onStop()
    }
}
