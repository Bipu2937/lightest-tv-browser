package app.lightest.tvbrowser.core;

/**
 * Very small element-hiding stylesheet for ad containers that survive network blocking.
 * Only widely used, unambiguous ad selectors are listed to keep false positives low.
 */
public final class CosmeticFilter {
    private CosmeticFilter() {}

    private static final String[] SELECTORS = {
            "ins.adsbygoogle", ".adsbygoogle", "[id^='google_ads_']", "[id^='div-gpt-ad']",
            "iframe[src*='doubleclick.net']", "iframe[src*='googlesyndication.com']",
            "iframe[id^='google_ads_iframe']", "[data-ad-slot]", "[data-ad-client]",
            "[id^='taboola-']", "[class*='taboola']", ".OUTBRAIN", "[id^='outbrain']",
            "[class*='ad-banner']", "[id*='ad-banner']", ".ad-container", ".ad-wrapper", ".advert",
            ".advertisement", "#advertisement", ".sponsored-ad", "amp-ad", "amp-embed",
            "[aria-label='Advertisement']", ".GoogleActiveViewElement", ".mgid-widget",
            "#mgid-container", ".revcontent", "[id^='rcjsload']", "a[href*='doubleclick.net/']",
            "a[href*='googleadservices.com/']"
    };

    public static final String CSS;
    /** JavaScript that installs the stylesheet once per document. */
    public static final String INJECT_JS;

    static {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < SELECTORS.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(SELECTORS[i]);
        }
        sb.append("{display:none!important}");
        CSS = sb.toString();
        INJECT_JS = "(function(){try{if(document.getElementById('__lt_ab'))return;"
                + "var s=document.createElement('style');s.id='__lt_ab';"
                + "s.textContent=\"" + CSS.replace("\\", "\\\\").replace("\"", "\\\"") + "\";"
                + "(document.head||document.documentElement).appendChild(s);}catch(e){}})();";
    }
}
