package com.inower.lfp;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;

/**
 * The app's screens. A copy is packed inside the app (assets/site), so it always opens, also without internet.
 * When the Inower website offers newer screens, they are fetched in the background, checked file by file against the
 * fingerprints in app.json, and used from the next start on. Nothing about the customer or the battery is sent.
 */
final class Site {
    private static final int LIMIT = 3_000_000;

    private final Context c;
    /** newer screens from the website, or null when the packed copy is the newest */
    private final File newer;
    private final int version;

    Site(Context c) {
        this.c = c;
        File dir = new File(c.getNoBackupFilesDir(), "site"), next = next(); // not part of a phone backup: a fresh install starts with the packed copy
        if (new File(next, "complete").exists()) {
            delete(dir);
            if (!next.renameTo(dir)) delete(next);
        }
        int packed = versionOf(null), got = new File(dir, "complete").exists() ? versionOf(dir) : 0;
        newer = got > packed ? dir : null;
        version = Math.max(got, packed);
        if (newer == null) delete(dir);
    }

    private File next() {
        return new File(c.getNoBackupFilesDir(), "site-next");
    }

    private int versionOf(File dir) {
        try (InputStream in = dir == null ? c.getAssets().open("site/app.json") : new FileInputStream(new File(dir, "app.json"))) {
            return new JSONObject(new String(all(in), StandardCharsets.UTF_8)).getInt("version");
        } catch (IOException | JSONException e) {
            return 0;
        }
    }

    int version() {
        return version;
    }

    /** path without the leading slash, for example fonts/saira-500.woff2 */
    InputStream open(String path) throws IOException {
        if (!good(path)) throw new IOException("no such file");
        return newer == null ? c.getAssets().open("site/" + path) : new FileInputStream(new File(newer, path));
    }

    private static boolean good(String path) {
        return path.matches("[A-Za-z0-9_-]+(/[A-Za-z0-9_-]+)*\\.[a-z0-9]+");
    }

    void lookForNewer() {
        new Thread(() -> {
            try {
                fetch();
            } catch (Exception e) {
                delete(next()); // no internet, or the website is being changed right now: try again at the next start
            }
        }, "screens").start();
    }

    private void fetch() throws Exception {
        File next = next();
        if (new File(next, "complete").exists()) return;
        byte[] list = get("app.json");
        JSONObject j = new JSONObject(new String(list, StandardCharsets.UTF_8)), files = j.getJSONObject("files");
        if (j.getInt("version") <= version || j.getInt("app") > BuildConfig.VERSION_CODE || !files.has("index.html")) return;
        delete(next);
        for (Iterator<String> i = files.keys(); i.hasNext(); ) {
            String name = i.next();
            if (!good(name)) throw new IOException("name");
            byte[] b = get(name);
            if (!files.getString(name).equals(sha256(b))) throw new IOException("fingerprint");
            save(new File(next, name), b);
        }
        save(new File(next, "app.json"), list);
        save(new File(next, "complete"), new byte[0]);
    }

    private static byte[] get(String name) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(BuildConfig.WEBSITE + name).openConnection();
        try {
            h.setConnectTimeout(10000);
            h.setReadTimeout(15000);
            h.setUseCaches(false);
            h.setRequestProperty("Cache-Control", "no-cache");
            if (h.getResponseCode() != 200) throw new IOException("answer " + h.getResponseCode());
            try (InputStream in = h.getInputStream()) {
                return all(in);
            }
        } finally {
            h.disconnect();
        }
    }

    private static byte[] all(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        for (int n; (n = in.read(b)) > 0; ) {
            o.write(b, 0, n);
            if (o.size() > LIMIT) throw new IOException("too big");
        }
        return o.toByteArray();
    }

    private static void save(File f, byte[] b) throws IOException {
        File d = f.getParentFile();
        if (d != null && !d.isDirectory() && !d.mkdirs()) throw new IOException("folder");
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(b);
        }
    }

    private static String sha256(byte[] b) throws Exception {
        StringBuilder s = new StringBuilder();
        for (byte x : MessageDigest.getInstance("SHA-256").digest(b)) s.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        return s.toString();
    }

    private static void delete(File f) {
        File[] in = f.listFiles();
        if (in != null) for (File x : in) delete(x);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
