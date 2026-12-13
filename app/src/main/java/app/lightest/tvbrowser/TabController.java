package app.lightest.tvbrowser;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import app.lightest.tvbrowser.core.CosmeticFilter;
import app.lightest.tvbrowser.core.SearchEngines;
import app.lightest.tvbrowser.core.UrlUtils;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Tabs plus the single live WebView.
 *
 * Memory model: only ONE WebView exists. Switching tabs saves the outgoing tab's state to a
 * small Bundle and restores the incoming tab's state into the same WebView. Background tabs
 * therefore cost a few KB each instead of ~50-100 MB each, which is what makes this usable on
 * a 512 MB device.
 */
final class TabController {

    interface Host {
        void onTabsChanged();
        void onActiveUpdated();
        void onProgress(int percent);
        void onShieldCount(int n);
        void showCustomView(View v, WebChromeClient.CustomViewCallback cb);
        void hideCustomView();
        boolean startFileChooser(ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams p);
        void onDownloadRequest(String url, String ua, String contentDisposition, String mime, long length);
        void onFindResult(int active, int total);
    }

    static final int MAX_TABS = 20;

    private final Activity act;
    private final Host host;
    private final Prefs prefs = BrowserApp.prefs;
    private final Store store = BrowserApp.store;
    private final FilterManager filters = BrowserApp.filters;
    private final boolean privateProcess = BrowserApp.privateProcess;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final FrameLayout container;

    final ArrayList<Tab> tabs = new ArrayList<>();
    private Tab active;
    private WebView wv;
    private int nextId = 1;
    private String baseUa;

    // Touched from WebView IO threads:
    private volatile String pageHost;
    private final AtomicInteger blocked = new AtomicInteger();
    private final AtomicLong sessionBlocked = new AtomicLong();
    private final AtomicBoolean badgePending = new AtomicBoolean();
    private long totalAtStart;

    private final HashSet<String> sessionAllowed = new HashSet<>();   // "Proceed anyway" hosts
    private final HashSet<String> httpOk = new HashSet<>();           // hosts where https upgrade failed
    private final HashMap<String, String> upgraded = new HashMap<>(); // https url -> original http url
    private boolean cosmeticInjected;
    private boolean destroyed;
    private final Runnable saveSession = new Runnable() { @Override public void run() { writeSession(); } };

    TabController(Activity act, FrameLayout container, Host host) {
        this.act = act;
        this.container = container;
        this.host = host;
        this.totalAtStart = prefs.totalBlocked();
    }

    // ------------------------------------------------------------------ tabs

    Tab current() { return active; }
    WebView webView() { return wv; }
    int count() { return tabs.size(); }

    /** Creates a tab. The new tab becomes active when {@code activate} is true. */
    Tab newTab(String url, boolean incognito, boolean activate, Tab parent) {
        if (tabs.size() >= MAX_TABS) {
            toast("Tab limit reached (" + MAX_TABS + "). Close a tab first.");
            return null;
        }
        Tab t = new Tab(nextId++, incognito || privateProcess);
        t.url = url == null ? "" : url;
        t.parent = parent;
        t.desktop = prefs.desktopDefault();
        tabs.add(t);
        if (activate || active == null) switchTo(t);
        else host.onTabsChanged();
        scheduleSave();
        return t;
    }

    void switchTo(Tab t) {
        if (t == null || t == active) { host.onTabsChanged(); return; }
        captureActive();
        active = t;
        blocked.set(t.blocked);
        pageHost = UrlUtils.hostOf(t.url);
        loadActive();
        host.onTabsChanged();
        host.onActiveUpdated();
        host.onShieldCount(blocked.get());
        scheduleSave();
    }

    /** Closes a tab. Returns true if that was the last tab of its kind and a wipe was done. */
    void closeTab(Tab t) {
        int idx = tabs.indexOf(t);
        if (idx < 0) return;
        boolean wasActive = t == active;
        tabs.remove(idx);
        for (Tab o : tabs) if (o.parent == t) o.parent = null;
        t.state = null;
        if (wasActive) {
            Tab next = null;
            if (t.parent != null && tabs.contains(t.parent)) next = t.parent;
            else if (!tabs.isEmpty()) next = tabs.get(Math.min(idx, tabs.size() - 1));
            active = null;
            if (next != null) {
                active = next;
                blocked.set(next.blocked);
                pageHost = UrlUtils.hostOf(next.url);
                loadActive();
            }
        }
        if (!anyIncognito() && t.incognito && !privateProcess) wipeSiteData();
        host.onTabsChanged();
        host.onActiveUpdated();
        scheduleSave();
    }

