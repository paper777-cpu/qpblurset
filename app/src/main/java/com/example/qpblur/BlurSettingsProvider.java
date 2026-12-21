package com.example.qpblur;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;

public class BlurSettingsProvider extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!"getBlurPercent".equals(method) && !"getShortcutOpacity".equals(method) && !"getShortcutStyle".equals(method)) return super.call(method, arg, extras);

        int uid = Binder.getCallingUid();
        String[] packages = getContext().getPackageManager().getPackagesForUid(uid);
        boolean systemUiCaller = false;
        if (packages != null) {
            for (String name : packages) {
                if ("com.android.systemui".equals(name)) {
                    systemUiCaller = true;
                    break;
                }
            }
        }
        if (!systemUiCaller) {
            throw new SecurityException("Only SystemUI may read QPBlurSet settings");
        }

        SharedPreferences prefs = getContext().getSharedPreferences("settings", 0);
        Bundle result = new Bundle();
        if ("getBlurPercent".equals(method)) {
            result.putBoolean("blur_enabled", prefs.getBoolean("blur_enabled", true));
            int value = Math.max(0, Math.min(250, prefs.getInt("blur_percent", 0)));
            result.putInt("blur_percent", value);
        } else if ("getShortcutOpacity".equals(method)) {
            int value = Math.max(0, Math.min(100, prefs.getInt("shortcut_opacity_percent", 60)));
            result.putInt("shortcut_opacity_percent", value);
        } else {
            result.putBoolean("shortcut_enabled", prefs.getBoolean("shortcut_enabled", true));
            result.putInt("shortcut_opacity_percent", Math.max(0, Math.min(100, prefs.getInt("shortcut_opacity_percent", 60))));
            result.putInt("shortcut_color", Math.max(0, Math.min(2, prefs.getInt("shortcut_color", 0))));
            result.putInt("shortcut_effect", Math.max(0, Math.min(2, prefs.getInt("shortcut_effect", 1))));
        }
        return result;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
