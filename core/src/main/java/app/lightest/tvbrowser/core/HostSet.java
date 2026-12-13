package app.lightest.tvbrowser.core;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Memory-compact set of domain names. Each domain is stored as a 64-bit hash in a sorted
 * long[] (8 bytes per domain, so ~85,000 domains cost ~680 KB). Lookups are binary searches.
 * Pure Java, no Android dependencies.
 */
public final class HostSet {
    private static final int MAGIC = 0x4C545331; // "LTS1"
    public static final HostSet EMPTY = new HostSet(new long[0]);

    private final long[] hashes;

    private HostSet(long[] sortedUnique) {
        this.hashes = sortedUnique;
    }

    public int size() {
        return hashes.length;
    }

    /** 64-bit FNV-1a over the lowercase form of s[start,end) followed by a murmur-style finalizer. */
    static long hash(CharSequence s, int start, int end) {
        long h = 0xcbf29ce484222325L;
        for (int i = start; i < end; i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') c += 32;
            h ^= c;
            h *= 0x100000001b3L;
        }
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        return h;
    }

    public boolean containsExact(String host) {
        return Arrays.binarySearch(hashes, hash(host, 0, host.length())) >= 0;
    }

    /**
     * True if host or any parent domain (never the bare TLD) is in the set.
     * "a.b.example.com" checks a.b.example.com, b.example.com, example.com.
     */
    public boolean containsHostOrParent(String host) {
        if (hashes.length == 0 || host == null) return false;
        int len = host.length();
        if (len == 0) return false;
        int start = 0;
        while (true) {
            int dot = host.indexOf('.', start);
            if (dot < 0) {
                // remaining is a single label: only valid if the whole host is a single label
                return start == 0 && Arrays.binarySearch(hashes, hash(host, 0, len)) >= 0;
            }
            if (Arrays.binarySearch(hashes, hash(host, start, len)) >= 0) return true;
            start = dot + 1;
        }
    }

    public void writeTo(OutputStream out) throws IOException {
        ByteBuffer buf = ByteBuffer.allocate(hashes.length * 8);
        buf.asLongBuffer().put(hashes);
        DataOutputStream d = new DataOutputStream(out);
        d.writeInt(MAGIC);
        d.writeInt(hashes.length);
        d.write(buf.array());
        d.flush();
    }

    public static HostSet readFrom(InputStream in) throws IOException {
        byte[] head = readFully(in, 8);
        ByteBuffer hb = ByteBuffer.wrap(head);
        if (hb.getInt() != MAGIC) throw new IOException("Not a host set file");
        int n = hb.getInt();
        if (n < 0 || n > 20_000_000) throw new IOException("Bad host set size");
        byte[] body = readFully(in, n * 8);
        long[] arr = new long[n];
        ByteBuffer.wrap(body).asLongBuffer().get(arr);
        return new HostSet(arr);
    }

    private static byte[] readFully(InputStream in, int n) throws IOException {
        byte[] b = new byte[n];
        int off = 0;
        while (off < n) {
            int r = in.read(b, off, n - off);
            if (r < 0) throw new IOException("Unexpected end of file");
            off += r;
        }
        return b;
    }

    /** Collects domains, then builds a sorted, de-duplicated HostSet. */
    public static final class Builder {
        private long[] buf = new long[1 << 12];
        private int n;

        public Builder add(String domain) {
            if (domain == null || domain.isEmpty()) return this;
            if (n == buf.length) buf = Arrays.copyOf(buf, n * 2);
            buf[n++] = hash(domain, 0, domain.length());
            return this;
        }

        public int count() {
            return n;
        }

        public HostSet build() {
            long[] a = Arrays.copyOf(buf, n);
            Arrays.sort(a);
            int m = 0;
            for (int i = 0; i < a.length; i++) {
                if (i == 0 || a[i] != a[i - 1]) a[m++] = a[i];
            }
            return new HostSet(m == a.length ? a : Arrays.copyOf(a, m));
        }
    }

    public byte[] toBytes() throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        writeTo(bo);
        return bo.toByteArray();
    }
}
