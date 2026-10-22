package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Official Unsplash search, bounded image cache, and offline rotation. No credentials in the APK. */
final class UnsplashWallpapers {
    static final String THEME_KEY = "wallpaper_theme";
    static final String KEY_FILE = "unsplash.key";
    private static final String[] SEARCH_QUERIES = {
        "mountain landscape nature", "lake mountain landscape", "forest landscape nature",
        "coast ocean landscape", "desert dunes landscape", "meadow sunrise landscape"
    };
    private final File directory;
    private final File keyFile;
    private final SharedPreferences preferences;
    private final Handler main;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean closed;
    private boolean loading;

    UnsplashWallpapers(Context context, Handler main) {
        directory = new File(context.getCacheDir(), "unsplash");
        keyFile = new File(Config.dir(context), KEY_FILE);
        preferences = context.getSharedPreferences("unsplash_requests", Context.MODE_PRIVATE);
        this.main = main;
    }

    static boolean selected(Context context) {
        return "unsplash".equals(context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getString(THEME_KEY, "local"));
    }

    void next(File current, Consumer<Config.WallpaperItem> callback) {
        if (loading || closed) return;
        loading = true;
        worker.execute(() -> {
            Config.WallpaperItem item = null;
            try {
                directory.mkdirs();
                item = fetchNext(current);
            } catch (Exception e) {
                // Never log a request URL or its credentials.
                Log.w("TvHome.Unsplash", "Wallpaper unavailable: " + e.getClass().getSimpleName());
            }
            if (item == null && !closed) item = cachedNext(current);
            Config.WallpaperItem result = item;
            main.post(() -> {
                loading = false;
                if (!closed) callback.accept(result);
            });
        });
    }

