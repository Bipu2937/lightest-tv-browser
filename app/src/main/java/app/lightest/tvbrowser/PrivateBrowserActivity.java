package app.lightest.tvbrowser;

/**
 * Same UI as the normal browser, but declared with android:process=":private" so it runs in its
 * own process with its own WebView data directory (see BrowserApp). Closing it wipes that data.
 */
public final class PrivateBrowserActivity extends BrowserActivity { }
