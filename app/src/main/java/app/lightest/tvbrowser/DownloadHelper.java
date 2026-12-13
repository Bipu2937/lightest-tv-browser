package app.lightest.tvbrowser;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Thin wrapper over the system DownloadManager: no download service lives in our process. */
final class DownloadHelper {
    private DownloadHelper() {}

    static final class Item {
        long id;
        String title, mime;
        int status;
        long done, total;
    }

    static String fileName(String url, String cd, String mime) {
        return URLUtil.guessFileName(url, cd, mime);
    }

    static boolean supported(String url) {
        String s = url == null ? "" : url.toLowerCase(Locale.ROOT);
        return s.startsWith("http://") || s.startsWith("https://");
    }

    static String size(long bytes) {
        if (bytes <= 0) return "unknown size";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0);
    }

    /**
     * Queues a download. Uses the public Downloads folder when allowed, and falls back to the
     * app's own external folder if the system refuses (no storage permission on Android 6-9).
     * Returns the folder description for the confirmation toast, or null on failure.
     */
    static String enqueue(Context c, String url, String ua, String cd, String mime, boolean publicDir) {
        try {
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return null;
            String name = fileName(url, cd, mime);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            if (mime != null && !mime.isEmpty()) r.setMimeType(mime);
            r.setTitle(name);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) r.addRequestHeader("Cookie", cookie);
            if (ua != null) r.addRequestHeader("User-Agent", ua);
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            if (publicDir) {
                try {
                    r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                    dm.enqueue(r);
                    return "Downloads folder";
                } catch (SecurityException | IllegalStateException e) {
                    // fall through to the app-private folder
                }
                r = new DownloadManager.Request(Uri.parse(url));
                if (mime != null && !mime.isEmpty()) r.setMimeType(mime);
                r.setTitle(name);
                if (cookie != null) r.addRequestHeader("Cookie", cookie);
                if (ua != null) r.addRequestHeader("User-Agent", ua);
                r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            }
            r.setDestinationInExternalFilesDir(c, Environment.DIRECTORY_DOWNLOADS, name);
            dm.enqueue(r);
            return "the app's Downloads folder";
        } catch (Exception e) {
            return null;
        }
    }

    static List<Item> list(Context c) {
        ArrayList<Item> out = new ArrayList<>();
        try {
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return out;
            Cursor cur = dm.query(new DownloadManager.Query());
            try {
                int iId = cur.getColumnIndex(DownloadManager.COLUMN_ID);
                int iTitle = cur.getColumnIndex(DownloadManager.COLUMN_TITLE);
                int iStatus = cur.getColumnIndex(DownloadManager.COLUMN_STATUS);
                int iDone = cur.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                int iTotal = cur.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
                int iMime = cur.getColumnIndex(DownloadManager.COLUMN_MEDIA_TYPE);
                while (cur.moveToNext()) {
                    Item it = new Item();
                    it.id = cur.getLong(iId);
                    it.title = cur.getString(iTitle);
                    it.status = cur.getInt(iStatus);
                    it.done = cur.getLong(iDone);
                    it.total = cur.getLong(iTotal);
                    it.mime = cur.getString(iMime);
                    out.add(it);
                }
            } finally { cur.close(); }
        } catch (Exception ignored) { }
        // newest first (download ids only ever increase), capped for the UI
        java.util.Collections.sort(out, new java.util.Comparator<Item>() {
            @Override public int compare(Item a, Item b) { return a.id < b.id ? 1 : (a.id > b.id ? -1 : 0); }
        });
        while (out.size() > 100) out.remove(out.size() - 1);
        return out;
    }

    static void remove(Context c, long id) {
        try {
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) dm.remove(id);
        } catch (Exception ignored) { }
    }

    static void open(Activity a, Item it) {
        try {
            DownloadManager dm = (DownloadManager) a.getSystemService(Context.DOWNLOAD_SERVICE);
            Uri u = dm.getUriForDownloadedFile(it.id);
            if (u == null) { Toast.makeText(a, "File not found", Toast.LENGTH_SHORT).show(); return; }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, it.mime == null || it.mime.isEmpty() ? "*/*" : it.mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(a, "No app can open this file", Toast.LENGTH_SHORT).show();
        }
    }

    static String statusText(Item it) {
        switch (it.status) {
            case DownloadManager.STATUS_SUCCESSFUL: return "Done • " + size(it.total);
            case DownloadManager.STATUS_FAILED: return "Failed";
            case DownloadManager.STATUS_PAUSED: return "Paused";
            case DownloadManager.STATUS_PENDING: return "Waiting…";
            default:
                if (it.total > 0) return (int) (it.done * 100 / it.total) + "% • " + size(it.done) + " of " + size(it.total);
                return size(it.done);
        }
    }
}
