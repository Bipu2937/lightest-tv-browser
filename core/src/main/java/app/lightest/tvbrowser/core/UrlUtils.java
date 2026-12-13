package app.lightest.tvbrowser.core;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** URL helpers with no Android dependencies, so they run on any thread and in JVM tests. */
public final class UrlUtils {
    private UrlUtils() {}

    /** Internal pages are served from this fake https origin by the app itself. */
    public static final String INTERNAL_HOST = "lite.invalid";
    public static final String NEW_TAB_URL = "https://" + INTERNAL_HOST + "/newtab";

    private static final Set<String> TWO_LEVEL = new HashSet<>(Arrays.asList(
            "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "com.au", "net.au", "org.au", "edu.au",
            "co.nz", "org.nz", "co.jp", "ne.jp", "or.jp", "ac.jp", "co.in", "net.in", "org.in",
            "com.br", "net.br", "com.cn", "net.cn", "org.cn", "com.mx", "com.tr", "com.sg", "com.hk",
            "com.tw", "co.za", "co.kr", "co.id", "com.ar", "com.co", "com.ua", "com.pl", "com.my",
            "com.ph", "com.vn", "com.pk", "com.bd", "com.eg", "com.sa", "co.il", "co.th", "com.ng"));

    private static final String[] TRACKING_PREFIXES = {"utm_", "mtm_", "pk_", "hsa_"};
    private static final Set<String> TRACKING_PARAMS = new HashSet<>(Arrays.asList(
            "fbclid", "gclid", "gclsrc", "dclid", "msclkid", "yclid", "twclid", "ttclid", "li_fat_id",
            "mc_eid", "mc_cid", "igshid", "_hsenc", "_hsmi", "__hssc", "__hstc", "__hsfp", "hsctatracking",
            "vero_id", "vero_conv", "oly_enc_id", "oly_anon_id", "wickedid", "rb_clickid", "s_cid",
            "ml_subscriber", "ml_subscriber_hash", "_openstat", "mkt_tok", "srsltid"));

