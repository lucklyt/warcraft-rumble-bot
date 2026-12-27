package com.rumblebot.android.shizuku;

import android.os.ParcelFileDescriptor;

interface IShellService {
    void destroy() = 16777114;
    boolean tap(int x, int y) = 1;
    boolean swipe(int x1, int y1, int x2, int y2, int durationMs) = 2;
    boolean motionEvent(String action, int x, int y) = 3;
    boolean keyEvent(int keyCode) = 4;
    boolean captureToFd(in ParcelFileDescriptor fd) = 5;
    boolean smoothMove(int x1, int y1, int x2, int y2, int durationMs) = 6;
    boolean forceStop(String packageName) = 7;
}
