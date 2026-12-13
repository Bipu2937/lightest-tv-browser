package app.lightest.tvbrowser;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Process;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.widget.AdapterView;
import android.widget.AutoCompleteTextView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.Filter;
import android.widget.Filterable;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import app.lightest.tvbrowser.core.SearchEngines;
import app.lightest.tvbrowser.core.UrlUtils;
import java.util.ArrayList;
import java.util.List;

/**
 * The browser screen. Runs in the main process, or (as PrivateBrowserActivity) in the private one.
 *
 * Remote model: D-pad moves an on-screen cursor, OK clicks, long-OK opens a link menu, pushing
 * the cursor past the top/bottom edge scrolls (or reaches the toolbar). MENU focuses the toolbar.
 */
public class BrowserActivity extends Activity implements TabController.Host {
    private static final int REQ_FILE = 1, REQ_VOICE = 2, REQ_STORAGE = 3;

    private final Prefs prefs = BrowserApp.prefs;
    private final Store store = BrowserApp.store;
    private final boolean isPrivate = BrowserApp.privateProcess;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private TabController tabs;
    private FrameLayout pageContainer, videoContainer;
    private LinearLayout toolbar, findBar;
    private AutoCompleteTextView urlBar;
    private ImageButton btnBack, btnForward, btnReload, btnShield, btnVoice;
    private TextView shieldCount, tabCount, hint, findCount, privateTag;
    private EditText findInput;
    private View progress;
    private CursorView cursor;

    private boolean loading;
    private boolean toolbarHidden;       // "fullscreen" mode: toolbar only shows on demand
    private boolean cursorMode;
    private View customView;
    private WebChromeClient.CustomViewCallback customCb;
    private ValueCallback<Uri[]> fileCb;
    private long okDownTime;
    private boolean okLong;
    private long lastBack;
    private long lastHover;
    private boolean privateWarned;
    private PendingDownload pendingDownload;
    private Panel openPanel;

    private static final class PendingDownload {
        String url, ua, cd, mime;
    }

