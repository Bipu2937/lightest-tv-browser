package app.lightest.tvbrowser.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Build-time tool: java -cp core.jar app.lightest.tvbrowser.core.BlocklistTool out.bin list1 [list2 ...]
 * Parses hosts/domain/ABP-domain lists and writes the compact binary index bundled in the APK.
 */
public final class BlocklistTool {
    private BlocklistTool() {}

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.err.println("usage: BlocklistTool <out.bin> <list> [<list> ...]");
            System.exit(2);
        }
        HostSet.Builder b = new HostSet.Builder();
        for (int i = 1; i < args.length; i++) {
            try (InputStream in = new FileInputStream(new File(args[i]))) {
                int n = ListParser.parse(in, b);
                System.out.println(args[i] + ": " + n + " domains");
            }
        }
        HostSet set = b.build();
        try (OutputStream out = new FileOutputStream(args[0])) {
            set.writeTo(out);
        }
        System.out.println("wrote " + set.size() + " unique domains to " + args[0]);
    }
}
