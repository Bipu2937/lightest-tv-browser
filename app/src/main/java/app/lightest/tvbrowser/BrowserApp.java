package app.lightest.tvbrowser;

import android.app.Application;
import android.os.Build;
import android.webkit.WebView;

/**
 * Process-wide singletons. The ":private" process (API 28+) runs private tabs with their own
 * WebView data directory, so cookies/storage there never touch the normal browser profile.
 */
public final class BrowserApp extends Application {
    public static boolean privateProcess;
    public static Prefs prefs;
    public static Store store;
    public static FilterManager filters;

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 28) {
            String proc = Application.getProcessName();
            if (proc != null && proc.endsWith(":private")) {
                privateProcess = true;
                WebView.setDataDirectorySuffix("private"); // must run before any WebView exists
            }
        }
        // Below API 28 there is no separate private process; private tabs run in-process.
        prefs = new Prefs(this, !privateProcess);
        store = new Store(this);
        filters = new FilterManager(this);
    }

    /** True when private tabs get a fully separate cookie/storage jar on this device. */
    public static boolean isolatedPrivateSupported() {
        return Build.VERSION.SDK_INT >= 28;
    }
}
