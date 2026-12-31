package com.alad.app.core.audio.shizuku

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

data class ShizukuStatusSnapshot(
    val label: String,
    val isAvailable: Boolean,
    val hasPermission: Boolean
)

object ShizukuHelper {
    const val PERMISSION_REQUEST_CODE = 10042

    @Volatile
    private var cachedSnapshot: ShizukuStatusSnapshot = ShizukuStatusSnapshot(
        label = "Shizuku Not Running",
        isAvailable = false,
        hasPermission = false
    )

    fun isAvailable(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasPermission(): Boolean = refreshStatusSnapshot().hasPermission

    fun requestPermission(requestCode: Int = PERMISSION_REQUEST_CODE): Boolean {
        if (!isAvailable()) return false
        return try {
            if (Shizuku.isPreV11()) return false
            Shizuku.requestPermission(requestCode)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Returns the last-known Shizuku status without performing any synchronous Binder IPC.
     */
    fun cachedStatusSnapshot(): ShizukuStatusSnapshot = cachedSnapshot

    /**
     * Queries Shizuku binder once (call off main thread) and refreshes the cached snapshot.
     */
    fun refreshStatusSnapshot(): ShizukuStatusSnapshot {
        val available = isAvailable()
        val granted = if (available) {
            try {
                !Shizuku.isPreV11() &&
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
        val label = when {
            granted -> "Shizuku Ready"
            available -> "Shizuku Needs Permission"
            else -> "Shizuku Not Running"
        }
        val snapshot = ShizukuStatusSnapshot(
            label = label,
            isAvailable = available,
            hasPermission = granted
        )
        cachedSnapshot = snapshot
        return snapshot
    }

    fun statusLabel(): String = refreshStatusSnapshot().label
}
