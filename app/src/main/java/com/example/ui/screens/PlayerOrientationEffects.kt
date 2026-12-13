package com.example.ui.screens

import android.content.Context
import android.content.pm.ActivityInfo
import android.hardware.SensorManager
import android.view.OrientationEventListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.example.util.findActivity

@Composable
internal fun PlayerOrientationEffects(
    context: Context,
    isTablet: Boolean,
    getManualOrientationLock: () -> Int?,
    onClearManualOrientationLock: () -> Unit
) {
    // Hardware accelerometer orientation tracking with zero Binder IPC overhead
    DisposableEffect(isTablet) {
        val act = context.findActivity()
        if (!isTablet && act != null) {
            var currentAppliedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            val orientationListener = object : OrientationEventListener(act, SensorManager.SENSOR_DELAY_NORMAL) {
                override fun onOrientationChanged(orientation: Int) {
                    if (orientation == ORIENTATION_UNKNOWN) return

                    // Wide deadbands (hysteresis) to prevent flickering near transitions
                    val isPhysicalLandscape = (orientation in 70..110) || (orientation in 250..290)
                    val isPhysicalPortrait = (orientation in 345..360) || (orientation in 0..15)

                    if (isPhysicalLandscape) {
                        if (getManualOrientationLock() != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
                            if (currentAppliedOrientation != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                                currentAppliedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                            }
                        }
                    } else if (isPhysicalPortrait) {
                        onClearManualOrientationLock()
                        if (currentAppliedOrientation != ActivityInfo.SCREEN_ORIENTATION_USER) {
                            currentAppliedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
                            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
                        }
                    }
                }
            }
            if (orientationListener.canDetectOrientation()) {
                orientationListener.enable()
            }
            onDispose {
                orientationListener.disable()
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        } else {
            onDispose { }
        }
    }
}
