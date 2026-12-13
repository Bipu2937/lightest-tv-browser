package app.lightest.tvbrowser;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Handler;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Bookmarks and history in a small SQLite file. Writes and list reads run off the UI thread. */
public final class Store extends SQLiteOpenHelper {
    public static final class Entry {
        public final String title, url;
        public final long time;
        Entry(String t, String u, long time) { title = t; url = u; this.time = time; }
    }
    public interface Cb<T> { void done(T result); }

    private static final int MAX_HISTORY = 1500;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int writes;

    public Store(Context c) { super(c, "browser.db", null, 1); }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE bookmarks(url TEXT PRIMARY KEY, title TEXT, added INTEGER)");
        db.execSQL("CREATE TABLE history(url TEXT PRIMARY KEY, title TEXT, last INTEGER, visits INTEGER)");
        db.execSQL("CREATE INDEX history_last ON history(last)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) { }

    private <T> void async(final java.util.concurrent.Callable<T> job, final Cb<T> cb) {
        io.execute(new Runnable() {
            @Override public void run() {
                T r = null;
                try { r = job.call(); } catch (Exception ignored) { }
                if (cb != null) {
                    final T fr = r;
                    ui.post(new Runnable() { @Override public void run() { cb.done(fr); } });
                }
            }
        });
    }

    // ---- history ----
    public void addHistory(final String url, final String title) {
        io.execute(new Runnable() {
            @Override public void run() {
                try {
                    SQLiteDatabase db = getWritableDatabase();
                    long now = System.currentTimeMillis();
                    String t = title == null ? "" : title;
                    db.execSQL("INSERT OR IGNORE INTO history(url,title,last,visits) VALUES(?,?,?,0)",
                            new Object[]{url, t, now});
                    db.execSQL("UPDATE history SET title=CASE WHEN ?<>'' THEN ? ELSE title END,last=?,visits=visits+1 WHERE url=?",
                            new Object[]{t, t, now, url});
                    if (++writes % 50 == 0) {
                        db.execSQL("DELETE FROM history WHERE url NOT IN (SELECT url FROM history ORDER BY last DESC LIMIT " + MAX_HISTORY + ")");
                    }
                } catch (Exception ignored) { }
            }
        });
    }

    public void history(final int limit, Cb<List<Entry>> cb) {
        async(new java.util.concurrent.Callable<List<Entry>>() {
            @Override public List<Entry> call() {
                return query("SELECT title,url,last FROM history ORDER BY last DESC LIMIT " + limit, null);
            }
        }, cb);
    }

    public void deleteHistory(final String url) {
        io.execute(new Runnable() { @Override public void run() {
            try { getWritableDatabase().delete("history", "url=?", new String[]{url}); } catch (Exception ignored) { }
        }});
    }

    public void clearHistory() {
        io.execute(new Runnable() { @Override public void run() {
            try { getWritableDatabase().delete("history", null, null); } catch (Exception ignored) { }
        }});
    }

    // ---- bookmarks ----
    public void addBookmark(final String url, final String title) {
        io.execute(new Runnable() { @Override public void run() {
            try {
                ContentValues v = new ContentValues();
                v.put("url", url);
                v.put("title", title == null || title.isEmpty() ? url : title);
                v.put("added", System.currentTimeMillis());
                getWritableDatabase().insertWithOnConflict("bookmarks", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            } catch (Exception ignored) { }
        }});
    }

    public void removeBookmark(final String url) {
        io.execute(new Runnable() { @Override public void run() {
            try { getWritableDatabase().delete("bookmarks", "url=?", new String[]{url}); } catch (Exception ignored) { }
        }});
    }

    public void bookmarks(Cb<List<Entry>> cb) {
        async(new java.util.concurrent.Callable<List<Entry>>() {
            @Override public List<Entry> call() { return bookmarksSync(); }
        }, cb);
    }

    public void isBookmarked(final String url, Cb<Boolean> cb) {
        async(new java.util.concurrent.Callable<Boolean>() {
            @Override public Boolean call() {
                Cursor c = getReadableDatabase().rawQuery("SELECT 1 FROM bookmarks WHERE url=?", new String[]{url});
                try { return c.moveToFirst(); } finally { c.close(); }
            }
        }, cb);
    }

    /** For callers already on a background thread (internal pages, suggestions). */
    public List<Entry> bookmarksSync() {
        return query("SELECT title,url,added FROM bookmarks ORDER BY added DESC", null);
    }

    public List<Entry> suggestSync(String q, int limit) {
        String like = "%" + q.replace("%", "").replace("_", "") + "%";
        return query("SELECT title,url,last FROM (SELECT title,url,added AS last FROM bookmarks UNION "
                + "SELECT title,url,last FROM history) WHERE url LIKE ? OR title LIKE ? "
                + "ORDER BY last DESC LIMIT " + limit, new String[]{like, like});
    }

    private List<Entry> query(String sql, String[] args) {
        ArrayList<Entry> out = new ArrayList<>();
        try {
            Cursor c = getReadableDatabase().rawQuery(sql, args);
            try {
                while (c.moveToNext()) out.add(new Entry(c.getString(0), c.getString(1), c.getLong(2)));
            } finally { c.close(); }
        } catch (Exception ignored) { }
        return out;
    }
}