    private Config.WallpaperItem fetchNext(File current) throws Exception {
        if (!keyFile.isFile()) return null;
        String key = new String(Files.readAllBytes(keyFile.toPath()), StandardCharsets.UTF_8).trim();
        if (key.isEmpty()) return null;
        File catalogFile = new File(directory, "catalog.json");
        JSONObject catalog;
        long now = System.currentTimeMillis();
        if (catalogFile.isFile() && now - catalogFile.lastModified() < 3_600_000L) {
            catalog = new JSONObject(new String(Files.readAllBytes(catalogFile.toPath()), StandardCharsets.UTF_8));
        } else {
            if (now < preferences.getLong("retry_after", 0)) return null;
            // Persist the reservation so restarting Home cannot bypass request pacing.
            preferences.edit().putLong("retry_after", now + 3_600_000L).commit();
            int topic = (int) (now / 3_600_000L % SEARCH_QUERIES.length);
            String address = Uri.parse("https://api.unsplash.com/search/photos").buildUpon()
                    .appendQueryParameter("query", SEARCH_QUERIES[topic])
                    .appendQueryParameter("orientation", "landscape")
                    .appendQueryParameter("content_filter", "high")
                    .appendQueryParameter("per_page", "20")
                    .appendQueryParameter("page", String.valueOf(1 + (now / 86_400_000L % 3))).build().toString();
            catalog = json(address, key);
            writeJson(catalogFile, catalog);
        }
        long window = now / 3_600_000L;
        int downloads = preferences.getLong("download_window", -1) == window
                ? preferences.getInt("downloads", 0) : 0;
        if (downloads >= 12) return null;
        JSONArray photos = catalog.getJSONArray("results");
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < photos.length(); i++) order.add(i);
        Collections.shuffle(order);
        for (int i : order) {
            if (closed) return null;
            JSONObject photo = photos.getJSONObject(i);
            File image = new File(directory, photo.getString("id") + ".jpg");
            if (image.equals(current) || image.isFile()) continue;
            Uri.Builder url = Uri.parse(photo.getJSONObject("urls").getString("raw")).buildUpon();
            url.appendQueryParameter("w", "1920").appendQueryParameter("h", "1080")
                    .appendQueryParameter("fit", "crop").appendQueryParameter("fm", "jpg")
                    .appendQueryParameter("q", "85");
            download(url.build().toString(), image);
            preferences.edit().putLong("download_window", window).putInt("downloads", downloads + 1).commit();
            JSONObject metadata = new JSONObject().put("description", caption(photo, "description"))
                    .put("alt_description", caption(photo, "alt_description"))
                    .put("author", photo.getJSONObject("user").optString("name"))
                    .put("source", photo.getJSONObject("links").getString("html"));
            writeJson(new File(directory, image.getName() + ".json"), metadata);
            // Setting a wallpaper is a download-like action in Unsplash's API guidelines.
            try { json(photo.getJSONObject("links").getString("download_location"), key); }
            catch (IOException ignored) { Log.w("TvHome.Unsplash", "Download tracking unavailable"); }
            prune();
            return item(image, metadata);
        }
        return null;
    }

    Config.WallpaperItem cachedNext(File current) {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".jpg.json"));
        if (files == null) return null;
        List<File> list = new ArrayList<>();
        Collections.addAll(list, files);
        Collections.shuffle(list);
        Config.WallpaperItem fallback = null;
        for (File metadata : list) {
            File image = new File(directory, metadata.getName().replace(".jpg.json", ".jpg"));
            if (!image.isFile()) continue;
            try {
                JSONObject details = new JSONObject(new String(
                        Files.readAllBytes(metadata.toPath()), StandardCharsets.UTF_8));
                if (!details.has("description")) restoreCachedCaptions(image, metadata, details);
                Config.WallpaperItem candidate = item(image, details);
                if (!image.equals(current)) return candidate;
                fallback = candidate;
            } catch (Exception ignored) { /* An evicted cache entry is simply skipped. */ }
        }
        return fallback;
    }

    private Config.WallpaperItem item(File image, JSONObject metadata) throws Exception {
        return new Config.WallpaperItem(image, false, caption(metadata, "description"),
                caption(metadata, "alt_description"), metadata.getString("source"), metadata.optString("author"));
    }

    private static String caption(JSONObject photo, String field) {
        return photo.isNull(field) ? "" : photo.optString(field, "").trim();
    }

    /** Reuse the saved API response to upgrade captions without another network request. */
    private void restoreCachedCaptions(File image, File metadata, JSONObject details) throws Exception {
        File catalogFile = new File(directory, "catalog.json");
        if (!catalogFile.isFile()) return;
        JSONArray photos = new JSONObject(new String(Files.readAllBytes(catalogFile.toPath()),
                StandardCharsets.UTF_8)).getJSONArray("results");
        for (int i = 0; i < photos.length(); i++) {
            JSONObject photo = photos.getJSONObject(i);
            if (!(photo.getString("id") + ".jpg").equals(image.getName())) continue;
            details.remove("zh");
            details.remove("en");
            details.put("description", caption(photo, "description"));
            details.put("alt_description", caption(photo, "alt_description"));
            writeJson(metadata, details);
            return;
        }
    }

    private void prune() {
        File[] files = directory.listFiles((dir, name) -> name.endsWith(".jpg"));
        if (files == null) return;
        java.util.Arrays.sort(files, java.util.Comparator.comparingLong(File::lastModified).reversed());
        for (int i = 12; i < files.length; i++) {
            files[i].delete();
            new File(directory, files[i].getName() + ".json").delete();
        }
    }

    private static HttpURLConnection connection(String address, String key) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(15_000);
        if (key != null) {
            connection.setRequestProperty("Authorization", "Client-ID " + key);
            connection.setRequestProperty("Accept-Version", "v1");
        }
        return connection;
    }

    private static byte[] readBytes(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
        return out.toByteArray();
    }

    private static JSONObject json(String address, String key) throws Exception {
        HttpURLConnection connection = connection(address, key);
        try (InputStream in = connection.getInputStream()) {
            return new JSONObject(new String(readBytes(in), StandardCharsets.UTF_8));
        } finally { connection.disconnect(); }
    }

    private static void download(String address, File target) throws IOException {
        HttpURLConnection connection = connection(address, null);
        File temporary = new File(target.getPath() + ".tmp");
        try (InputStream in = connection.getInputStream()) {
            Files.copy(in, temporary.toPath(), StandardCopyOption.REPLACE_EXISTING);
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(temporary.getPath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw new IOException("Invalid image");
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally { temporary.delete(); connection.disconnect(); }
    }

    private static void writeJson(File file, JSONObject value) throws IOException {
        File temporary = new File(file.getPath() + ".tmp");
        Files.write(temporary.toPath(), value.toString().getBytes(StandardCharsets.UTF_8));
        Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    void close() {
        closed = true;
        worker.shutdownNow();
    }
}
