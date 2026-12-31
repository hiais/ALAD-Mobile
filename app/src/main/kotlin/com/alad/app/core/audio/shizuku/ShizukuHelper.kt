package com.alad.app.core.audio.shizuku

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

object ShizukuHelper {
    const val PERMISSION_REQUEST_CODE = 10042

    @Volatile
    private var cachedHasPermission: Boolean = false

    @Volatile
    private var cachedStatusLabel: String = "Shizuku Not Running"

    fun isAvailable(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun hasPermission(): Boolean {
        if (!isAvailable()) {
            cachedHasPermission = false
            return false
        }
        val granted = try {
            if (Shizuku.isPreV11()) {
                false
            } else {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            }
        } catch (_: Throwable) {
            false
        }
        cachedHasPermission = granted
        return granted
    }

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
    fun cachedStatusSnapshot(): Pair<String, Boolean> = cachedStatusLabel to cachedHasPermission

    /**
     * Queries Shizuku binder once (call off main thread) and refreshes the cached snapshot.
     */
    fun refreshStatusSnapshot(): Pair<String, Boolean> {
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
        cachedHasPermission = granted
        cachedStatusLabel = label
        return label to granted
    }

    fun statusLabel(): String = refreshStatusSnapshot().first
}
