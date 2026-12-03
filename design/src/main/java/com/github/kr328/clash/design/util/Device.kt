package com.github.kr328.clash.design.util

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.core.content.getSystemService

fun Context.isTelevision(): Boolean {
    val uiMode = getSystemService<UiModeManager>()?.currentModeType
    if (uiMode == Configuration.UI_MODE_TYPE_TELEVISION) {
        return true
    }
    return packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
}