    private final Runnable hideCursor = new Runnable() {
        @Override public void run() { cursor.setShown(false); }
    };
    private final Runnable hideHint = new Runnable() {
        @Override public void run() { hint.setVisibility(View.GONE); }
    };
    private final BroadcastReceiver downloadDone = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            Toast.makeText(BrowserActivity.this, "Download finished", Toast.LENGTH_SHORT).show();
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_browser);
        pageContainer = (FrameLayout) findViewById(R.id.page_container);
        videoContainer = (FrameLayout) findViewById(R.id.video_container);
        toolbar = (LinearLayout) findViewById(R.id.toolbar);
        findBar = (LinearLayout) findViewById(R.id.find_bar);
        urlBar = (AutoCompleteTextView) findViewById(R.id.url_bar);
        btnBack = (ImageButton) findViewById(R.id.btn_back);
        btnForward = (ImageButton) findViewById(R.id.btn_forward);
        btnReload = (ImageButton) findViewById(R.id.btn_reload);
        btnShield = (ImageButton) findViewById(R.id.btn_shield);
        btnVoice = (ImageButton) findViewById(R.id.btn_voice);
        shieldCount = (TextView) findViewById(R.id.shield_count);
        tabCount = (TextView) findViewById(R.id.tab_count);
        hint = (TextView) findViewById(R.id.hint);
        findCount = (TextView) findViewById(R.id.find_count);
        findInput = (EditText) findViewById(R.id.find_input);
        privateTag = (TextView) findViewById(R.id.private_tag);
        progress = findViewById(R.id.progress);
        cursor = (CursorView) findViewById(R.id.cursor);
        progress.setPivotX(0);
        cursorMode = prefs.cursorMode();

        if (isPrivate) {
            toolbar.setBackgroundColor(Ui.TOOLBAR_PRIVATE);
            findBar.setBackgroundColor(Ui.TOOLBAR_PRIVATE);
            privateTag.setVisibility(View.VISIBLE);
            urlBar.setImeOptions(urlBar.getImeOptions() | 0x1000000); // IME_FLAG_NO_PERSONALIZED_LEARNING
            wipeLeftovers();
        }
        if (getPackageManager().resolveActivity(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0) == null) {
            btnVoice.setVisibility(View.GONE);
        }

        tabs = new TabController(this, pageContainer, this);
        wireToolbar();
        wireFindBar();

        Intent in = getIntent();
        String url = urlFromIntent(in);
        boolean restored = tabs.restoreSession();
        if (url != null) tabs.newTab(url, isPrivate, true, null);
        else if (!restored) tabs.newTab(tabs.homeUrl(), isPrivate, true, null);

        IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(downloadDone, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(downloadDone, f);
        refreshToolbar();
        ui.post(new Runnable() { @Override public void run() { focusPage(); } });
    }

    private void wipeLeftovers() {
        // The private process has its own profile; clear anything a crashed session left behind.
        try {
            android.webkit.CookieManager.getInstance().removeAllCookies(null);
            android.webkit.WebStorage.getInstance().deleteAllData();
        } catch (Exception ignored) { }
    }

    private String urlFromIntent(Intent in) {
        if (in == null) return null;
        String u = null;
        if (Intent.ACTION_VIEW.equals(in.getAction()) && in.getData() != null) u = in.getDataString();
        else if (in.hasExtra("url")) u = in.getStringExtra("url");
        else if (Intent.ACTION_WEB_SEARCH.equals(in.getAction()) && in.hasExtra("query")) {
            u = UrlUtils.searchUrl(SearchEngines.template(prefs.searchEngine()), in.getStringExtra("query"));
        }
        return u != null && UrlUtils.isHttp(u) ? u : null;
    }

    @Override protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        setIntent(in);
        String u = urlFromIntent(in);
        if (u != null) tabs.newTab(u, isPrivate, true, null);
    }

    @Override protected void onResume() {
        super.onResume();
        tabs.resume();
        ui.post(new Runnable() { @Override public void run() { if (!toolbar.hasFocus()) focusPage(); } });
    }

    @Override protected void onPause() {
        tabs.pause();
        super.onPause();
    }

    @Override protected void onStop() {
        if (prefs.memorySaver() && fileCb == null && customView == null && !isChangingConfigurations()) tabs.suspend();
        super.onStop();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) tabs.trimMemory();
    }

    @Override protected void onDestroy() {
        try { unregisterReceiver(downloadDone); } catch (Exception ignored) { }
        ui.removeCallbacksAndMessages(null);
        if (isPrivate && isFinishing()) tabs.wipeSiteData();
        tabs.destroy();
        super.onDestroy();
        if (isPrivate && isFinishing()) Process.killProcess(Process.myPid()); // nothing may outlive the session
    }

    // ------------------------------------------------------------------ toolbar

    private void wireToolbar() {
        btnBack.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { tabs.back(); focusPage(); } });
        btnForward.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { tabs.forward(); focusPage(); } });
        btnReload.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (loading) tabs.stop(); else tabs.reload(); focusPage(); }
        });
        btnShield.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showShield(); } });
        findViewById(R.id.btn_tabs).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showTabs(); } });
        findViewById(R.id.btn_menu).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showMenu(); } });
        btnVoice.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                try { startActivityForResult(i, REQ_VOICE); } catch (ActivityNotFoundException e) { toast("Voice search unavailable"); }
            }
        });

        urlBar.setAdapter(new SuggestAdapter());
        urlBar.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Store.Entry e = (Store.Entry) p.getItemAtPosition(pos);
                go(e.url);
            }
        });
        urlBar.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                boolean enter = e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER && e.getAction() == KeyEvent.ACTION_DOWN;
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                    go(urlBar.getText().toString());
                    return true;
                }
                return false;
            }
        });
        urlBar.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean has) {
                if (!has) { urlBar.dismissDropDown(); refreshUrlText(); }
            }
        });
    }

    private void go(String input) {
        hideIme(urlBar);
        urlBar.dismissDropDown();
        tabs.navigate(input);
        focusPage();
    }

    private void refreshUrlText() {
        Tab t = tabs.current();
        if (t == null || urlBar.hasFocus()) return;
        urlBar.setText(UrlUtils.displayUrl(t.url), false);
    }

    private void refreshToolbar() {
        Tab t = tabs.current();
        if (t == null) return;
        refreshUrlText();
        btnBack.setAlpha(tabs.canGoBack() ? 1f : 0.4f);
        btnForward.setAlpha(tabs.canGoForward() ? 1f : 0.4f);
        btnReload.setImageResource(loading ? R.drawable.ic_close : R.drawable.ic_reload);
        btnShield.setColorFilter(tabs.shieldsOnForPage() ? Ui.ACCENT : Ui.DIM);
        tabCount.setText(String.valueOf(tabs.count()));
    }

    private void showToolbar(boolean show) {
        toolbar.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private boolean toolbarFocused() { return toolbar.hasFocus() || findBar.hasFocus(); }

    private void focusToolbar() {
        showToolbar(true);
        urlBar.requestFocus();
    }

    private void focusPage() {
        WebView w = tabs == null ? null : tabs.webView();
        hideIme(urlBar);
        if (toolbarHidden) showToolbar(false);
        if (w != null) w.requestFocus();
    }

    private void hideIme(View v) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    // ------------------------------------------------------------------ TabController.Host

    @Override public void onTabsChanged() {
        tabCount.setText(String.valueOf(tabs.count()));
        if (tabs.count() == 0) {
            if (isPrivate) exitPrivate(); else tabs.newTab(tabs.homeUrl(), false, true, null);
            return;
        }
        ui.post(new Runnable() { @Override public void run() { if (!toolbarFocused() && openPanel == null) focusPage(); } });
    }

    @Override public void onActiveUpdated() {
        Tab t = tabs.current();
        loading = t != null && t.loading;
        if (!loading) progress.setVisibility(View.INVISIBLE);
        refreshToolbar();
    }

    @Override public void onProgress(int p) {
        if (p >= 100) { progress.setVisibility(View.INVISIBLE); return; }
        progress.setVisibility(View.VISIBLE);
        progress.setScaleX(Math.max(0.05f, p / 100f));
    }

    @Override public void onShieldCount(int n) {
        shieldCount.setText(n > 99 ? "99+" : String.valueOf(n));
        shieldCount.setVisibility(n > 0 ? View.VISIBLE : View.INVISIBLE);
    }

    @Override public void showCustomView(View v, WebChromeClient.CustomViewCallback cb) {
        if (customView != null) { cb.onCustomViewHidden(); return; }
        customView = v;
        customCb = cb;
        videoContainer.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        videoContainer.setKeepScreenOn(true);
        videoContainer.setVisibility(View.VISIBLE);
        cursor.setShown(false);
        v.requestFocus();
    }

    @Override public void hideCustomView() {
        if (customView == null) return;
        videoContainer.removeView(customView);
        videoContainer.setVisibility(View.GONE);
        videoContainer.setKeepScreenOn(false);
        customView = null;
        if (customCb != null) customCb.onCustomViewHidden();
        customCb = null;
        focusPage();
    }

    @Override public boolean startFileChooser(ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams p) {
        if (fileCb != null) fileCb.onReceiveValue(null);
        fileCb = cb;
        try {
            startActivityForResult(p.createIntent(), REQ_FILE);
            return true;
        } catch (ActivityNotFoundException e) {
            fileCb = null;
            toast("No file picker is installed on this device");
            return false;
        }
    }

    @Override public void onDownloadRequest(final String url, final String ua, final String cd, final String mime, long len) {
        if (!DownloadHelper.supported(url)) { toast("This kind of download isn't supported"); return; }
        final PendingDownload d = new PendingDownload();
        d.url = url; d.ua = ua; d.cd = cd; d.mime = mime;
        String name = DownloadHelper.fileName(url, cd, mime);
        Dialogs.confirm(this, "Download file?", name + "\n" + DownloadHelper.size(len), "Download", new Dialogs.Action() {
            @Override public void run() { startDownload(d); }
        });
    }

    @Override public void onFindResult(int active, int total) {
        findCount.setText(total == 0 ? "0/0" : (active + 1) + "/" + total);
    }

    // ------------------------------------------------------------------ downloads

    private void startDownload(PendingDownload d) {
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingDownload = d;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        enqueue(d, true);
    }

    private void enqueue(PendingDownload d, boolean publicDir) {
        String where = DownloadHelper.enqueue(this, d.url, d.ua, d.cd, d.mime, publicDir);
        toast(where == null ? "Download could not be started" : "Downloading to " + where);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_STORAGE && pendingDownload != null) {
            boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            PendingDownload d = pendingDownload;
            pendingDownload = null;
            enqueue(d, ok);
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE && fileCb != null) {
            fileCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCb = null;
        } else if (req == REQ_VOICE && res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) go(r.get(0));
        }
    }

    // ------------------------------------------------------------------ keys

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;

        if (customView != null) {
            if (handleMediaKey(e, true)) return true;
            return super.dispatchKeyEvent(e);
        }
        if (handleMediaKey(e, false)) return true;

        if (code == KeyEvent.KEYCODE_MENU) {
            if (!down) { if (toolbarFocused()) focusPage(); else focusToolbar(); }
            return true;
        }
        if (toolbarFocused()) return super.dispatchKeyEvent(e);

        if (down && e.getRepeatCount() == 0) {
            switch (code) {
                case KeyEvent.KEYCODE_PROG_RED: toggleCursorMode(); return true;
                case KeyEvent.KEYCODE_PROG_GREEN: showTabs(); return true;
                case KeyEvent.KEYCODE_PROG_YELLOW: showBookmarks(); return true;
                case KeyEvent.KEYCODE_PROG_BLUE: showMenu(); return true;
                case KeyEvent.KEYCODE_SEARCH: focusToolbar(); return true;
                default: break;
            }
        }
        WebView w = tabs.webView();
        if (cursorMode && w != null && handleBrowseKey(e, w)) return true;
        return super.dispatchKeyEvent(e);
    }

    /** Play/pause/seek for the page's video. Returns true if the key was consumed. */
    private boolean handleMediaKey(KeyEvent e, boolean fullscreen) {
        int code = e.getKeyCode();
        String cmd = null;
        switch (code) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                cmd = "t"; break;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: cmd = "f"; break;
            case KeyEvent.KEYCODE_MEDIA_REWIND: cmd = "b"; break;
            default:
                if (fullscreen) {
                    if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) cmd = "t";
                    else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) cmd = "f";
                    else if (code == KeyEvent.KEYCODE_DPAD_LEFT) cmd = "b";
                }
        }
        if (cmd == null) return false;
        if (e.getAction() == KeyEvent.ACTION_DOWN) mediaCommand(cmd);
        return true;
    }

    private void mediaCommand(String cmd) {
        WebView w = tabs.webView();
        if (w == null) return;
        w.evaluateJavascript("(function(c){var a=[].slice.call(document.querySelectorAll('video,audio'));"
                + "var v=a.filter(function(x){return !x.paused})[0]||a.sort(function(x,y){return (y.clientWidth*y.clientHeight)-(x.clientWidth*x.clientHeight)})[0];"
                + "if(!v)return;if(c=='t'){v.paused?v.play():v.pause()}else if(c=='f'){v.currentTime+=10}else{v.currentTime-=10}})('"
                + cmd + "')", null);
    }

    private boolean realKeyboard(KeyEvent e) {
        InputDevice d = e.getDevice();
        return d != null && d.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC;
    }

    private boolean handleBrowseKey(KeyEvent e, WebView w) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) moveCursor(code, e.getRepeatCount(), w);
                return true;
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (realKeyboard(e)) return false; // typing in a page: let Enter reach it
                // fall through
            case KeyEvent.KEYCODE_DPAD_CENTER:
                if (down) {
                    if (e.getRepeatCount() == 0) { okDownTime = e.getEventTime(); okLong = false; }
                    else if (!okLong && e.getEventTime() - okDownTime >= 600) { okLong = true; longPress(w); }
                } else if (!okLong) {
                    click(w);
                }
                return true;
            case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
                if (down) w.pageDown(false);
                return true;
            case KeyEvent.KEYCODE_PAGE_UP:
            case KeyEvent.KEYCODE_CHANNEL_UP:
                if (down) w.pageUp(false);
                return true;
            default:
                return false;
        }
    }

    private void placeCursor() {
        if (!cursor.placed()) cursor.moveTo(cursor.getWidth() / 2f, cursor.getHeight() / 2f);
    }

    private void moveCursor(int code, int repeat, WebView w) {
        placeCursor();
        float density = getResources().getDisplayMetrics().density;
        float base = 10f * density * (0.6f + prefs.cursorSpeed() * 0.3f);
        float k = 1f + Math.min(repeat, 24) * 0.22f;
        float step = base * k;
        float edge = 8f * density;
        float cx = cursor.x(), cy = cursor.y();
        float maxX = cursor.getWidth() - 1f, maxY = cursor.getHeight() - 1f;
        int scrollStep = (int) (40f * density * k);
        cursor.setShown(true);
        ui.removeCallbacks(hideCursor);
        ui.postDelayed(hideCursor, 4000);

        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (cy <= edge) {
                    if (!scrollWeb(w, 0, -scrollStep) && repeat == 0) focusToolbar();
                    return;
                }
                cy -= step;
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (cy >= maxY - edge) { scrollWeb(w, 0, scrollStep); return; }
                cy += step;
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (cx <= edge) { scrollWeb(w, -scrollStep, 0); return; }
                cx -= step;
                break;
            default:
                if (cx >= maxX - edge) { scrollWeb(w, scrollStep, 0); return; }
                cx += step;
        }
        cx = Math.max(0, Math.min(maxX, cx));
        cy = Math.max(0, Math.min(maxY, cy));
        cursor.moveTo(cx, cy);
        long now = SystemClock.uptimeMillis();
        if (now - lastHover > 60) { lastHover = now; hover(w, cx, cy, now); }
    }

    private boolean scrollWeb(WebView w, int dx, int dy) {
        int bx = w.getScrollX(), by = w.getScrollY();
        w.scrollBy(dx, dy);
        return bx != w.getScrollX() || by != w.getScrollY();
    }

    private void hover(WebView w, float x, float y, long now) {
        try {
            MotionEvent m = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, x, y, 0);
            m.setSource(InputDevice.SOURCE_MOUSE);
            w.dispatchGenericMotionEvent(m);
            m.recycle();
        } catch (Exception ignored) { }
    }

    private void click(final WebView w) {
        placeCursor();
        final float x = cursor.x(), y = cursor.y();
        cursor.setShown(true);
        ui.removeCallbacks(hideCursor);
        ui.postDelayed(hideCursor, 4000);
        w.requestFocus();
        final long t = SystemClock.uptimeMillis();
        touch(w, MotionEvent.ACTION_DOWN, t, t, x, y);
        ui.postDelayed(new Runnable() {
            @Override public void run() { touch(w, MotionEvent.ACTION_UP, t, SystemClock.uptimeMillis(), x, y); }
        }, 40);
    }

    private void touch(WebView w, int action, long down, long now, float x, float y) {
        MotionEvent m = MotionEvent.obtain(down, now, action, x, y, 0);
        m.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        w.dispatchTouchEvent(m);
        m.recycle();
    }

    private void longPress(final WebView w) {
        placeCursor();
        final float x = cursor.x(), y = cursor.y();
        w.requestFocus();
        final long t = SystemClock.uptimeMillis();
        touch(w, MotionEvent.ACTION_DOWN, t, t, x, y);
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                WebView.HitTestResult hr = w.getHitTestResult();
                touch(w, MotionEvent.ACTION_CANCEL, t, SystemClock.uptimeMillis(), x, y);
                int type = hr.getType();
                final String extra = hr.getExtra();
                if (extra == null) return;
                if (type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
                    linkMenu(extra, null);
                } else if (type == WebView.HitTestResult.IMAGE_TYPE) {
                    linkMenu(null, extra);
                } else if (type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    Handler h = new Handler(Looper.getMainLooper()) {
                        @Override public void handleMessage(Message m) {
                            String link = m.getData().getString("url");
                            linkMenu(link != null ? link : null, extra);
                        }
                    };
                    w.requestFocusNodeHref(h.obtainMessage());
                }
            }
        }, 160);
    }

    private void linkMenu(final String link, final String image) {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> acts = new ArrayList<>();
        if (link != null && UrlUtils.isHttp(link)) {
            labels.add("Open in new tab");
            acts.add(new Runnable() { @Override public void run() { tabs.newTab(link, isPrivate, false, tabs.current()); toast("Opened in background tab"); } });
            labels.add(isPrivate ? "Open in new tab (switch)" : "Open in private tab");
            acts.add(new Runnable() { @Override public void run() { if (isPrivate) tabs.newTab(link, true, true, tabs.current()); else openPrivate(link); } });
            labels.add("Copy link");
            acts.add(new Runnable() { @Override public void run() { copy(link); } });
            labels.add("Download link");
            acts.add(new Runnable() { @Override public void run() { onDownloadRequest(link, null, null, null, -1); } });
        }
        if (image != null && UrlUtils.isHttp(image)) {
            labels.add("Open image in new tab");
            acts.add(new Runnable() { @Override public void run() { tabs.newTab(image, isPrivate, true, tabs.current()); } });
            labels.add("Save image");
            acts.add(new Runnable() { @Override public void run() { onDownloadRequest(image, null, null, null, -1); } });
            labels.add("Copy image address");
            acts.add(new Runnable() { @Override public void run() { copy(image); } });
        }
        if (labels.isEmpty()) return;
        Dialogs.items(this, link != null ? UrlUtils.displayUrl(link) : "Image", labels.toArray(new String[0]),
                new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) { acts.get(which).run(); }
                });
    }

    private void copy(String s) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) { cm.setPrimaryClip(ClipData.newPlainText("url", s)); toast("Copied"); }
    }

    private void toggleCursorMode() {
        cursorMode = !cursorMode;
        prefs.cursorMode(cursorMode);
        cursor.setShown(cursorMode);
        say(cursorMode ? "Cursor mode: arrows move the pointer" : "Page mode: arrow keys go straight to the page");
        if (cursorMode) { placeCursor(); ui.removeCallbacks(hideCursor); ui.postDelayed(hideCursor, 3000); }
    }

    private void say(String s) {
        hint.setText(s);
        hint.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideHint);
        ui.postDelayed(hideHint, 2500);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ------------------------------------------------------------------ back

    @Override public void onBackPressed() {
        if (customView != null) { hideCustomView(); return; }
        if (findBar.getVisibility() == View.VISIBLE) { closeFind(); return; }
        if (toolbarFocused()) { focusPage(); return; }
        if (tabs.canGoBack()) { tabs.back(); return; }
        Tab t = tabs.current();
        if (t != null && t.parent != null) { tabs.closeTab(t); return; }
        long now = SystemClock.uptimeMillis();
        if (now - lastBack < 2000) {
            if (isPrivate) exitPrivate(); else finish();
            return;
        }
        lastBack = now;
        if (!isPrivate && tabs.count() > 1) say("Press Back again to leave (tabs are kept)");
        else say(isPrivate ? "Press Back again to close private browsing" : "Press Back again to leave");
    }

    private void exitPrivate() {
        tabs.closeAllIncognito();
        finishAndRemoveTask();
    }

    // ------------------------------------------------------------------ find in page

    private void wireFindBar() {
        findInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { tabs.find(s.toString()); }
            @Override public void afterTextChanged(Editable s) { }
        });
        findInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                hideIme(findInput);
                tabs.findNext(true);
                return true;
            }
        });
        findViewById(R.id.find_prev).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { tabs.findNext(false); } });
        findViewById(R.id.find_next).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { tabs.findNext(true); } });
        findViewById(R.id.find_close).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { closeFind(); } });
    }

    private void openFind() {
        findBar.setVisibility(View.VISIBLE);
        findInput.setText("");
        findCount.setText("");
        findInput.requestFocus();
    }

    private void closeFind() {
        hideIme(findInput);
        findBar.setVisibility(View.GONE);
        tabs.clearFind();
        focusPage();
    }

    // ------------------------------------------------------------------ private browsing

    private void openPrivate(final String url) {
        if (isPrivate) { tabs.newTab(url == null ? tabs.homeUrl() : url, true, true, null); return; }
        if (BrowserApp.isolatedPrivateSupported()) {
            Intent i = new Intent(this, PrivateBrowserActivity.class);
            if (url != null) i.putExtra("url", url);
            startActivity(i);
            return;
        }
        Dialogs.Action open = new Dialogs.Action() {
            @Override public void run() { tabs.newTab(url == null ? UrlUtils.NEW_TAB_URL : url, true, true, null); }
        };
        if (privateWarned) { open.run(); return; }
        privateWarned = true;
        Dialogs.confirm(this, "Private tabs on this device",
                "This Android version can't keep private tabs fully separate. Nothing is saved to history, "
                        + "but when you close the last private tab, cookies and site data are cleared for ALL tabs "
                        + "(you will be signed out of websites).", "Continue", open);
    }

    private void switchToNormal() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(i);
    }

    // ------------------------------------------------------------------ panels

    private Panel panel(String title) {
        final Panel p = new Panel(this, title);
        openPanel = p;
        p.onDismiss(new Runnable() {
            @Override public void run() {
                if (openPanel == p) openPanel = null;
                if (!toolbarFocused()) focusPage();
            }
        });
        return p;
    }

    private void showTabs() {
        final Panel p = panel(isPrivate ? "Private tabs" : "Tabs");
        p.chip("+ New tab", new Runnable() { @Override public void run() {
            p.dismiss();
            tabs.newTab(tabs.homeUrl(), isPrivate, true, null);
        }});
        if (!isPrivate) {
            p.chip("+ Private tab", new Runnable() { @Override public void run() { p.dismiss(); openPrivate(null); } });
        }
        p.chip(isPrivate ? "Close all & exit" : "Close others", new Runnable() { @Override public void run() {
            if (isPrivate) { p.dismiss(); exitPrivate(); return; }
            Tab keep = tabs.current();
            for (int i = tabs.tabs.size() - 1; i >= 0; i--) {
                Tab t = tabs.tabs.get(i);
                if (t != keep && !t.incognito) tabs.closeTab(t);
            }
            fillTabs(p);
        }});
        p.hint("OK: switch to tab    Right: close tab");
        fillTabs(p);
        p.show();
    }

    private void fillTabs(final Panel p) {
        p.clearRows();
        final List<Tab> snapshot = new ArrayList<>(tabs.tabs);
        for (final Tab t : snapshot) {
            String mark = t == tabs.current() ? "● " : "";
            String sub = t.incognito ? "Private • " + UrlUtils.displayUrl(t.url) : UrlUtils.displayUrl(t.url);
            p.row(mark + t.label(), sub, null, new Runnable() { @Override public void run() {
                p.dismiss();
                tabs.switchTo(t);
            }}, "Close", new Runnable() { @Override public void run() {
                tabs.closeTab(t);
                if (tabs.count() == 0) { p.dismiss(); return; }
                fillTabs(p);
                p.focusFirst();
            }});
        }
        if (snapshot.isEmpty()) p.note("No tabs");
    }

    private void showMenu() {
        final Panel p = panel("Menu");
        final Tab t = tabs.current();
        item(p, "New tab", null, new Runnable() { @Override public void run() { tabs.newTab(tabs.homeUrl(), isPrivate, true, null); } });
        if (isPrivate) {
            item(p, "Switch to normal browsing", "Private tabs stay open", new Runnable() { @Override public void run() { switchToNormal(); } });
        } else {
            item(p, "New private tab", BrowserApp.isolatedPrivateSupported() ? "Separate process, separate cookies" : "History is not saved", new Runnable() { @Override public void run() { openPrivate(null); } });
        }
        final Panel.Row bm = p.row("Add bookmark", null, null, null);
        if (t != null && UrlUtils.isHttp(t.url)) {
            final String url = t.url;
            store.isBookmarked(url, new Store.Cb<Boolean>() {
                @Override public void done(final Boolean on) {
                    final boolean marked = on != null && on;
                    bm.setTitle(marked ? "Remove bookmark" : "Add bookmark");
                    bm.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                        if (marked) store.removeBookmark(url); else store.addBookmark(url, t.title);
                        toast(marked ? "Bookmark removed" : "Bookmarked");
                        p.dismiss();
                    }});
                }
            });
        } else {
            bm.main.setVisibility(View.GONE);
        }
        item(p, "Bookmarks", null, new Runnable() { @Override public void run() { showBookmarks(); } });
        item(p, "History", null, new Runnable() { @Override public void run() { showHistory(); } });
        item(p, "Downloads", null, new Runnable() { @Override public void run() { showDownloads(); } });
        item(p, "Find in page", null, new Runnable() { @Override public void run() { openFind(); } });
        final Panel.Row desk = p.row("Desktop site", "Ask sites for their desktop layout", t != null && t.desktop ? "ON" : "OFF", null);
        desk.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            Tab c = tabs.current();
            if (c == null) return;
            tabs.setDesktop(!c.desktop);
            desk.setValue(c.desktop ? "ON" : "OFF");
        }});
        final Panel.Row zoom = p.row("Text size", "OK: larger (wraps around at 200%)", prefs.textZoom() + "%", null);
        zoom.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            int z = prefs.textZoom() + 10;
            if (z > 200) z = 70;
            prefs.textZoom(z);
            tabs.refreshSettings();
            zoom.setValue(z + "%");
        }});
        final Panel.Row cur = p.row("Cursor mode", "Off: arrow keys go to the page (for TV-style sites)", cursorMode ? "ON" : "OFF", null);
        cur.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            toggleCursorMode();
            cur.setValue(cursorMode ? "ON" : "OFF");
        }});
        final Panel.Row fs = p.row("Hide toolbar", "MENU key or pushing the pointer up brings it back", toolbarHidden ? "ON" : "OFF", null);
        fs.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            toolbarHidden = !toolbarHidden;
            fs.setValue(toolbarHidden ? "ON" : "OFF");
            showToolbar(!toolbarHidden);
        }});
        item(p, "Copy page address", null, new Runnable() { @Override public void run() { Tab c = tabs.current(); if (c != null) copy(c.url); } });
        item(p, "Settings", null, new Runnable() { @Override public void run() { showSettings(); } });
        if (isPrivate) {
            item(p, "Close private browsing", "Discards all private data", new Runnable() { @Override public void run() { exitPrivate(); } });
        } else {
            item(p, "Exit", "Tabs are saved", new Runnable() { @Override public void run() { finish(); } });
        }
        p.show();
    }

    private Panel.Row item(final Panel p, String title, String sub, final Runnable r) {
        return p.row(title, sub, null, new Runnable() { @Override public void run() { p.dismiss(); r.run(); } });
    }

    private void showShield() {
        final Panel p = panel("Shields");
        final Tab t = tabs.current();
        final String host = t == null ? null : UrlUtils.hostOf(t.url);
        if (host == null) {
            p.note("Open a website to see its shield status.");
        } else {
            final Panel.Row site = p.row("Shields for " + UrlUtils.registrableDomain(host),
                    "Turn off if a site breaks", tabs.shieldsOnForPage() ? "UP" : "DOWN", null);
            site.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
                tabs.setShieldsForPage(!tabs.shieldsOnForPage());
                site.setValue(tabs.shieldsOnForPage() ? "UP" : "DOWN");
                refreshToolbar();
            }});
        }
        p.row("Blocked on this page", null, String.valueOf(tabs.blockedOnPage()), null);
        p.row("Blocked in total", null, String.format(java.util.Locale.US, "%,d", tabs.totalBlocked()), null);
        p.row("Domains on blocklist", null, String.format(java.util.Locale.US, "%,d", BrowserApp.filters.engine.listSize()), null);
        item(p, "Blocking settings", null, new Runnable() { @Override public void run() { showSettings(); } });
        p.show();
    }

    private void showBookmarks() {
        final Panel p = panel("Bookmarks");
        p.hint("OK: open    Right: remove");
        store.bookmarks(new Store.Cb<List<Store.Entry>>() {
            @Override public void done(List<Store.Entry> list) {
                if (list == null || list.isEmpty()) { p.note("No bookmarks yet. Menu > Add bookmark."); return; }
                for (final Store.Entry e : list) {
                    final Panel.Row[] holder = new Panel.Row[1];
                    holder[0] = p.row(e.title, UrlUtils.displayUrl(e.url), null, new Runnable() { @Override public void run() {
                        p.dismiss();
                        tabs.load(e.url);
                    }}, "Remove", new Runnable() { @Override public void run() {
                        store.removeBookmark(e.url);
                        holder[0].main.setVisibility(View.GONE);
                        if (holder[0].action != null) holder[0].action.setVisibility(View.GONE);
                        p.focusFirst();
                    }});
                }
                p.focusFirst();
            }
        });
        p.show();
    }

    private void showHistory() {
        final Panel p = panel("History");
        p.chip("Clear history", new Runnable() { @Override public void run() {
            store.clearHistory();
            p.clearRows();
            p.note("History cleared");
        }});
        p.hint("OK: open    Right: delete");
        store.history(150, new Store.Cb<List<Store.Entry>>() {
            @Override public void done(List<Store.Entry> list) {
                if (list == null || list.isEmpty()) { p.note("Nothing here yet"); return; }
                for (final Store.Entry e : list) {
                    final Panel.Row[] holder = new Panel.Row[1];
                    holder[0] = p.row(e.title == null || e.title.isEmpty() ? e.url : e.title, UrlUtils.displayUrl(e.url), null,
                            new Runnable() { @Override public void run() { p.dismiss(); tabs.load(e.url); } },
                            "Delete", new Runnable() { @Override public void run() {
                                store.deleteHistory(e.url);
                                holder[0].main.setVisibility(View.GONE);
                                if (holder[0].action != null) holder[0].action.setVisibility(View.GONE);
                                p.focusFirst();
                            }});
                }
            }
        });
        p.show();
    }

    private void showDownloads() {
        final Panel p = panel("Downloads");
        p.hint("OK: open file    Right: remove from list");
        fillDownloads(p);
        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!p.isShowing()) return;
                boolean active = false;
                for (DownloadHelper.Item it : DownloadHelper.list(BrowserActivity.this)) {
                    if (it.status == DownloadManager.STATUS_RUNNING || it.status == DownloadManager.STATUS_PENDING) active = true;
                }
                if (active) {
                    View f = p.dialog.getCurrentFocus();
                    int keep = f == null ? -1 : 0;
                    fillDownloads(p);
                    if (keep >= 0) p.focusFirst();
                }
                ui.postDelayed(this, 2000);
            }
        };
        p.show();
        ui.postDelayed(tick, 2000);
    }

    private void fillDownloads(final Panel p) {
        p.clearRows();
        List<DownloadHelper.Item> items = DownloadHelper.list(this);
        if (items.isEmpty()) { p.note("No downloads yet"); return; }
        for (final DownloadHelper.Item it : items) {
            p.row(it.title, DownloadHelper.statusText(it), null, new Runnable() { @Override public void run() {
                if (it.status == DownloadManager.STATUS_SUCCESSFUL) DownloadHelper.open(BrowserActivity.this, it);
            }}, it.status == DownloadManager.STATUS_SUCCESSFUL ? "Remove" : "Cancel", new Runnable() { @Override public void run() {
                DownloadHelper.remove(BrowserActivity.this, it.id);
                fillDownloads(p);
                p.focusFirst();
            }});
        }
    }

    // ---- settings ----

    private interface BoolGet { boolean get(); }
    private interface BoolSet { void set(boolean v); }

    private void toggle(final Panel p, String title, String sub, final BoolGet g, final BoolSet s) {
        final Panel.Row r = p.row(title, sub, g.get() ? "ON" : "OFF", null);
        r.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            s.set(!g.get());
            r.setValue(g.get() ? "ON" : "OFF");
            tabs.refreshSettings();
            refreshToolbar();
        }});
    }

    private void showSettings() {
        final Panel p = panel("Settings");
        if (!prefs.persistent()) p.hint("Private session: changes here are not saved.");

        p.section("Ad blocking & privacy");
        toggle(p, "Block ads & trackers", "Uses the domain blocklist", new BoolGet() { public boolean get() { return prefs.adblock(); } },
                new BoolSet() { public void set(boolean v) { prefs.adblock(v); } });
        toggle(p, "Hide leftover ad boxes", "Cosmetic filtering", new BoolGet() { public boolean get() { return prefs.cosmetic(); } },
                new BoolSet() { public void set(boolean v) { prefs.cosmetic(v); } });
        toggle(p, "Block third-party cookies", null, new BoolGet() { public boolean get() { return prefs.blockThirdPartyCookies(); } },
                new BoolSet() { public void set(boolean v) { prefs.blockThirdPartyCookies(v); } });
        toggle(p, "Upgrade to HTTPS", "Falls back to HTTP when a site has no HTTPS", new BoolGet() { public boolean get() { return prefs.httpsUpgrade(); } },
                new BoolSet() { public void set(boolean v) { prefs.httpsUpgrade(v); } });
        toggle(p, "Remove tracking parameters", "utm_*, fbclid, gclid …", new BoolGet() { public boolean get() { return prefs.stripTracking(); } },
                new BoolSet() { public void set(boolean v) { prefs.stripTracking(v); } });
        long up = prefs.listUpdated();
        final Panel.Row upd = p.row("Update filter lists", up == 0 ? "Using the list bundled with the app"
                : "Last updated " + android.text.format.DateUtils.getRelativeTimeSpanString(up), null, null);
        upd.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            upd.setValue("…");
            BrowserApp.filters.update(prefs.customListUrl(), new FilterManager.UpdateCb() {
                @Override public void done(boolean ok, String msg) {
                    upd.setValue(ok ? "OK" : "FAILED");
                    if (ok) prefs.listUpdated(System.currentTimeMillis());
                    toast(msg);
                }
            });
        }});
        final Panel.Row custom = p.row("Extra filter list", prefs.customListUrl().isEmpty() ? "https:// link to a hosts or domain list" : prefs.customListUrl(), null, null);
        custom.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            Dialogs.text(BrowserActivity.this, "Extra filter list URL (https)", prefs.customListUrl(), new Dialogs.TextCb() {
                @Override public void done(String t) {
                    prefs.customListUrl(t);
                    custom.sub.setText(t.isEmpty() ? "https:// link to a hosts or domain list" : t);
                    custom.sub.setVisibility(View.VISIBLE);
                }
            });
        }});

        p.section("Browsing");
        final Panel.Row se = p.row("Search engine", null, SearchEngines.NAMES[prefs.searchEngine()], null);
        se.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            Dialogs.choose(BrowserActivity.this, "Search engine", SearchEngines.NAMES, prefs.searchEngine(),
                    new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int which) {
                            prefs.searchEngine(which);
                            se.setValue(SearchEngines.NAMES[which]);
                        }
                    });
        }});
        final Panel.Row home = p.row("Home page", prefs.homeUrl().isEmpty() ? "New tab page" : prefs.homeUrl(), null, null);
        home.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            Dialogs.text(BrowserActivity.this, "Home page (empty = new tab page)", prefs.homeUrl(), new Dialogs.TextCb() {
                @Override public void done(String t) {
                    String u = t.isEmpty() ? "" : UrlUtils.resolveInput(t, SearchEngines.template(prefs.searchEngine()));
                    prefs.homeUrl(u == null ? "" : u);
                    home.sub.setText(prefs.homeUrl().isEmpty() ? "New tab page" : prefs.homeUrl());
                }
            });
        }});
        toggle(p, "Desktop sites by default", null, new BoolGet() { public boolean get() { return prefs.desktopDefault(); } },
                new BoolSet() { public void set(boolean v) { prefs.desktopDefault(v); } });
        final String[] zooms = {"70%", "85%", "100%", "115%", "130%", "150%", "175%", "200%"};
        final int[] zoomVals = {70, 85, 100, 115, 130, 150, 175, 200};
        final Panel.Row tz = p.row("Text size", null, prefs.textZoom() + "%", null);
        tz.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            int sel = 2;
            for (int i = 0; i < zoomVals.length; i++) if (zoomVals[i] == prefs.textZoom()) sel = i;
            Dialogs.choose(BrowserActivity.this, "Text size", zooms, sel, new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int which) {
                    prefs.textZoom(zoomVals[which]);
                    tabs.refreshSettings();
                    tz.setValue(zooms[which]);
                }
            });
        }});
        toggle(p, "JavaScript", "Turning off breaks most modern sites", new BoolGet() { public boolean get() { return prefs.javascript(); } },
                new BoolSet() { public void set(boolean v) { prefs.javascript(v); } });
        toggle(p, "Block images", "Saves data and memory", new BoolGet() { public boolean get() { return prefs.blockImages(); } },
                new BoolSet() { public void set(boolean v) { prefs.blockImages(v); } });
        toggle(p, "Allow video autoplay", null, new BoolGet() { public boolean get() { return prefs.autoplay(); } },
                new BoolSet() { public void set(boolean v) { prefs.autoplay(v); } });

        p.section("Remote control");
        toggle(p, "Pointer mode", "Arrow keys move an on-screen pointer", new BoolGet() { public boolean get() { return prefs.cursorMode(); } },
                new BoolSet() { public void set(boolean v) { prefs.cursorMode(v); cursorMode = v; } });
        final Panel.Row sp = p.row("Pointer speed", "OK: cycle 1–5", String.valueOf(prefs.cursorSpeed()), null);
        sp.main.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            int s = prefs.cursorSpeed() % 5 + 1;
            prefs.cursorSpeed(s);
            sp.setValue(String.valueOf(s));
        }});

        p.section("Memory & data");
        toggle(p, "Restore tabs on start", null, new BoolGet() { public boolean get() { return prefs.restoreTabs(); } },
                new BoolSet() { public void set(boolean v) { prefs.restoreTabs(v); } });
        toggle(p, "Free memory in background", "Unloads the page when you leave the app", new BoolGet() { public boolean get() { return prefs.memorySaver(); } },
                new BoolSet() { public void set(boolean v) { prefs.memorySaver(v); } });
        item(p, "Clear browsing data", "History, cookies, cache, site data", new Runnable() { @Override public void run() {
            Dialogs.confirm(BrowserActivity.this, "Clear browsing data?",
                    "This clears history, cookies, cache and site data. Bookmarks are kept.", "Clear", new Dialogs.Action() {
                        @Override public void run() {
                            store.clearHistory();
                            tabs.wipeSiteData();
                            toast("Browsing data cleared");
                        }
                    });
        }});
        p.row("About", "Lightest Browser 0.1 • uses the system WebView", null, null);
        p.show();
    }

    // ------------------------------------------------------------------ suggestions

    private final class SuggestAdapter extends BaseAdapter implements Filterable {
        private List<Store.Entry> items = new ArrayList<>();

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int i) { return items.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View v, ViewGroup parent) {
            TextView t = v instanceof TextView ? (TextView) v : new TextView(BrowserActivity.this);
            Store.Entry e = items.get(i);
            t.setSingleLine(true);
            t.setTextSize(18);
            t.setTextColor(Ui.TEXT);
            t.setBackgroundColor(Ui.PANEL);
            t.setPadding(Ui.dp(BrowserActivity.this, 16), Ui.dp(BrowserActivity.this, 10), Ui.dp(BrowserActivity.this, 16), Ui.dp(BrowserActivity.this, 10));
            t.setText(e.title == null || e.title.isEmpty() ? UrlUtils.displayUrl(e.url) : e.title + "  —  " + UrlUtils.displayUrl(e.url));
            return t;
        }

        @Override public Filter getFilter() {
            return new Filter() {
                @Override protected FilterResults performFiltering(CharSequence c) {
                    FilterResults r = new FilterResults();
                    List<Store.Entry> out = c == null || c.length() < 2 ? new ArrayList<Store.Entry>() : store.suggestSync(c.toString(), 6);
                    r.values = out;
                    r.count = out.size();
                    return r;
                }
                @SuppressWarnings("unchecked")
                @Override protected void publishResults(CharSequence c, FilterResults r) {
                    items = (List<Store.Entry>) r.values;
                    if (items.isEmpty()) notifyDataSetInvalidated(); else notifyDataSetChanged();
                }
                @Override public CharSequence convertResultToString(Object o) { return ((Store.Entry) o).url; }
            };
        }
    }
}
