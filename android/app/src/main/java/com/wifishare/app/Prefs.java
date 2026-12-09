package com.wifishare.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import com.wifishare.core.Protocol;
import com.wifishare.core.WiFiShareNode;

/** Configuración persistente (SharedPreferences). Se conserva al cerrar la app. */
public final class Prefs {
    private final SharedPreferences sp;
    private final Context ctx;

    Prefs(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.sp = ctx.getSharedPreferences("wifishare", Context.MODE_PRIVATE);
        if (!sp.contains("deviceName")) {
            String n = Build.MODEL == null ? "Android" : Build.MODEL;
            String m = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER;
            if (m.length() > 0 && !n.toLowerCase(java.util.Locale.ROOT).startsWith(m.toLowerCase(java.util.Locale.ROOT)))
                n = Character.toUpperCase(m.charAt(0)) + m.substring(1) + " " + n;
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            boolean lowRam = am != null && (am.isLowRamDevice() || am.getMemoryClass() <= 64);
            sp.edit().putString("deviceName", n).putBoolean("lowRam", lowRam).apply();
        }
    }

    public SharedPreferences raw() { return sp; }

    public String deviceName() { return sp.getString("deviceName", "Android"); }
    public void deviceName(String v) { sp.edit().putString("deviceName", v).apply(); }

    public String password() { return sp.getString("password", ""); }
    public void password(String v) { sp.edit().putString("password", v).apply(); }

    public boolean autoAccept() { return sp.getBoolean("autoAccept", false); }
    public void autoAccept(boolean v) { sp.edit().putBoolean("autoAccept", v).apply(); }

    public boolean acceptPairing() { return sp.getBoolean("acceptPairing", true); }
    public void acceptPairing(boolean v) { sp.edit().putBoolean("acceptPairing", v).apply(); }

    public boolean shareLibrary() { return sp.getBoolean("shareLibrary", true); }
    public void shareLibrary(boolean v) { sp.edit().putBoolean("shareLibrary", v).apply(); }

    public boolean lowRam() { return sp.getBoolean("lowRam", false); }
    public void lowRam(boolean v) { sp.edit().putBoolean("lowRam", v).apply(); }

    public int maxConcurrent() { return sp.getInt("maxConcurrent", lowRam() ? 1 : 2); }
    public void maxConcurrent(int v) { sp.edit().putInt("maxConcurrent", v).apply(); }

    public boolean organize() { return sp.getBoolean("organize", true); }
    public void organize(boolean v) { sp.edit().putBoolean("organize", v).apply(); }

    /** 0 = Descargas/WiFiShare, 1 = carpeta privada de la app. */
    public int destination() { return sp.getInt("destination", 0); }
    public void destination(int v) { sp.edit().putInt("destination", v).apply(); }

    public boolean runInBackground() { return sp.getBoolean("background", true); }
    public void runInBackground(boolean v) { sp.edit().putBoolean("background", v).apply(); }

    // ---- apariencia ----
    public int themeMode() { return sp.getInt("themeMode", 0); }          // 0 auto, 1 claro, 2 oscuro
    public void themeMode(int v) { sp.edit().putInt("themeMode", v).apply(); }
    public String preset() { return sp.getString("preset", "fluent"); }
    public void preset(String v) { sp.edit().putString("preset", v).apply(); }
    public boolean customBackground() { return sp.getBoolean("customBg", false); }
    public void customBackground(boolean v) { sp.edit().putBoolean("customBg", v).apply(); }
    public int blur() { return sp.getInt("blur", 18); }                    // 0–25
    public void blur(int v) { sp.edit().putInt("blur", v).apply(); }
    public int transparency() { return sp.getInt("transparency", 45); }    // 0–90 %
    public void transparency(int v) { sp.edit().putInt("transparency", v).apply(); }
    public int accent() { return sp.getInt("accent", 0); }                 // 0 = el del tema
    public void accent(int v) { sp.edit().putInt("accent", v).apply(); }
    public int cardColor() { return sp.getInt("cardColor", 0); }           // 0 = automático
    public void cardColor(int v) { sp.edit().putInt("cardColor", v).apply(); }
    public boolean autoPalette() { return sp.getBoolean("autoPalette", true); }
    public void autoPalette(boolean v) { sp.edit().putBoolean("autoPalette", v).apply(); }

    /** Aplica los ajustes actuales a la configuración del motor. */
    public void applyTo(WiFiShareNode.Config c) {
        c.deviceName = deviceName();
        c.password = password().length() == 0 ? null : password();
        c.autoAcceptPaired = autoAccept();
        c.acceptPairing = acceptPairing();
        c.libraryEnabled = shareLibrary();
        c.chunkSize = lowRam() ? Protocol.LOW_RAM_CHUNK : Protocol.DEFAULT_CHUNK;
        c.maxConcurrent = maxConcurrent();
    }
}
