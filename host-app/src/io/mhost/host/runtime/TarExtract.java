package io.mhost.host.runtime;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.GZIPInputStream;

/**
 * 极简 POSIX tar 解包器（GNU longname 支持），足够解 rootfs。
 * 不依赖任何第三方库 —— 走查工具链下这是唯一可行选择。
 */
public final class TarExtract {

    private static final int BLOCK = 512;

    interface BiProgress {
        void report(long done, long total);
    }

    public static void extract(File tarGz, File dest, BiProgress bp) throws IOException {
        long total = tarGz.length();
        long[] read = {0};
        try (InputStream raw = new BufferedInputStream(new FileInputStream(tarGz), 1 << 16);
             InputStream in = new GZIPInputStream(raw, 1 << 16) {
                 @Override
                 public int read(byte[] b, int off, int len) throws IOException {
                     int n = super.read(b, off, len);
                     if (n > 0) read[0] += n;
                     if (bp != null && (read[0] & ~0xFFFF) != ((read[0] - n) & ~0xFFFF)) {
                         bp.report(read[0], total * 3);
                     }
                     return n;
                 }
             }) {
            extractStream(in, dest);
        }
    }

    private static void extractStream(InputStream in, File dest) throws IOException {
        byte[] hdr = new byte[BLOCK];
        String pendingLongName = null;
        while (true) {
            if (!readFully(in, hdr)) return;
            if (isAllZero(hdr)) {
                continue;
            }
            String name = readString(hdr, 0, 100);
            if (name.isEmpty()) continue;
            long size = readOctalOrGnuLong(hdr, 124, 12, in);
            int typeFlag = hdr[156] & 0xFF;
            String linkname = readString(hdr, 157, 100);
            int mode = (int) Long.parseLong(
                    trimAt(readString(hdr, 100, 8).replace("\0", "")), 8) & 0xFFF;
            if (mode == 0) mode = 0644;

            if (typeFlag == 'L') { // GNU longname
                byte[] buf = new byte[(int) size];
                readFully(in, buf);
                pendingLongName = new String(buf).replaceAll("\0+$", "");
                skipPad(in, size);
                continue;
            }

            String path = pendingLongName != null ? pendingLongName : name;
            pendingLongName = null;

            File out = new File(dest, path);
            if (path.contains("..")) throw new IOException("bad path in tar: " + path);
            if (typeFlag == '5' || (size == 0 && name.endsWith("/"))) {
                //noinspection ResultOfMethodCallIgnored
                out.mkdirs();
            } else if (typeFlag == '2') { // symlink
                //noinspection ResultOfMethodCallIgnored
                out.getParentFile().mkdirs();
                if (out.exists()) //noinspection ResultOfMethodCallIgnored
                    out.delete();
                try {
                    java.nio.file.Files.createSymbolicLink(
                            out.toPath(), new java.nio.file.Path[0].length == 0
                                    ? null : java.nio.file.Paths.get(linkname));
                } catch (Exception e) {
                    // 部分内核/文件系统拒绝 symlink（FUSE 等）：降级为写内容文件
                    try (OutputStream os = new FileOutputStream(out)) {
                        os.write(linkname.getBytes());
                    }
                }
            } else if (typeFlag == '1') { // hardlink
                //noinspection ResultOfMethodCallIgnored
                out.getParentFile().mkdirs();
                if (out.exists()) //noinspection ResultOfMethodCallIgnored
                    out.delete();
                File target = new File(dest, linkname);
                copyFile(target, out);
            } else { // regular ('0' or '\0')
                //noinspection ResultOfMethodCallIgnored
                out.getParentFile().mkdirs();
                if (out.exists() && out.isDirectory()) {
                    deleteDir(out);
                }
                try (OutputStream os = new FileOutputStream(out)) {
                    byte[] buf = new byte[1 << 16];
                    long left = size;
                    while (left > 0) {
                        int n = in.read(buf, 0, (int) Math.min(buf.length, left));
                        if (n < 0) throw new IOException("tar truncated: " + path);
                        os.write(buf, 0, n);
                        left -= n;
                    }
                }
                //noinspection ResultOfMethodCallIgnored
                out.setExecutable((mode & 0001) != 0);
                out.setReadable(true);
                //noinspection ResultOfMethodCallIgnored
                out.setWritable((mode & 0002) != 0);
            }
            skipPad(in, size);
        }
    }

    private static void deleteDir(File f) {
        if (f.isDirectory()) {
            File[] ch = f.listFiles();
            if (ch != null) for (File c : ch) deleteDir(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void copyFile(File src, File dst) throws IOException {
        if (!src.exists()) return;
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void skipPad(InputStream in, long size) throws IOException {
        int pad = (int) ((BLOCK - (size % BLOCK)) % BLOCK);
        //noinspection ResultOfMethodCallIgnored
        in.read(new byte[pad]);
    }

    private static boolean readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }

    private static boolean isAllZero(byte[] b) {
        for (byte x : b) if (x != 0) return false;
        return true;
    }

    private static String readString(byte[] hdr, int off, int len) {
        return new String(hdr, off, len).replaceAll("\0+$", "");
    }

    private static long readOctalOrGnuLong(byte[] hdr, int off, int len, InputStream in) throws IOException {
        String s = readString(hdr, off, len);
        if (s.isEmpty()) return 0;
        if (s.charAt(0) == (char) 0x80) { // GNU base-256
            long v = 0;
            for (int i = 1; i < len; i++) {
                v = (v << 8) | (hdr[off + i] & 0xFF);
            }
            return v;
        }
        if (s.trim().isEmpty()) return 0;
        try {
            return Long.parseLong(s.trim(), 8);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String trimAt(String s) {
        return s == null ? "" : s.trim();
    }

    private TarExtract() {
    }
}