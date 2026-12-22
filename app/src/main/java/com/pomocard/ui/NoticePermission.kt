package com.pomocard.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.pomocard.Notices

/** Asks to show notifications if needed. Nothing waits for the answer, and Android stops asking after two refusals. */
@Composable
fun rememberNoticePermission(): () -> Unit {
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(RequestPermission()) {}
    return { if (!Notices.allowed(context) && Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
}
