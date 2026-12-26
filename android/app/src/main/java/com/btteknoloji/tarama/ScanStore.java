package com.btteknoloji.tarama;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.*;
import java.util.*;

/** İsimli tarama kayıtları (uygulamanın kendi klasöründe). */
public final class ScanStore {
    private ScanStore() {}

    public static class Entry { public File file; public String name; public long time; public int lanes; public float length; }

    static File dir(Context c) { File d = new File(c.getFilesDir(), "kayitlar"); d.mkdirs(); return d; }
    static File photo(File f) { return new File(f.getPath().replace(".bt", ".jpg")); }

    public static void save(Context c, String name, ScanData d, Bitmap snap) throws IOException {
        long now = System.currentTimeMillis();
        File f = new File(dir(c), now + ".bt"), tmp = new File(f.getPath() + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
            o.writeInt(1);
            o.writeUTF(name); o.writeLong(now);
            o.writeInt(d.nLanes); o.writeFloat(d.spacing); o.writeFloat(d.length); o.writeInt(d.side);
            o.writeFloat(d.base); o.writeFloat(d.noise); o.writeFloat(d.phoneHeight());
            for (int l = 0; l < d.nLanes; l++) {
                o.writeBoolean(d.done[l]); o.writeInt(d.pts[l].size());
                for (float[] p : d.pts[l]) { o.writeFloat(p[0]); o.writeFloat(p[1]); o.writeFloat(p[2]); }
            }
        }
        if (!tmp.renameTo(f)) throw new IOException("kayit");
        if (snap != null) try (OutputStream o = new FileOutputStream(photo(f))) { snap.compress(Bitmap.CompressFormat.JPEG, 90, o); }
    }

    /** En yeni en üstte */
    public static List<Entry> list(Context c) {
        ArrayList<Entry> out = new ArrayList<>();
        File[] fs = dir(c).listFiles((d, n) -> n.endsWith(".bt"));
        if (fs != null) for (File f : fs) {
            try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
                in.readInt();
                Entry e = new Entry(); e.file = f; e.name = in.readUTF(); e.time = in.readLong();
                e.lanes = in.readInt(); in.readFloat(); e.length = in.readFloat();
                out.add(e);
            } catch (IOException ignored) { }
        }
        Collections.sort(out, (a, b) -> Long.compare(b.time, a.time));
        return out;
    }

    public static ScanData load(File f) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            in.readInt(); in.readUTF(); in.readLong();
            int n = in.readInt(); float spacing = in.readFloat(), length = in.readFloat(); int side = in.readInt();
            ScanData d = new ScanData(n, spacing, length, side);
            d.base = in.readFloat(); d.noise = in.readFloat(); float h = in.readFloat();
            for (int l = 0; l < n; l++) {
                d.done[l] = in.readBoolean(); int count = in.readInt();
                for (int i = 0; i < count; i++) { float s = in.readFloat(), v = in.readFloat(), u = in.readFloat(); d.add(l, s, v, u, h); }
            }
            d.build();
            return d;
        }
    }

    public static Bitmap loadPhoto(File f) { File p = photo(f); return p.exists() ? BitmapFactory.decodeFile(p.getPath()) : null; }

    public static void delete(File f) { photo(f).delete(); f.delete(); }
}
