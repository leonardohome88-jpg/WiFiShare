package com.wifishare.app;

import android.content.Context;

final class BuildConfigCompat {
    private BuildConfigCompat() {}

    static String versionName(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; }
        catch (Exception e) { return "1.0.0"; }
    }
}
