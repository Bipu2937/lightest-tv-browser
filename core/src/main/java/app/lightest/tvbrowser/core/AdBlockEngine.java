package app.lightest.tvbrowser.core;

import java.util.Locale;

/**
 * Request-level ad and tracker blocking. Combines a domain blocklist (HostSet) with a short list
 * of URL path patterns that only apply to third-party requests. Thread-safe: shouldBlock() is
 * called from WebView's IO threads.
 */
public final class AdBlockEngine {

    /** Path fragments that mark ad/tracking endpoints. Matched on third-party requests only. */
    private static final String[] THIRD_PARTY_PATTERNS = {
            "/pagead/", "/adsbygoogle", "/show_ads", "/adserver", "/ad_server", "/adframe", "/ad-frame",
            "/adview", "/admanager/", "/adsense/", "/doubleclick/", "/prebid", "/vast.xml", "/vpaid",
            "/advert/", "/adverts/", "/banners/ad", "/ads/banner", "/ads/js", "/ads.js", "/ads/ads.",
            "/analytics.js", "/ga.js", "/fbevents.js", "/hotjar-", "/pixel.gif", "/tracking.js",
            "/track/event", "/beacon.js", "/collect?v=1&", "/utag.js"
    };

    private volatile HostSet hosts = HostSet.EMPTY;

    public void setHosts(HostSet set) {
        this.hosts = set == null ? HostSet.EMPTY : set;
    }

    public int listSize() {
        return hosts.size();
    }

    /** True if this host (or a parent domain) is on the blocklist. */
    public boolean isBlockedHost(String host) {
        return host != null && hosts.containsHostOrParent(host);
    }

    /**
     * Decide whether a sub-resource request should be blocked.
     *
     * @param url      full request URL
     * @param pageHost host of the top-level page, or null if unknown
     */
    public boolean shouldBlock(String url, String pageHost) {
        String scheme = UrlUtils.schemeOf(url);
        if (scheme == null) return false;
        if (!(scheme.equals("http") || scheme.equals("https") || scheme.equals("ws") || scheme.equals("wss"))) {
            return false;
        }
        String host = UrlUtils.hostOf(url);
        if (host == null) return false;
        if (host.equals(UrlUtils.INTERNAL_HOST)) return false;

        boolean firstParty = pageHost != null && UrlUtils.sameSite(host, pageHost);
        if (firstParty) return false;

        if (hosts.containsHostOrParent(host)) return true;

        String lower = url.toLowerCase(Locale.ROOT);
        for (String p : THIRD_PARTY_PATTERNS) {
            if (lower.indexOf(p) >= 0) return true;
        }
        return false;
    }
}
