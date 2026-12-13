package app.lightest.tvbrowser;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

/**
 * Typed settings. In the private process nothing is persisted (two processes writing one
 * SharedPreferences file would clobber each other), changes live in memory only.
 */
public final class Prefs {
    private final SharedPreferences sp;
    private final boolean persist;
    private final HashMap<String, Object> overlay = new HashMap<>();

    public Prefs(Context c, boolean persist) {
        this.sp = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        this.persist = persist;
    }

    public boolean persistent() { return persist; }

    private boolean gb(String k, boolean d) {
        Object o = overlay.get(k);
        return o instanceof Boolean ? (Boolean) o : sp.getBoolean(k, d);
    }
    private void pb(String k, boolean v) {
        if (persist) sp.edit().putBoolean(k, v).apply(); else overlay.put(k, v);
    }
    private int gi(String k, int d) {
        Object o = overlay.get(k);
        return o instanceof Integer ? (Integer) o : sp.getInt(k, d);
    }
    private void pi(String k, int v) {
        if (persist) sp.edit().putInt(k, v).apply(); else overlay.put(k, v);
    }
    private String gs(String k, String d) {
        Object o = overlay.get(k);
        return o instanceof String ? (String) o : sp.getString(k, d);
    }
    private void ps(String k, String v) {
        if (persist) sp.edit().putString(k, v).apply(); else overlay.put(k, v);
    }
    private long gl(String k, long d) {
        Object o = overlay.get(k);
        return o instanceof Long ? (Long) o : sp.getLong(k, d);
    }
    private void pl(String k, long v) {
        if (persist) sp.edit().putLong(k, v).apply(); else overlay.put(k, v);
    }

    public int searchEngine() { return gi("search", 0); }
    public void searchEngine(int v) { pi("search", v); }
    /** Empty means the built-in new tab page. */
    public String homeUrl() { return gs("home", ""); }
    public void homeUrl(String v) { ps("home", v); }
    public boolean adblock() { return gb("adblock", true); }
    public void adblock(boolean v) { pb("adblock", v); }
    public boolean cosmetic() { return gb("cosmetic", true); }
    public void cosmetic(boolean v) { pb("cosmetic", v); }
    public boolean blockThirdPartyCookies() { return gb("tpcookies", true); }
    public void blockThirdPartyCookies(boolean v) { pb("tpcookies", v); }
    public boolean httpsUpgrade() { return gb("https", true); }
    public void httpsUpgrade(boolean v) { pb("https", v); }
    public boolean stripTracking() { return gb("strip", true); }
    public void stripTracking(boolean v) { pb("strip", v); }
    public boolean blockImages() { return gb("noimg", false); }
    public void blockImages(boolean v) { pb("noimg", v); }
    public boolean javascript() { return gb("js", true); }
    public void javascript(boolean v) { pb("js", v); }
    public boolean autoplay() { return gb("autoplay", false); }
    public void autoplay(boolean v) { pb("autoplay", v); }
    public boolean desktopDefault() { return gb("desktop", false); }
    public void desktopDefault(boolean v) { pb("desktop", v); }
    public int textZoom() { return gi("zoom", 100); }
    public void textZoom(int v) { pi("zoom", Math.max(50, Math.min(250, v))); }
    public boolean cursorMode() { return gb("cursor", true); }
    public void cursorMode(boolean v) { pb("cursor", v); }
    public int cursorSpeed() { return gi("cspeed", 3); }
    public void cursorSpeed(int v) { pi("cspeed", v); }
    public boolean restoreTabs() { return gb("restore", true); }
    public void restoreTabs(boolean v) { pb("restore", v); }
    public boolean memorySaver() { return gb("memsaver", true); }
    public void memorySaver(boolean v) { pb("memsaver", v); }
    public String customListUrl() { return gs("customlist", ""); }
    public void customListUrl(String v) { ps("customlist", v); }
    public long totalBlocked() { return gl("blocked_total", 0); }
    public void totalBlocked(long v) { pl("blocked_total", v); }
    public long listUpdated() { return gl("list_updated", 0); }
    public void listUpdated(long v) { pl("list_updated", v); }

    /** Registrable domains where shields are switched off. */
    public boolean isAllowlisted(String domain) {
        Object o = overlay.get("allow");
        Set<String> set = o instanceof Set ? castSet(o) : sp.getStringSet("allow", null);
        return set != null && set.contains(domain);
    }

    public void setAllowlisted(String domain, boolean on) {
        Object o = overlay.get("allow");
        Set<String> cur = o instanceof Set ? castSet(o) : sp.getStringSet("allow", null);
        HashSet<String> copy = new HashSet<>();
        if (cur != null) copy.addAll(cur);
        if (on) copy.add(domain); else copy.remove(domain);
        if (persist) sp.edit().putStringSet("allow", copy).apply(); else overlay.put("allow", copy);
    }

    @SuppressWarnings("unchecked")
    private static Set<String> castSet(Object o) { return (Set<String>) o; }
}
