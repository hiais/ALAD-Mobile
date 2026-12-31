package com.alad.app.core.audio.shizuku;

import android.os.ParcelFileDescriptor;

interface IShizukuAudioCapture {
    // Shizuku reserved transaction code so unbindUserService(..., remove=true) cleanly terminates the process
    void destroy() = 16777114;
    ParcelFileDescriptor startCapture(int excludeUid, int sampleRate) = 1;
    void stopCapture() = 2;
    ParcelFileDescriptor startCaptureEx(int excludeUid, int sampleRate, int channelCount, boolean loopBackOnly) = 3;
}
