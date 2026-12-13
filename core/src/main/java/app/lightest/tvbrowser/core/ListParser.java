package app.lightest.tvbrowser.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Extracts blockable domains from common list formats:
 * hosts files ("0.0.0.0 ads.example.com"), plain domain lists, and the domain-only subset of
 * Adblock Plus syntax ("||ads.example.com^"). Anything more complex is ignored on purpose;
 * this app does hostname blocking, not full filter-rule evaluation.
 */
public final class ListParser {
    private ListParser() {}

    public static int parse(InputStream in, HostSet.Builder out) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 15);
        int added = 0;
        String line;
        while ((line = r.readLine()) != null) {
            String d = parseLine(line);
            if (d != null) {
                out.add(d);
                added++;
            }
        }
        return added;
    }

    /** Returns the domain on this line, or null if the line holds none we can use. */
    public static String parseLine(String line) {
        String s = line.trim();
        if (s.isEmpty()) return null;
        char c0 = s.charAt(0);
        if (c0 == '#' || c0 == '!' || c0 == '[') return null;

        if (s.startsWith("||")) { // ABP: ||domain^ or ||domain^$third-party
            int end = s.length();
            for (int i = 2; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '^' || c == '$' || c == '/' || c == '*' || c == ':' || c == '|') {
                    end = i;
                    break;
                }
            }
            // reject rules with a path or wildcard we can't honour at host level
            if (end < s.length()) {
                char c = s.charAt(end);
                if (c == '/' || c == '*' || c == '|' || c == ':') return null;
                String rest = s.substring(end);
                if (rest.contains("~") || (rest.contains("$") && rest.contains("domain="))) return null;
            }
            return validDomain(s.substring(2, end));
        }
        if (c0 == '|' || c0 == '@' || c0 == '/' || c0 == '*') return null;

        int hash = s.indexOf('#'); // trailing comment in hosts files
        if (hash > 0) s = s.substring(0, hash).trim();

        String[] parts = s.split("\\s+");
        if (parts.length == 2 && isHostsIp(parts[0])) return validDomain(parts[1]);
        if (parts.length == 1) return validDomain(parts[0]);
        return null;
    }

    private static boolean isHostsIp(String ip) {
        return ip.equals("0.0.0.0") || ip.equals("127.0.0.1") || ip.equals("::1") || ip.equals("::");
    }

    private static String validDomain(String d) {
        d = d.toLowerCase(java.util.Locale.ROOT);
        if (d.endsWith(".")) d = d.substring(0, d.length() - 1);
        if (d.length() < 3 || d.length() > 253) return null;
        if (d.equals("localhost") || d.equals("localhost.localdomain") || d.equals("local")
                || d.equals("broadcasthost") || d.equals("ip6-localhost") || d.equals("ip6-loopback")
                || d.equals("0.0.0.0")) return null;
        boolean dot = false;
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (c == '.') {
                dot = true;
                if (i == 0 || d.charAt(i - 1) == '.') return null;
            } else if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_')) {
                return null;
            }
        }
        if (!dot) return null;
        // bare IPv4 addresses are not domains
        if (d.charAt(d.length() - 1) >= '0' && d.charAt(d.length() - 1) <= '9'
                && d.matches("\\d+\\.\\d+\\.\\d+\\.\\d+")) return null;
        return d;
    }
}