    boolean anyIncognito() {
        for (Tab t : tabs) if (t.incognito) return true;
        return false;
    }

    int incognitoCount() {
        int n = 0;
        for (Tab t : tabs) if (t.incognito) n++;
        return n;
    }

    void closeAllIncognito() {
        for (int i = tabs.size() - 1; i >= 0; i--) if (tabs.get(i).incognito) closeTab(tabs.get(i));
    }

    // ------------------------------------------------------------------ webview lifecycle

    private void captureActive() {
        if (active == null || wv == null) return;
        Bundle b = new Bundle();
        if (wv.saveState(b) != null && !b.isEmpty()) active.state = b;
        active.blocked = blocked.get();
        String u = wv.getUrl();
        if (u != null) active.url = u;
    }

    private void ensureWebView() {
        if (wv != null) return;
        WebView v = new WebView(act);
        configure(v);
        container.addView(v, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        wv = v;
    }

    private void destroyWebView() {
        if (wv == null) return;
        WebView v = wv;
        wv = null;
        v.stopLoading();
        v.setWebViewClient(new WebViewClient());
        v.setWebChromeClient(null);
        v.setDownloadListener(null);
        container.removeView(v);
        v.removeAllViews();
        v.destroy();
    }

    /** Saves state and frees the WebView (and its renderer) while the app is in the background. */
    void suspend() {
        if (wv == null) return;
        captureActive();
        writeSession();
        destroyWebView();
    }

    void resume() {
        if (destroyed) return;
        if (active == null) return;
        if (wv == null) loadActive();
        else wv.onResume();
    }

    void pause() {
        if (wv != null) wv.onPause();
        prefs.totalBlocked(totalAtStart + sessionBlocked.get());
        writeSession();
    }

    void destroy() {
        destroyed = true;
        prefs.totalBlocked(totalAtStart + sessionBlocked.get());
        ui.removeCallbacksAndMessages(null);
        destroyWebView();
    }

    /** Drops caches when the system is short on memory. */
    void trimMemory() {
        if (wv != null) wv.clearCache(false);
    }

    private void loadActive() {
        if (active == null) { destroyWebView(); return; }
        ensureWebView();
        applyTabSettings(active);
        cosmeticInjected = false;
        Tab t = active;
        if (t.state != null) {
            Bundle s = t.state;
            t.state = null;
            if (wv.restoreState(s) != null) return;
        }
        String u = t.url;
        if (u == null || u.isEmpty()) u = homeUrl();
        t.url = u;
        wv.loadUrl(u);
    }

    String homeUrl() {
        String h = prefs.homeUrl();
        return h == null || h.isEmpty() ? UrlUtils.NEW_TAB_URL : h;
    }

    /** Called after settings change so the live WebView picks them up. */
    void refreshSettings() {
        if (wv != null && active != null) applyTabSettings(active);
    }

    private void configure(WebView v) {
        WebSettings s = v.getSettings();
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setGeolocationEnabled(false);
        baseUa = WebSettings.getDefaultUserAgent(act);
        if ((act.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }
        v.setOverScrollMode(View.OVER_SCROLL_NEVER);
        v.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
        v.setFocusable(true);
        v.setFocusableInTouchMode(true);
        v.setWebViewClient(new Client());
        v.setWebChromeClient(new Chrome());
        v.setDownloadListener(new DownloadListener() {
            @Override public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                host.onDownloadRequest(url, ua, cd, mime, len);
            }
        });
        v.setFindListener(new WebView.FindListener() {
            @Override public void onFindResultReceived(int ordinal, int total, boolean done) {
                host.onFindResult(ordinal, total);
            }
        });
    }

    private void applyTabSettings(Tab t) {
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(prefs.javascript());
        s.setMediaPlaybackRequiresUserGesture(!prefs.autoplay());
        s.setBlockNetworkImage(prefs.blockImages());
        s.setTextZoom(prefs.textZoom());
        s.setCacheMode(t.incognito && !privateProcess ? WebSettings.LOAD_NO_CACHE : WebSettings.LOAD_DEFAULT);
        s.setSaveFormData(!t.incognito);
        s.setUserAgentString(userAgent(t.desktop));
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, !prefs.blockThirdPartyCookies());
    }

