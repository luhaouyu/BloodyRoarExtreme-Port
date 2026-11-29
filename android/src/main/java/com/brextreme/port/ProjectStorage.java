package com.brextreme.port;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.provider.Settings;

import java.io.File;
import java.util.Locale;

/**
 * Manages internal storage under /storage/emulated/0/BloodyRoar/ so ISO, logs, saves, and configs live together.
 * Supports automatic ISO discovery in /storage/emulated/0/BloodyRoar/ as well as optional SAF file picking.
 */
public final class ProjectStorage {
    private static final String PREFS = "brextreme_storage";
    private static final String KEY_CUSTOM_URI = "custom_iso_uri";
    public static final String DEFAULT_PROJECT_DIR = "/storage/emulated/0/BloodyRoar";
    public static final String LEGACY_PROJECT_DIR = "/storage/emulated/0/Project";

    private ProjectStorage() {}

    public static boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return true;
    }

    public static void requestAllFilesAccess(Activity act) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + act.getPackageName()));
                act.startActivity(i);
            } catch (Exception e) {
                act.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        }
    }

    public static File projectDir(Context ctx) {
        File primary = new File(DEFAULT_PROJECT_DIR);
        if (hasAllFilesAccess()) {
            if (!primary.exists()) primary.mkdirs();
            if (primary.exists() && primary.canWrite()) return primary;
        }
        File fallback = ctx.getExternalFilesDir("BloodyRoar");
        if (fallback == null) fallback = new File(ctx.getFilesDir(), "BloodyRoar");
        if (!fallback.exists()) fallback.mkdirs();
        return fallback;
    }

    public static void ensureSubfolders(Context ctx) {
        File base = projectDir(ctx);
        new File(base, "logs").mkdirs();
        new File(base, "config").mkdirs();
        new File(base, "hdd").mkdirs();
    }

    /** One-time move of the ISO, saves, config and logs from the old /Project/ folder. */
    public static void migrateLegacyFolder(Context ctx) {
        if (!hasAllFilesAccess()) return;
        File oldDir = new File(LEGACY_PROJECT_DIR);
        File newDir = projectDir(ctx);
        if (!oldDir.exists() || oldDir.getAbsolutePath().equals(newDir.getAbsolutePath())) return;

        File[] files = oldDir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            boolean isIso = name.toLowerCase(Locale.ROOT).endsWith(".iso")
                    || name.toLowerCase(Locale.ROOT).endsWith(".xiso");
            boolean isData = "config".equals(name) || "hdd".equals(name) || "logs".equals(name)
                    || "bloodyroar.log".equals(name);
            if (!isIso && !isData) continue;
            File dst = new File(newDir, name);
            if (!dst.exists()) f.renameTo(dst);
        }
    }

    public static File logFile(Context ctx) {
        return new File(projectDir(ctx), "bloodyroar.log");
    }

    public static File layoutFile(Context ctx) {
        return new File(new File(projectDir(ctx), "config"), "layout.json");
    }

    public static File findIsoInProjectFolder(Context ctx) {
        File dir = projectDir(ctx);
        File[] files = dir.listFiles();
        if (files == null) return null;
        File fallback = null;
        for (File f : files) {
            if (!f.isFile()) continue;
            String low = f.getName().toLowerCase(Locale.ROOT);
            if (!low.endsWith(".iso") && !low.endsWith(".xiso")) continue;
            if (low.contains("bloody") || low.contains("roar")) return f;
            if (fallback == null) fallback = f;
        }
        return fallback;
    }

    public static Uri savedCustomUri(Context ctx) {
        String s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CUSTOM_URI, null);
        return s == null ? null : Uri.parse(s);
    }

    public static void saveCustomUri(Context ctx, Uri uri) {
        try {
            ctx.getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_CUSTOM_URI, uri.toString()).apply();
    }

    public static void clearCustomUri(Context ctx) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_CUSTOM_URI).apply();
    }

    public static boolean hasUsableIso(Context ctx) {
        if (findIsoInProjectFolder(ctx) != null) return true;
        Uri u = savedCustomUri(ctx);
        if (u == null) return false;
        try (ParcelFileDescriptor fd = ctx.getContentResolver().openFileDescriptor(u, "r")) {
            return fd != null;
        } catch (Exception e) {
            return false;
        }
    }

    public static String describeActiveIso(Context ctx) {
        Uri u = savedCustomUri(ctx);
        if (u != null) {
            try (Cursor c = ctx.getContentResolver().query(u, null, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) return "Custom ISO: " + c.getString(idx);
                }
            } catch (Exception ignored) {
            }
        }
        File found = findIsoInProjectFolder(ctx);
        if (found != null) {
            long mb = found.length() / (1024 * 1024);
            return found.getName() + " (" + mb + " MB)";
        }
        return "ISO not found in " + projectDir(ctx).getAbsolutePath();
    }
}
