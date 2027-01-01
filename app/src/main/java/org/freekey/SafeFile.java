package org.freekey;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** A text file replaced whole: whatever goes wrong, the old one or the new one is there. */
final class SafeFile {
    private SafeFile() { }

    static void write(File f, String data) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync(); // or a power cut could leave the new name on an empty file
            if (!tmp.renameTo(f)) throw new IOException("cannot replace " + f);
        } finally {
            tmp.delete(); // still there only after a failure
        }
    }

    /** Also what a process killed while writing may have left. False if any of it is still there. */
    static boolean delete(File f) {
        File tmp = new File(f.getPath() + ".tmp");
        f.delete();
        tmp.delete();
        return !f.exists() && !tmp.exists();
    }
}
