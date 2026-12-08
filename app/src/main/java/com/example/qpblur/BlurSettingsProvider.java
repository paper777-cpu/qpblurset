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
    @Override public Bundle call(String method, String arg, Bundle extras) {
        if (!"getFeatureSettings".equals(method) && !"getBlurPercent".equals(method)) return super.call(method, arg, extras);
        verifySystemUiCaller();
        SharedPreferences prefs = getContext().getSharedPreferences("settings", 0);
        Bundle result = new Bundle();
        result.putInt("blur_percent", Math.max(0, Math.min(250, prefs.getInt("blur_percent", 70))));
        result.putBoolean("hide_battery_percent", prefs.getBoolean("hide_battery_percent", false));
        result.putBoolean("panel_animation", prefs.getBoolean("panel_animation", false));
        return result;
    }
    private void verifySystemUiCaller() {
        int uid = Binder.getCallingUid();
        String[] packages = getContext().getPackageManager().getPackagesForUid(uid);
        boolean allowed = false;
        if (packages != null) for (String name : packages) if ("com.android.systemui".equals(name)) { allowed = true; break; }
        if (!allowed) throw new SecurityException("Only SystemUI may read QPBlurSet settings");
    }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}