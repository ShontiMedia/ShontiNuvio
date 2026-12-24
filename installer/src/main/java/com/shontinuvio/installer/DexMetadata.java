package com.shontinuvio.installer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Finds the dex metadata (.dm, the speed-up profile) that the ShontiNuvio APK carries under assets/updater_dm. Android
 * compiles the app with it during the install, so the first launches are not slow. The APK exists only inside the
 * install session, and java.util.zip.ZipFile needs a file path, so this reads the zip directory from the channel.
 */
final class DexMetadata {

    private static final String DIR = "assets/updater_dm/";
    private static final int END_RECORD = 0x06054b50, DIRECTORY_ENTRY = 0x02014b50, LOCAL_ENTRY = 0x04034b50;
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private DexMetadata() {
    }

    /** The .dm for this Android version, or null when the APK has none (the phone app, older builds). */
    static byte[] read(FileChannel apk, int sdkInt) throws IOException {
        ByteBuffer directory = directory(apk);
        byte[] index = entry(apk, directory, DIR + "index.properties");
        if (index == null) return null;
        Properties files = new Properties();
        files.load(new ByteArrayInputStream(index));
        String name = fileFor(files, sdkInt);
        return name == null ? null : entry(apk, directory, DIR + name);
    }

    /** Same choice as UpdateDexMetadata in the app: levels above every listed one use the open-ended entry. */
    static String fileFor(Properties files, int sdkInt) {
        String exact = files.getProperty(String.valueOf(sdkInt));
        if (exact != null) return exact;
        int highest = -1;
        for (String key : files.stringPropertyNames()) {
            int level = Integer.parseInt(key);
            if (level != Integer.MAX_VALUE) highest = Math.max(highest, level);
        }
        return highest >= 0 && sdkInt > highest ? files.getProperty(String.valueOf(Integer.MAX_VALUE)) : null;
    }

    private static ByteBuffer directory(FileChannel apk) throws IOException {
        long size = apk.size();
        // The end record is 22 bytes plus a comment of up to 65535.
        int tailLength = (int) Math.min(size, 22 + 65535);
        ByteBuffer tail = bytes(apk, size - tailLength, tailLength);
        for (int i = tailLength - 22; i >= 0; i--) {
            if (tail.getInt(i) != END_RECORD) continue;
            return bytes(apk, tail.getInt(i + 16) & 0xffffffffL, tail.getInt(i + 12));
        }
        throw new IOException("not a zip");
    }

    private static byte[] entry(FileChannel apk, ByteBuffer directory, String wanted) throws IOException {
        int at = 0;
        while (at + 46 <= directory.limit() && directory.getInt(at) == DIRECTORY_ENTRY) {
            int method = directory.getShort(at + 10);
            int packed = directory.getInt(at + 20);
            int nameLength = directory.getShort(at + 28) & 0xffff;
            int skip = (directory.getShort(at + 30) & 0xffff) + (directory.getShort(at + 32) & 0xffff);
            long offset = directory.getInt(at + 42) & 0xffffffffL;
            String name = new String(directory.array(), at + 46, nameLength, StandardCharsets.UTF_8);
            at += 46 + nameLength + skip;
            if (!name.equals(wanted)) continue;

            ByteBuffer local = bytes(apk, offset, 30);
            if (local.getInt(0) != LOCAL_ENTRY) throw new IOException("bad zip entry");
            long data = offset + 30 + (local.getShort(26) & 0xffff) + (local.getShort(28) & 0xffff);
            byte[] raw = bytes(apk, data, packed).array();
            return method == 0 ? raw : inflate(raw);
        }
        return null;
    }

    private static byte[] inflate(byte[] raw) throws IOException {
        Inflater inflater = new Inflater(true);
        try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(raw), inflater)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                if (out.size() > MAX_BYTES) throw new IOException("zip entry too big");
            }
            return out.toByteArray();
        } finally {
            inflater.end();
        }
    }

    private static ByteBuffer bytes(FileChannel apk, long position, int length) throws IOException {
        if (position < 0 || length < 0 || length > MAX_BYTES) throw new IOException("bad zip size");
        ByteBuffer buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN);
        while (buffer.hasRemaining()) {
            if (apk.read(buffer, position + buffer.position()) < 0) throw new EOFException();
        }
        buffer.flip();
        return buffer;
    }
}
