package app.lightest.tvbrowser;

import android.content.Context;

final class Ui {
    private Ui() {}
    static final int BG = 0xFF111419;
    static final int PANEL = 0xFF1A1F28;
    static final int TEXT = 0xFFEEF1F6;
    static final int DIM = 0xFF9AA4B5;
    static final int ACCENT = 0xFFFB7A3C;
    static final int GOOD = 0xFF5BD08A;
    static final int TOOLBAR = 0xFF1B2029;
    static final int TOOLBAR_PRIVATE = 0xFF2E2150;

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}
