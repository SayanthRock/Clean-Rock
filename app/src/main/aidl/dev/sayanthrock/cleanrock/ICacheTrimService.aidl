package dev.sayanthrock.cleanrock;

/**
 * Runs inside the Shizuku shell process (uid 2000). The shell holds
 * CLEAR_APP_CACHE, so Android's own "pm trim-caches" really clears every
 * app's cache there. It can also read the screen layout (uiautomator
 * dump) and tap (input tap), which powers the auto-touch clear:
 * Storage -> Clear cache, tapped by the phone itself.
 * Returns "exitCode|output".
 */
interface ICacheTrimService {
    String trimCaches() = 1;
    String dumpUi() = 2;
    String tap(int x, int y) = 3;
    String pressBack() = 4;
    String openAppInfo(String pkg) = 5;
    String swipe(int x1, int y1, int x2, int y2) = 6;
    void destroy() = 16777114;
}
