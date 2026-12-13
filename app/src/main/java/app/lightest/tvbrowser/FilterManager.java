package app.lightest.tvbrowser;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import app.lightest.tvbrowser.core.AdBlockEngine;
import app.lightest.tvbrowser.core.HostSet;
import app.lightest.tvbrowser.core.ListParser;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Owns the ad-block engine: loads the bundled index and can refresh it from the network. */
public final class FilterManager {
    public static final String DEFAULT_LIST =
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts";

    public interface UpdateCb { void done(boolean ok, String message); }

    public final AdBlockEngine engine = new AdBlockEngine();
    private final Context app;
    private final File userIndex;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean updating;

    public FilterManager(Context c) {
        app = c.getApplicationContext();
        userIndex = new File(app.getFilesDir(), "blocklist.bin");
        new Thread(new Runnable() { @Override public void run() { load(); } }, "filters-load").start();
    }

    private void load() {
        HostSet set = null;
        if (userIndex.isFile()) {
            try (InputStream in = new BufferedInputStream(new FileInputStream(userIndex), 1 << 16)) {
                set = HostSet.readFrom(in);
            } catch (IOException e) {
                userIndex.delete();
            }
        }
        if (set == null) {
            try (InputStream in = new BufferedInputStream(app.getAssets().open("blocklist.bin"), 1 << 16)) {
                set = HostSet.readFrom(in);
            } catch (IOException ignored) { }
        }
        if (set != null) engine.setHosts(set);
    }

    public boolean isUpdating() { return updating; }

    /** Downloads the default list (plus the user's custom list, if set) and swaps it in. */
    public void update(final String customUrl, final UpdateCb cb) {
        if (updating) return;
        updating = true;
        new Thread(new Runnable() {
            @Override public void run() {
                boolean ok = false;
                String msg;
                try {
                    HostSet.Builder b = new HostSet.Builder();
                    int n = download(DEFAULT_LIST, b);
                    if (customUrl != null && customUrl.startsWith("https://")) n += download(customUrl, b);
                    if (n < 1000) throw new IOException("List looked empty (" + n + " entries)");
                    HostSet set = b.build();
                    File tmp = new File(app.getFilesDir(), "blocklist.tmp");
                    try (FileOutputStream out = new FileOutputStream(tmp)) { set.writeTo(out); }
                    if (!tmp.renameTo(userIndex)) throw new IOException("Could not save list");
                    engine.setHosts(set);
                    ok = true;
                    msg = "Updated: " + set.size() + " domains";
                } catch (Exception e) {
                    msg = "Update failed: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                }
                updating = false;
                final boolean fok = ok;
                final String fmsg = msg;
                ui.post(new Runnable() { @Override public void run() { if (cb != null) cb.done(fok, fmsg); } });
            }
        }, "filters-update").start();
    }

    private int download(String url, HostSet.Builder b) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "LightestBrowser");
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                return ListParser.parse(in, b);
            }
        } finally {
            c.disconnect();
        }
    }
}