    private String userAgent(boolean desktop) {
        // Hide the exact device model; drop "Mobile" so sites send roomy tablet/desktop layouts.
        String ua = baseUa.replaceAll("\\(Linux; Android ([^;)]+); [^)]*\\)", "(Linux; Android $1; K)");
        if (desktop) ua = ua.replaceAll("\\(Linux; Android[^)]*\\)", "(X11; Linux x86_64)");
        return ua.replace(" Mobile Safari", " Safari");
    }

    // ------------------------------------------------------------------ navigation

    void navigate(String input) {
        String url = UrlUtils.resolveInput(input, SearchEngines.template(prefs.searchEngine()));
        if (url != null) load(url);
    }

    void load(String url) {
        if (active == null) { newTab(url, false, true, null); return; }
        active.url = url;
        active.state = null;
        ensureWebView();
        pageHost = UrlUtils.hostOf(url);
        wv.loadUrl(url);
        host.onActiveUpdated();
    }

    void goHome() { load(homeUrl()); }
    void reload() { if (wv != null) wv.reload(); }
    void stop() { if (wv != null) wv.stopLoading(); }
    boolean canGoBack() { return wv != null && wv.canGoBack(); }
    boolean canGoForward() { return wv != null && wv.canGoForward(); }
    void back() { if (wv != null && wv.canGoBack()) wv.goBack(); }
    void forward() { if (wv != null && wv.canGoForward()) wv.goForward(); }

    void setDesktop(boolean on) {
        if (active == null) return;
        active.desktop = on;
        if (wv != null) {
            wv.getSettings().setUserAgentString(userAgent(on));
            wv.reload();
        }
    }

    void find(String q) {
        if (wv == null) return;
        if (q == null || q.isEmpty()) wv.clearMatches(); else wv.findAllAsync(q);
    }
    void findNext(boolean forward) { if (wv != null) wv.findNext(forward); }
    void clearFind() { if (wv != null) wv.clearMatches(); }

    // ------------------------------------------------------------------ shields

    boolean shieldsOn(String hostName) {
        if (!prefs.adblock()) return false;
        if (hostName == null) return true;
        return !prefs.isAllowlisted(UrlUtils.registrableDomain(hostName));
    }

    boolean shieldsOnForPage() {
        return shieldsOn(active == null ? null : UrlUtils.hostOf(active.url));
    }

    void setShieldsForPage(boolean on) {
        String h = active == null ? null : UrlUtils.hostOf(active.url);
        if (h == null) return;
        prefs.setAllowlisted(UrlUtils.registrableDomain(h), !on);
        reload();
    }

    int blockedOnPage() { return blocked.get(); }

