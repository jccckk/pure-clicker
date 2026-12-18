package com.pure.clicker.shizuku;

interface IShizukuClickService {
    void destroy() = 16777114;
    int getUid() = 1;
    boolean injectTap(float x, float y, long durationMs) = 2;
    boolean injectSwipe(float x1, float y1, float x2, float y2, long durationMs) = 3;
    boolean injectMultiTouch(in float[] xs, in float[] ys, long durationMs) = 4;
    boolean injectKeyEvent(int keyCode) = 5;
    boolean grantPermissionsAndEnableA11y(String packageName, String serviceComponent) = 6;
    boolean startTouchRecording() = 7;
    String drainRecordedGestures() = 8;
    void stopTouchRecording() = 9;
    oneway void abortActiveGesture() = 10;
}
