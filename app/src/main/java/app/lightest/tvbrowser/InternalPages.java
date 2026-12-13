package app.lightest.tvbrowser;

import android.webkit.WebResourceResponse;
import app.lightest.tvbrowser.core.UrlUtils;
import java.io.ByteArrayInputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/** HTML for the built-in pages, plus the empty replies used for blocked requests. */
final class InternalPages {
    private InternalPages() {}

    private static final byte[] GIF_1X1 = {
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00, (byte) 0x80, 0x00, 0x00,
            0x00, 0x00, 0x00, (byte) 0xff, (byte) 0xff, (byte) 0xff, 0x21, (byte) 0xf9, 0x04, 0x01, 0x00,
            0x00, 0x00, 0x00, 0x2c, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02, 0x02,
            0x44, 0x01, 0x00, 0x3b};

    private static final String CSS =
            "body{margin:0;background:#111419;color:#eef1f6;font:22px sans-serif;text-align:center}"
            + "h1{font-size:34px;margin:48px 0 8px}p{color:#9aa4b5;margin:6px 0}"
            + "form{margin:28px auto;width:70%}input{width:100%;box-sizing:border-box;padding:16px 22px;"
            + "font-size:24px;border-radius:30px;border:3px solid #2c3442;background:#0e1116;color:#eef1f6}"
            + "input:focus{border-color:#fb7a3c;outline:none}"
            + ".g{display:flex;flex-wrap:wrap;justify-content:center;margin:20px 6%}"
            + ".t{display:block;width:200px;margin:10px;padding:18px 10px;border-radius:14px;background:#1b2029;"
            + "color:#eef1f6;text-decoration:none;border:3px solid transparent;overflow:hidden}"
            + ".t:focus,.t:hover{border-color:#fb7a3c;background:#33415c;outline:none}"
            + ".l{display:block;width:52px;height:52px;line-height:52px;margin:0 auto 8px;border-radius:26px;"
            + "background:#fb7a3c;color:#111419;font-size:28px;font-weight:bold}"
            + ".n{display:block;font-size:18px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + "a.b{display:inline-block;margin:18px;padding:14px 30px;border-radius:12px;background:#fb7a3c;"
            + "color:#111419;text-decoration:none;font-weight:bold}a.b:focus{outline:4px solid #fff}"
            + ".s{color:#5bd08a}";

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&#39;"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; }
    }

    private static String page(String title, String body) {
        return "<!DOCTYPE html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>" + esc(title) + "</title><style>" + CSS + "</style></head><body>" + body + "</body></html>";
    }

    static String newTab(List<Store.Entry> bookmarks, long totalBlocked, boolean priv, boolean shields) {
        StringBuilder sb = new StringBuilder();
        sb.append("<h1>").append(priv ? "Private browsing" : "Lightest Browser").append("</h1>");
        if (priv) sb.append("<p>History, cookies and site data from this window are discarded when you close it.</p>");
        else sb.append("<p class='s'>").append(String.format(Locale.US, "%,d", totalBlocked))
                .append(" ads &amp; trackers blocked").append(shields ? "" : " (shields are OFF)").append("</p>");
        sb.append("<form action='https://").append(UrlUtils.INTERNAL_HOST).append("/search' method='get'>")
                .append("<input name='q' type='text' placeholder='Search or type address' autocomplete='off'></form>");
        sb.append("<div class='g'>");
        int n = 0;
        for (Store.Entry e : bookmarks) {
            if (n++ >= 24) break;
            String name = e.title == null || e.title.isEmpty() ? e.url : e.title;
            String host = UrlUtils.hostOf(e.url);
            String letter = (host == null ? name : host.startsWith("www.") ? host.substring(4) : host);
            letter = letter.isEmpty() ? "?" : letter.substring(0, 1).toUpperCase(Locale.ROOT);
            sb.append("<a class='t' href=\"").append(esc(e.url)).append("\"><span class='l'>")
                    .append(esc(letter)).append("</span><span class='n'>").append(esc(name)).append("</span></a>");
        }
        sb.append("</div>");
        if (bookmarks.isEmpty()) sb.append("<p>Bookmarks you add will show up here.</p>");
        return page("New tab", sb.toString());
    }

    static String blocked(String url) {
        String host = UrlUtils.hostOf(url);
        return page("Blocked", "<h1>Blocked by shields</h1><p>" + esc(host) + " is on the ad &amp; tracker list.</p>"
                + "<a class='b' href=\"https://" + UrlUtils.INTERNAL_HOST + "/proceed?u=" + enc(url) + "\">Proceed anyway</a>");
    }

    static String error(String url, String desc) {
        return page("Can't open page", "<h1>Can't open this page</h1><p>" + esc(UrlUtils.hostOf(url)) + "</p><p>"
                + esc(desc) + "</p><a class='b' href=\"https://" + UrlUtils.INTERNAL_HOST + "/reload?u=" + enc(url)
                + "\">Try again</a>");
    }

    static WebResourceResponse html(String body) {
        HashMap<String, String> h = new HashMap<>();
        h.put("Cache-Control", "no-store");
        return new WebResourceResponse("text/html", "UTF-8", 200, "OK", h,
                new ByteArrayInputStream(body.getBytes(Charset.forName("UTF-8"))));
    }

    /** A harmless stand-in for a blocked request, typed by file extension so pages don't error. */
    static WebResourceResponse emptyFor(String url) {
        String u = url;
        int cut = u.indexOf('?');
        if (cut >= 0) u = u.substring(0, cut);
        u = u.toLowerCase(Locale.ROOT);
        String mime;
        byte[] data = new byte[0];
        if (u.endsWith(".js") || u.endsWith(".mjs")) mime = "application/javascript";
        else if (u.endsWith(".css")) mime = "text/css";
        else if (u.endsWith(".html") || u.endsWith(".htm")) mime = "text/html";
        else if (u.endsWith(".json")) mime = "application/json";
        else if (u.endsWith(".gif") || u.endsWith(".png") || u.endsWith(".jpg") || u.endsWith(".jpeg")
                || u.endsWith(".webp") || u.endsWith(".ico") || u.endsWith(".svg")) {
            mime = "image/gif";
            data = GIF_1X1;
        } else mime = "text/plain";
        return new WebResourceResponse(mime, "UTF-8", new ByteArrayInputStream(data));
    }
}
