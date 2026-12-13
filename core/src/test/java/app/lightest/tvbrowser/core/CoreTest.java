package app.lightest.tvbrowser.core;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class CoreTest {

    private static HostSet set(String... d) {
        HostSet.Builder b = new HostSet.Builder();
        for (String s : d) b.add(s);
        return b.build();
    }

    @Test public void hostSetMatchesExactAndParents() {
        HostSet s = set("ads.example.com", "tracker.net");
        assertTrue(s.containsHostOrParent("ads.example.com"));
        assertTrue(s.containsHostOrParent("x.y.ads.example.com"));
        assertTrue(s.containsHostOrParent("TRACKER.net"));
        assertTrue(s.containsHostOrParent("cdn.tracker.net"));
        assertFalse(s.containsHostOrParent("example.com"));
        assertFalse(s.containsHostOrParent("nottracker.net"));
        assertFalse(s.containsHostOrParent("net"));
        assertFalse(s.containsHostOrParent(""));
    }

    @Test public void hostSetDedupesAndRoundTrips() throws Exception {
        HostSet s = set("a.com", "b.com", "a.com", "c.org");
        assertEquals(3, s.size());
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        s.writeTo(bo);
        HostSet r = HostSet.readFrom(new ByteArrayInputStream(bo.toByteArray()));
        assertEquals(3, r.size());
        assertTrue(r.containsExact("c.org"));
        assertFalse(r.containsExact("d.org"));
    }

    @Test(expected = java.io.IOException.class)
    public void hostSetRejectsGarbage() throws Exception {
        HostSet.readFrom(new ByteArrayInputStream(new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9}));
    }

    @Test public void parserHandlesFormats() throws Exception {
        String text = "# comment\n! abp comment\n[Adblock Plus]\n\n"
                + "127.0.0.1 localhost\n0.0.0.0 ads.one.com\n0.0.0.0 two.com # trailing\n"
                + "plain.three.org\n||four.net^\n||five.net^$third-party\n||six.net/path\n"
                + "||seven.net^$domain=foo.com\n@@||allowed.com^\n/regex/\n0.0.0.0 0.0.0.0\n1.2.3.4\n"
                + "bad_host!.com\nUPPER.Case.COM\n";
        HostSet.Builder b = new HostSet.Builder();
        ListParser.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)), b);
        HostSet s = b.build();
        assertTrue(s.containsExact("ads.one.com"));
        assertTrue(s.containsExact("two.com"));
        assertTrue(s.containsExact("plain.three.org"));
        assertTrue(s.containsExact("four.net"));
        assertTrue(s.containsExact("five.net"));
        assertTrue(s.containsExact("upper.case.com"));
        assertFalse(s.containsExact("six.net"));
        assertFalse(s.containsExact("seven.net"));
        assertFalse(s.containsExact("allowed.com"));
        assertFalse(s.containsExact("localhost"));
        assertEquals(6, s.size());
    }

    @Test public void engineBlocksThirdPartyOnly() {
        AdBlockEngine e = new AdBlockEngine();
        e.setHosts(set("doubleclick.net", "news-ads.com"));
        assertTrue(e.shouldBlock("https://ad.doubleclick.net/x.js", "news.com"));
        assertFalse("first party exempt", e.shouldBlock("https://static.news-ads.com/a.js", "www.news-ads.com"));
        assertTrue(e.shouldBlock("https://cdn.other.com/pagead/ads?x=1", "news.com"));
        assertFalse("pattern on first party ignored", e.shouldBlock("https://news.com/pagead/ads", "news.com"));
        assertFalse(e.shouldBlock("https://cdn.other.com/app.js", "news.com"));
        assertFalse(e.shouldBlock("data:text/plain,hi", "news.com"));
        assertFalse(e.shouldBlock("https://" + UrlUtils.INTERNAL_HOST + "/newtab", "news.com"));
        assertTrue(e.shouldBlock("wss://ad.doubleclick.net/s", "news.com"));
    }

    @Test public void urlHelpers() {
        assertEquals("example.com", UrlUtils.hostOf("https://user:pw@Example.com:8080/a?b#c"));
        assertEquals("[::1]", UrlUtils.hostOf("http://[::1]:80/"));
        assertNull(UrlUtils.hostOf("mailto:a@b.c"));
        assertEquals("example.co.uk", UrlUtils.registrableDomain("a.b.example.co.uk"));
        assertEquals("example.com", UrlUtils.registrableDomain("www.example.com"));
        assertTrue(UrlUtils.sameSite("cdn.example.com", "www.example.com"));
        assertFalse(UrlUtils.sameSite("example.com", "example.org"));
    }

    @Test public void omniboxResolution() {
        String t = SearchEngines.template(0);
        assertEquals("https://example.com", UrlUtils.resolveInput("example.com", t));
        assertEquals("http://192.168.1.1:8080/x", UrlUtils.resolveInput("192.168.1.1:8080/x", t));
        assertEquals("http://localhost:3000", UrlUtils.resolveInput("localhost:3000", t));
        assertEquals("http://a.com/x", UrlUtils.resolveInput("http://a.com/x", t));
        assertEquals("https://duckduckgo.com/?q=hello+world", UrlUtils.resolveInput("hello world", t));
        assertEquals("https://duckduckgo.com/?q=cats", UrlUtils.resolveInput("cats", t));
        assertTrue("javascript is searched, never run",
                UrlUtils.resolveInput("javascript:alert(1)", t).startsWith("https://duckduckgo.com/"));
        assertTrue(UrlUtils.resolveInput("file:///sdcard/x", t).startsWith("https://duckduckgo.com/"));
        assertNull(UrlUtils.resolveInput("   ", t));
        assertFalse(UrlUtils.looksLikeUrl("version 1.2"));
        assertFalse(UrlUtils.looksLikeUrl("end."));
    }

    @Test public void trackingParamsStripped() {
        assertEquals("https://a.com/p?id=3", UrlUtils.stripTracking("https://a.com/p?utm_source=x&id=3&fbclid=abc"));
        assertEquals("https://a.com/p#frag", UrlUtils.stripTracking("https://a.com/p?gclid=1#frag"));
        assertEquals("https://a.com/p?q=1#f", UrlUtils.stripTracking("https://a.com/p?q=1&utm_medium=m#f"));
        String same = "https://a.com/p?q=1";
        assertSame(same, UrlUtils.stripTracking(same));
        assertEquals("mailto:x?utm_a=1", UrlUtils.stripTracking("mailto:x?utm_a=1"));
    }

    @Test public void displayUrl() {
        assertEquals("example.com/a", UrlUtils.displayUrl("https://www.example.com/a"));
        assertEquals("example.com", UrlUtils.displayUrl("https://example.com/"));
        assertEquals("", UrlUtils.displayUrl(UrlUtils.NEW_TAB_URL));
    }

    @Test public void cosmeticScriptIsWellFormed() {
        assertTrue(CosmeticFilter.INJECT_JS.contains("display:none!important"));
        assertFalse(CosmeticFilter.INJECT_JS.contains("\n"));
    }
}
