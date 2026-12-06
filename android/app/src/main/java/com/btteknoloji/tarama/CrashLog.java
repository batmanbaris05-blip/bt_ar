package com.btteknoloji.tarama;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

/** Hataları dosyaya yazar; ana ekran bir sonraki açılışta gösterir. */
public final class CrashLog {
    private CrashLog() {}
    static File file(Context c) { return new File(c.getFilesDir(), "son_hata.txt"); }
    public static void save(Context c, Throwable t) {
        try (FileOutputStream os = new FileOutputStream(file(c))) {
            StringWriter sw = new StringWriter(); t.printStackTrace(new PrintWriter(sw));
            String s = sw.toString(); if (s.length() > 3000) s = s.substring(0, 3000);
            os.write(s.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }
    public static String readAndClear(Context c) {
        File f = file(c); if (!f.exists()) return null;
        try { byte[] b = new byte[(int) f.length()]; try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { in.read(b); } f.delete(); return new String(b, StandardCharsets.UTF_8); }
        catch (Exception e) { return null; }
    }
    public static void install(Context c) {
        final Context app = c.getApplicationContext();
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((th, ex) -> { save(app, ex); if (prev != null) prev.uncaughtException(th, ex); });
    }
}