    /** Lowercase host of an http(s)/ws(s) URL, or null. Handles userinfo, ports and [ipv6]. */
    public static String hostOf(String url) {
        if (url == null) return null;
        int s = url.indexOf("://");
        if (s < 0) return null;
        int start = s + 3;
        int end = url.length();
        for (int i = start; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String auth = url.substring(start, end);
        int at = auth.lastIndexOf('@');
        if (at >= 0) auth = auth.substring(at + 1);
        if (auth.startsWith("[")) {
            int rb = auth.indexOf(']');
            return rb < 0 ? null : auth.substring(0, rb + 1).toLowerCase(Locale.ROOT);
        }
        int colon = auth.lastIndexOf(':');
        if (colon >= 0) auth = auth.substring(0, colon);
        if (auth.isEmpty()) return null;
        return auth.toLowerCase(Locale.ROOT);
    }

    public static String schemeOf(String url) {
        if (url == null) return null;
        int i = url.indexOf(':');
        if (i <= 0) return null;
        for (int k = 0; k < i; k++) {
            char c = url.charAt(k);
            if (!(Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '.')) return null;
        }
        return url.substring(0, i).toLowerCase(Locale.ROOT);
    }

    public static boolean isHttp(String url) {
        String s = schemeOf(url);
        return "http".equals(s) || "https".equals(s);
    }

    public static boolean isInternal(String url) {
        return INTERNAL_HOST.equals(hostOf(url));
    }

    /** Approximate registrable domain ("a.b.example.co.uk" -> "example.co.uk"). */
    public static String registrableDomain(String host) {
        if (host == null) return null;
        if (host.startsWith("[") || isIpv4(host)) return host;
        String[] l = host.split("\\.");
        if (l.length <= 2) return host;
        String last2 = l[l.length - 2] + "." + l[l.length - 1];
        if (TWO_LEVEL.contains(last2)) return l[l.length - 3] + "." + last2;
        return last2;
    }

    public static boolean sameSite(String hostA, String hostB) {
        if (hostA == null || hostB == null) return false;
        return registrableDomain(hostA).equals(registrableDomain(hostB));
    }

    private static boolean isIpv4(String h) {
        return h.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }

    /** Heuristic: should this omnibox input be treated as an address rather than a search? */
    public static boolean looksLikeUrl(String input) {
        String s = input.trim();
        if (s.isEmpty() || s.indexOf(' ') >= 0) return false;
        if (s.equals("about:blank")) return true;
        String scheme = schemeOf(s);
        if (scheme != null && s.startsWith(scheme + "://")) return true;
        String hostPart = s;
        int cut = indexOfAny(hostPart, "/?#");
        if (cut >= 0) hostPart = hostPart.substring(0, cut);
        int colon = hostPart.lastIndexOf(':');
        if (colon > 0 && hostPart.substring(colon + 1).matches("\\d{1,5}")) hostPart = hostPart.substring(0, colon);
        if (hostPart.equalsIgnoreCase("localhost") || isIpv4(hostPart)) return true;
        int dot = hostPart.lastIndexOf('.');
        if (dot <= 0 || dot == hostPart.length() - 1) return false;
        String tld = hostPart.substring(dot + 1);
        if (tld.length() < 2 || !tld.matches("[A-Za-z]{2,24}")) return false;
        return hostPart.matches("[A-Za-z0-9._-]+");
    }

    private static int indexOfAny(String s, String chars) {
        for (int i = 0; i < s.length(); i++) if (chars.indexOf(s.charAt(i)) >= 0) return i;
        return -1;
    }

    /**
     * Turns omnibox input into a loadable URL. URL-like input gets https:// (HTTPS-first);
     * everything else becomes a search using the template ("%s" is replaced by the query).
     * Returns null for empty input.
     */
    public static String resolveInput(String input, String searchTemplate) {
        if (input == null) return null;
        String s = input.trim();
        if (s.isEmpty()) return null;
        if (looksLikeUrl(s)) {
            if (s.equals("about:blank")) return s;
            String scheme = schemeOf(s);
            if (scheme != null && s.startsWith(scheme + "://")) {
                return isHttp(s) ? s : searchUrl(searchTemplate, s);
            }
            String host = s.startsWith("localhost") || isIpv4(s.split("[:/?#]")[0]) ? "http://" : "https://";
            return host + s;
        }
        return searchUrl(searchTemplate, s);
    }

    public static String searchUrl(String template, String query) {
        String enc;
        try {
            enc = URLEncoder.encode(query, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            enc = query;
        }
        return template.replace("%s", enc);
    }

    public static String upgradeToHttps(String url) {
        return url.startsWith("http://") ? "https://" + url.substring(7) : url;
    }

    public static String downgradeToHttp(String url) {
        return url.startsWith("https://") ? "http://" + url.substring(8) : url;
    }

    /** Removes well-known tracking query parameters. Returns the same string when nothing changed. */
    public static String stripTracking(String url) {
        if (!isHttp(url)) return url;
        int q = url.indexOf('?');
        if (q < 0) return url;
        int frag = url.indexOf('#');
        int qEnd = frag >= 0 && frag > q ? frag : url.length();
        String query = url.substring(q + 1, qEnd);
        if (query.isEmpty()) return url;
        StringBuilder kept = new StringBuilder();
        boolean removed = false;
        for (String p : query.split("&")) {
            if (p.isEmpty()) continue;
            int eq = p.indexOf('=');
            String name = (eq < 0 ? p : p.substring(0, eq)).toLowerCase(Locale.ROOT);
            if (isTrackingParam(name)) {
                removed = true;
            } else {
                if (kept.length() > 0) kept.append('&');
                kept.append(p);
            }
        }
        if (!removed) return url;
        StringBuilder out = new StringBuilder(url.substring(0, q));
        if (kept.length() > 0) out.append('?').append(kept);
        if (qEnd < url.length()) out.append(url.substring(qEnd));
        return out.toString();
    }

    private static boolean isTrackingParam(String name) {
        if (TRACKING_PARAMS.contains(name)) return true;
        for (String p : TRACKING_PREFIXES) if (name.startsWith(p)) return true;
        return false;
    }

    /** Short text for the address bar: no scheme, no leading www. */
    public static String displayUrl(String url) {
        if (url == null) return "";
        if (isInternal(url)) return "";
        String u = url;
        if (u.startsWith("https://")) u = u.substring(8);
        else if (u.startsWith("http://")) u = u.substring(7);
        if (u.startsWith("www.")) u = u.substring(4);
        if (u.endsWith("/") && u.indexOf('/') == u.length() - 1) u = u.substring(0, u.length() - 1);
        return u;
    }
}
