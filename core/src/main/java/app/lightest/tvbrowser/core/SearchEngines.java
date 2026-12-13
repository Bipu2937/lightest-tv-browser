package app.lightest.tvbrowser.core;

/** Built-in search engines. "%s" in the template is replaced by the URL-encoded query. */
public final class SearchEngines {
    private SearchEngines() {}

    public static final String[] NAMES = {
            "DuckDuckGo", "Brave Search", "Google", "Bing", "Startpage", "Ecosia", "Yandex"};
    public static final String[] TEMPLATES = {
            "https://duckduckgo.com/?q=%s",
            "https://search.brave.com/search?q=%s",
            "https://www.google.com/search?q=%s",
            "https://www.bing.com/search?q=%s",
            "https://www.startpage.com/do/search?q=%s",
            "https://www.ecosia.org/search?q=%s",
            "https://yandex.com/search/?text=%s"};

    public static String template(int index) {
        return TEMPLATES[index >= 0 && index < TEMPLATES.length ? index : 0];
    }
}
