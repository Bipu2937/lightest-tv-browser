# Lightest Browser

A small web browser for **very low-end Android TVs** (built with 512 MB RAM / 4 GB storage in mind),
with built-in ad and tracker blocking in the spirit of Brave Shields, and a full set of normal browser
features that work with only a D-pad remote.

No third-party libraries. No AndroidX. No bundled browser engine: it uses the phone/TV's own
**Android System WebView**, so the APK is under 1 MB and the engine is shared with the system.

## Features

| Area | What you get |
|---|---|
| Ad & tracker blocking | 87k-domain blocklist (compact 8-bytes-per-domain index, ~0.7 MB RAM), third-party URL patterns, hiding of leftover ad boxes, per-site Shields on/off, blocked counter per page and in total, in-app list update + optional extra list URL |
| Privacy | Third-party cookies blocked, HTTPS-first with automatic HTTP fallback, tracking parameters removed (`utm_*`, `fbclid`, `gclid`, …), popups blocked, camera/mic/location always denied, device model hidden in the User-Agent |
| Tabs | Open, switch, close, close others, background-open from a link; session restore |
| Private browsing | No history, own tab list. On Android 9+ it runs in a **separate process with its own cookie/storage directory**, wiped on exit (see "Private browsing" below) |
| Downloads | System DownloadManager (no extra service in our process), confirm dialog, progress list, open/remove, installs `.apk` files via the system installer |
| The usual | Address bar with history/bookmark suggestions and voice search, bookmarks, history, find in page, desktop-site toggle, text size, fullscreen video with play/pause/seek keys, file upload, HTTP auth, JS dialogs, certificate warnings, new-tab page with bookmark tiles, search-engine choice (DuckDuckGo, Brave Search, Google, Bing, Startpage, Ecosia, Yandex) |

## Remote control

| Key | Action |
|---|---|
| D-pad | Move the on-screen pointer. Pushing past the top/bottom/left/right edge scrolls the page |
| OK | Click |
| Hold OK | Link/image menu (open in new tab, private tab, copy, download) |
| Push up at the page top | Move to the toolbar (back, forward, reload, address bar, shields, tabs, menu) |
| MENU | Toggle between toolbar and page |
| Back | Close dialog → exit video → back in history → close child tab → press twice to leave |
| CH+/CH−, Page Up/Down | Scroll a page |
| Play/Pause, FF, Rewind | Control the page's video (D-pad left/right/OK also work in fullscreen video) |
| Red / Green / Yellow / Blue | Pointer mode toggle / Tabs / Bookmarks / Menu (remotes that have them) |

Sites built for TVs (YouTube TV-style apps) want raw arrow keys: switch **Menu → Cursor mode** off and
the arrows go straight to the page.

## How it stays light

* **One WebView.** Background tabs are only a saved-state bundle (a few KB). Switching tabs restores that
  state into the same WebView. A normal browser keeps a renderer per tab, which would not fit in 512 MB.
* **Frees memory when you leave** the app (Settings → *Free memory in background*); tabs are restored on return.
* **Renderer crash recovery:** if Android kills the WebView's renderer for memory, the page reloads instead of the app crashing.
* Blocklist is a sorted `long[]` of 64-bit hashes, binary-searched; no per-domain objects.
* No images/fonts bundled; UI is built from vector drawables and plain framework widgets.
* Optional *Block images* mode for very slow connections.

## Build

You need JDK 17 and the Android SDK (platform 34), or just use GitHub Actions.

```
./gradlew :core:test            # unit tests for the blocking engine and URL logic
./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease  # minified; signed with the debug key so it installs as-is
```

Every push builds the APK in **GitHub Actions** (`.github/workflows/android.yml`); download it from the run's *Artifacts*.
Open the folder in Android Studio and it also just works.

### Install on the TV

* `adb connect <tv-ip>` then `adb install app-debug.apk`, or
* put the APK on a USB stick / cloud link and open it with a file manager or the *Downloader* app (enable "install unknown apps" for that app).

## Updating the bundled blocklist

`tools/update-blocklist.sh` downloads StevenBlack's hosts list and rebuilds `app/src/main/assets/blocklist.bin`.
On the TV, *Settings → Update filter lists* does the same at runtime (plus your own list URL, if set).
Hosts files, plain domain lists and the `||domain^` subset of Adblock Plus syntax are understood.
Full uBlock/EasyList rules (cosmetic scripts, regexes, `$` options) are not: this is hostname blocking.

## Private browsing: what it does and doesn't do

* **Android 9+ (API 28+):** private tabs run in the `:private` process, which uses
  `WebView.setDataDirectorySuffix("private")`, so its cookies, cache and storage are a separate jar from normal
  browsing. Closing private browsing clears them and kills that process. Settings changes made there aren't saved.
  Cost: a second process while it's open (roughly +60–150 MB), so close it when you're done on a 512 MB box.
* **Android 5–8:** no separate profile is possible. Private tabs save no history and don't use the cache, but when the
  last private tab closes, cookies and site data are cleared for *all* tabs. The app warns before first use.
* Downloads made in private mode still appear in the system Downloads folder.

## Status and known limits

Honest state of verification: the Java code compiles against the Android 14 and Android 5.0 framework jars, resources link
with `aapt`, a signed APK assembles, and the blocking engine, list parser and URL logic have 10 passing unit tests.
**It has not been run on a device or emulator yet** (the build sandbox had no emulator and no access to Google's SDK
servers), so expect to find rough edges in remote-control feel and layout. Please report them.

* Needs an up-to-date **Android System WebView**; on boxes without Play Store it may be old. Modern sites need Chrome ~100+.
* No DRM streaming sites (Netflix etc.) in a WebView, and YouTube ad-skipping tricks are not included.
* Scrolling uses `scrollBy`, so pages that scroll inside an inner container (some web apps) may need the page's own focus (Cursor mode off).
* `blob:` and `data:` downloads aren't supported. Passwords aren't saved. UI text is English only (strings are in code).
* APK is signed with the debug key; use your own key if you plan to distribute it.

## Layout

```
core/   pure Java: HostSet, ListParser, AdBlockEngine, UrlUtils (+ JUnit tests)
app/    Android app: TabController (WebView + tabs), BrowserActivity (remote/UI), Panel (lists), Store (SQLite)
tools/  blocklist rebuild script
```