    private void countBlocked() {
        blocked.incrementAndGet();
        sessionBlocked.incrementAndGet();
        if (badgePending.compareAndSet(false, true)) {
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    badgePending.set(false);
                    host.onShieldCount(blocked.get());
                }
            }, 300);
        }
    }

    long totalBlocked() { return totalAtStart + sessionBlocked.get(); }

    private void injectCosmetic() {
        if (wv == null || active == null || cosmeticInjected) return;
        if (!prefs.cosmetic() || !UrlUtils.isHttp(active.url) || !shieldsOn(UrlUtils.hostOf(active.url))) return;
        cosmeticInjected = true;
        wv.evaluateJavascript(CosmeticFilter.INJECT_JS, null);
    }

    void wipeSiteData() {
        CookieManager cm = CookieManager.getInstance();
        cm.removeAllCookies(null);
        cm.flush();
        WebStorage.getInstance().deleteAllData();
        if (wv != null) {
            wv.clearCache(true);
            wv.clearFormData();
        }
    }

    // ------------------------------------------------------------------ session file

    void scheduleSave() {
        if (privateProcess) return;
        ui.removeCallbacks(saveSession);
        ui.postDelayed(saveSession, 2000);
    }

    private void writeSession() {
        if (privateProcess || destroyed) return;
        try {
            JSONArray arr = new JSONArray();
            int activeIdx = 0;
            for (Tab t : tabs) {
                if (t.incognito) continue;
                if (t == active) activeIdx = arr.length();
                String u = t == active && wv != null && wv.getUrl() != null ? wv.getUrl() : t.url;
                JSONObject o = new JSONObject();
                o.put("u", u);
                o.put("t", t.title);
                o.put("d", t.desktop);
                arr.put(o);
            }
            JSONObject root = new JSONObject();
            root.put("active", activeIdx);
            root.put("tabs", arr);
            File f = new File(act.getFilesDir(), "session.json");
            File tmp = new File(act.getFilesDir(), "session.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(root.toString().getBytes("UTF-8"));
            }
            tmp.renameTo(f);
        } catch (Exception ignored) { }
    }

    /** Rebuilds tabs from the last session. Returns true if at least one tab came back. */
    boolean restoreSession() {
        if (privateProcess || !prefs.restoreTabs()) return false;
        File f = new File(act.getFilesDir(), "session.json");
        if (!f.isFile()) return false;
        try {
            byte[] data = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0;
                while (off < data.length) {
                    int r = in.read(data, off, data.length - off);
                    if (r < 0) break;
                    off += r;
                }
            }
            JSONObject root = new JSONObject(new String(data, "UTF-8"));
            JSONArray arr = root.getJSONArray("tabs");
            int activeIdx = Math.max(0, Math.min(root.optInt("active", 0), arr.length() - 1));
            List<Tab> restored = new ArrayList<>();
            for (int i = 0; i < arr.length() && i < MAX_TABS; i++) {
                JSONObject o = arr.getJSONObject(i);
                Tab t = new Tab(nextId++, false);
                t.url = o.optString("u", "");
                t.title = o.optString("t", "");
                t.desktop = o.optBoolean("d", false);
                restored.add(t);
            }
            if (restored.isEmpty()) return false;
            tabs.addAll(restored);
            active = null;
            switchTo(restored.get(Math.min(activeIdx, restored.size() - 1)));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ helpers

    void toast(String s) { Toast.makeText(act, s, Toast.LENGTH_SHORT).show(); }

    private static boolean isPrivateHost(String h) {
        if (h == null) return true;
        return h.equals("localhost") || h.endsWith(".local") || h.indexOf('.') < 0 || h.startsWith("192.168.")
                || h.startsWith("10.") || h.startsWith("127.") || h.startsWith("[")
                || h.matches("172\\.(1[6-9]|2\\d|3[01])\\..*");
    }

    private void openExternal(String url) {
        try {
            Intent i = url.startsWith("intent:") ? Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                    : new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addCategory(Intent.CATEGORY_BROWSABLE);
            i.setComponent(null);
            i.setSelector(null);
            if (i.resolveActivity(act.getPackageManager()) != null) {
                act.startActivity(i);
            } else {
                String fb = i.getStringExtra("browser_fallback_url");
                if (fb != null && UrlUtils.isHttp(fb)) load(fb); else toast("No app found to open this link");
            }
        } catch (URISyntaxException | ActivityNotFoundException | SecurityException e) {
            toast("Can't open this link");
        }
    }

    /** @return true if we handled the navigation ourselves. */
    private boolean handleNavigation(WebView v, String url, boolean gesture) {
        String scheme = UrlUtils.schemeOf(url);
        if (scheme == null) return true;
        if (scheme.equals("about")) return false;
        if (!UrlUtils.isHttp(url)) {
            if (gesture) openExternal(url);
            return true;
        }
        String h = UrlUtils.hostOf(url);
        if (UrlUtils.INTERNAL_HOST.equals(h)) return handleInternal(v, url);
        if (prefs.stripTracking()) {
            String clean = UrlUtils.stripTracking(url);
            if (!clean.equals(url)) { v.loadUrl(clean); return true; }
        }
        if (shieldsOn(h) && filters.engine.isBlockedHost(h) && !sessionAllowed.contains(h)) {
            v.loadUrl("https://" + UrlUtils.INTERNAL_HOST + "/blocked?u=" + InternalPages.enc(url));
            return true;
        }
        if (prefs.httpsUpgrade() && url.startsWith("http://") && !httpOk.contains(h) && !isPrivateHost(h)) {
            String https = UrlUtils.upgradeToHttps(url);
            if (upgraded.containsKey(https)) { // the site bounced us back to http: stop upgrading it
                httpOk.add(h);
                return false;
            }
            upgraded.put(https, url);
            v.loadUrl(https);
            return true;
        }
        return false;
    }

    private boolean handleInternal(WebView v, String url) {
        Uri u = Uri.parse(url);
        String path = u.getPath() == null ? "" : u.getPath();
        if (path.equals("/search")) {
            String q = u.getQueryParameter("q");
            if (q != null && !q.trim().isEmpty()) navigate(q);
            return true;
        }
        if (path.equals("/proceed")) {
            String target = u.getQueryParameter("u");
            if (target != null && UrlUtils.isHttp(target)) {
                sessionAllowed.add(UrlUtils.hostOf(target));
                load(target);
            }
            return true;
        }
        if (path.equals("/reload")) {
            String target = u.getQueryParameter("u");
            if (target != null && UrlUtils.isHttp(target)) {
                httpOk.remove(UrlUtils.hostOf(target));
                load(target);
            }
            return true;
        }
        return false; // /newtab and /blocked are served by shouldInterceptRequest
    }

    private void onMainFrameError(WebView v, String failingUrl, int code, String desc) {
        if (failingUrl == null || code == WebViewClient.ERROR_UNSUPPORTED_SCHEME) return;
        String orig = upgraded.remove(failingUrl);
        if (orig != null) { // HTTPS-first: the site has no working https, fall back to http
            httpOk.add(UrlUtils.hostOf(orig));
            v.loadUrl(orig);
            return;
        }
        if (code == WebViewClient.ERROR_UNKNOWN) return;
        v.loadDataWithBaseURL(failingUrl, InternalPages.error(failingUrl, desc), "text/html", "UTF-8", failingUrl);
    }

    private void recreateAfterRendererLoss() {
        if (destroyed) return;
        String u = active == null ? null : active.url;
        destroyWebView();
        if (active != null) {
            active.state = null;
            if (u != null && !u.isEmpty()) active.url = u;
            loadActive();
        }
        toast("The page ran out of memory and was reloaded");
    }

    // ------------------------------------------------------------------ clients

    private final class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            return handleNavigation(v, r.getUrl().toString(), r.hasGesture());
        }

        @SuppressWarnings("deprecation")
        @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
            return handleNavigation(v, url, true);
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            String url = r.getUrl().toString();
            String h = UrlUtils.hostOf(url);
            if (r.isForMainFrame()) pageHost = h;
            if (UrlUtils.INTERNAL_HOST.equals(h)) {
                String path = r.getUrl().getPath();
                if ("/newtab".equals(path)) {
                    boolean priv = active != null && active.incognito;
                    return InternalPages.html(InternalPages.newTab(
                            priv ? new ArrayList<Store.Entry>() : store.bookmarksSync(),
                            totalBlocked(), priv, prefs.adblock()));
                }
                if ("/blocked".equals(path)) {
                    String t = r.getUrl().getQueryParameter("u");
                    return InternalPages.html(InternalPages.blocked(t == null ? "" : t));
                }
                return InternalPages.html(InternalPages.newTab(new ArrayList<Store.Entry>(), totalBlocked(), false, true));
            }
            if (r.isForMainFrame()) return null;
            String ph = pageHost;
            if (shieldsOn(ph) && filters.engine.shouldBlock(url, ph)) {
                countBlocked();
                return InternalPages.emptyFor(url);
            }
            return null;
        }

        @Override public void onPageStarted(WebView v, String url, Bitmap favicon) {
            Tab t = active;
            if (t == null) return;
            t.url = url;
            t.loading = true;
            blocked.set(0);
            pageHost = UrlUtils.hostOf(url);
            cosmeticInjected = false;
            host.onShieldCount(0);
            host.onActiveUpdated();
        }

        @Override public void onPageCommitVisible(WebView v, String url) { injectCosmetic(); }

        @Override public void onPageFinished(WebView v, String url) {
            Tab t = active;
            if (t == null) return;
            t.loading = false;
            t.url = url;
            upgraded.remove(url);
            t.canBack = v.canGoBack();
            t.canForward = v.canGoForward();
            cosmeticInjected = false;
            injectCosmetic();
            if (!t.incognito && !privateProcess && UrlUtils.isHttp(url) && !UrlUtils.isInternal(url)) {
                store.addHistory(url, t.title);
            }
            host.onActiveUpdated();
            scheduleSave();
        }

        @Override public void doUpdateVisitedHistory(WebView v, String url, boolean isReload) {
            Tab t = active;
            if (t == null) return;
            t.url = url;
            t.canBack = v.canGoBack();
            t.canForward = v.canGoForward();
            host.onActiveUpdated();
        }

        @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
            if (r.isForMainFrame()) onMainFrameError(v, r.getUrl().toString(), e.getErrorCode(), String.valueOf(e.getDescription()));
        }

        @SuppressWarnings("deprecation")
        @Override public void onReceivedError(WebView v, int code, String desc, String failingUrl) {
            if (Build.VERSION.SDK_INT < 23) onMainFrameError(v, failingUrl, code, desc);
        }

        @Override public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
            String url = e.getUrl();
            String orig = url == null ? null : upgraded.remove(url);
            if (orig != null) {
                h.cancel();
                httpOk.add(UrlUtils.hostOf(orig));
                v.loadUrl(orig);
                return;
            }
            Dialogs.ssl(act, UrlUtils.hostOf(url), e, h);
        }

        @Override public void onReceivedHttpAuthRequest(WebView v, HttpAuthHandler h, String hostName, String realm) {
            Dialogs.httpAuth(act, hostName, realm, h);
        }

        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            ui.post(new Runnable() { @Override public void run() { recreateAfterRendererLoss(); } });
            return true;
        }
    }

    private static Bitmap posterBitmap;

    private final class Chrome extends WebChromeClient {
        @Override public void onProgressChanged(WebView v, int p) {
            if (active != null) active.loading = p < 100;
            host.onProgress(p);
            if (p >= 25) injectCosmetic();
        }

        @Override public void onReceivedTitle(WebView v, String title) {
            if (active != null) {
                active.title = UrlUtils.isInternal(active.url) ? "" : title;
                host.onActiveUpdated();
                host.onTabsChanged();
            }
        }

        @Override public void onShowCustomView(View view, CustomViewCallback cb) { host.showCustomView(view, cb); }
        @Override public void onHideCustomView() { host.hideCustomView(); }

        @Override public Bitmap getDefaultVideoPoster() {
            if (posterBitmap == null) posterBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            return posterBitmap;
        }

        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            return host.startFileChooser(cb, p);
        }

        @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
            cb.invoke(origin, false, false);
        }

        @Override public void onPermissionRequest(PermissionRequest r) {
            // Only DRM (protected media) is allowed; camera/microphone are always denied.
            for (String res : r.getResources()) {
                if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) {
                    r.grant(new String[]{res});
                    return;
                }
            }
            r.deny();
        }

        @Override public boolean onJsAlert(WebView v, String url, String msg, JsResult r) {
            if (act.isFinishing()) { r.cancel(); return true; }
            Dialogs.jsAlert(act, UrlUtils.hostOf(url), msg, r);
            return true;
        }

        @Override public boolean onJsConfirm(WebView v, String url, String msg, JsResult r) {
            if (act.isFinishing()) { r.cancel(); return true; }
            Dialogs.jsConfirm(act, UrlUtils.hostOf(url), msg, r);
            return true;
        }

        @Override public boolean onJsPrompt(WebView v, String url, String msg, String def, JsPromptResult r) {
            if (act.isFinishing()) { r.cancel(); return true; }
            Dialogs.jsPrompt(act, UrlUtils.hostOf(url), msg, def, r);
            return true;
        }
    }
}
