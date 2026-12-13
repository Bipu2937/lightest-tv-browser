package app.lightest.tvbrowser;

import android.os.Bundle;

/** Plain tab record. Only the active tab has a live WebView; the rest are just this. */
final class Tab {
    final int id;
    final boolean incognito;
    String url = "";
    String title = "";
    Bundle state;          // WebView.saveState() snapshot while the tab is in the background
    boolean desktop;
    boolean loading;
    boolean canBack, canForward;
    int blocked;
    Tab parent;

    Tab(int id, boolean incognito) { this.id = id; this.incognito = incognito; }

    String label() {
        if (title != null && !title.isEmpty()) return title;
        if (url != null && !url.isEmpty() && !app.lightest.tvbrowser.core.UrlUtils.isInternal(url)) return url;
        return "New tab";
    }
}
