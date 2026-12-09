package com.wifishare.app;

import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.location.LocationManager;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.wifishare.core.WiFiShareNode;

/**
 * Hotspot: crea una red local sin router.
 * <ul>
 *   <li>Android 8.0+ (API 26): {@link WifiManager#startLocalOnlyHotspot} — API pública; el sistema
 *       elige el nombre y la contraseña (no se pueden fijar desde una app sin privilegios).</li>
 *   <li>Cualquier versión: abrir los ajustes del sistema para activar el "Punto de acceso
 *       Wi-Fi" con nombre y contraseña propios (no se usa ningún método oculto ni reflexión).</li>
 * </ul>
 */
public final class HotspotActivity extends BaseActivity {

    /** Mantiene la reserva mientras viva el proceso (el servicio en primer plano lo mantiene vivo). */
    static final class Holder {
        static Object reservation;  // WifiManager.LocalOnlyHotspotReservation (API 26+)
        static String ssid, pass;
        static String error;
        static boolean starting;
    }

    private LinearLayout statusBox, peersBox;

    @Override protected String screenTitle() { return "Hotspot"; }

    @Override protected void build(LinearLayout body) {
        statusBox = Ui.card(this);
        body.addView(statusBox);

        body.addView(Ui.section(this, "Opción 1 · Hotspot rápido de WiFi Share"));
        LinearLayout a = Ui.card(this);
        if (Build.VERSION.SDK_INT >= 26) {
            a.addView(Ui.text(this, "Crea una red local solo para compartir (sin Internet). Android genera el nombre y la contraseña; el otro equipo se une escaneando el QR o escribiéndolos.", 13, false, true));
            a.addView(Ui.spacer(this, 10));
            if (Holder.reservation == null) {
                a.addView(Ui.button(this, Holder.starting ? "Activando…" : "Activar hotspot", R.drawable.ic_hotspot, true, new View.OnClickListener() {
                    @Override public void onClick(View v) { startLocalOnly(); }
                }), Ui.lp(-2, -2));
            } else {
                a.addView(Ui.button(this, "Detener hotspot", R.drawable.ic_close, false, new View.OnClickListener() {
                    @Override public void onClick(View v) { stopLocalOnly(); }
                }), Ui.lp(-2, -2));
            }
            if (Holder.error != null) {
                a.addView(Ui.spacer(this, 8));
                a.addView(Ui.text(this, Holder.error, 13, true, false));
            }
        } else {
            a.addView(Ui.text(this, "Android " + Build.VERSION.RELEASE + " no ofrece a las apps una API pública para crear un hotspot. Usa la opción 2 (ajustes del sistema): funciona igual con WiFi Share.", 13, false, true));
        }
        body.addView(a);

        body.addView(Ui.section(this, "Opción 2 · Punto de acceso del sistema (nombre y contraseña propios)"));
        LinearLayout b = Ui.card(this);
        b.addView(Ui.text(this, "1. Pulsa «Abrir ajustes» y activa «Punto de acceso Wi-Fi» / «Zona Wi-Fi portátil».\n"
                + "2. Allí puedes cambiar el nombre de la red y la contraseña.\n"
                + "3. Conecta el PC con Windows, la tableta u otro teléfono a esa red.\n"
                + "4. Vuelve aquí: WiFi Share detecta el hotspot y muestra su IP. Los datos móviles no se usan para transferir.", 13, false, false));
        b.addView(Ui.spacer(this, 10));
        b.addView(Ui.button(this, "Abrir ajustes de hotspot", R.drawable.ic_settings, false, new View.OnClickListener() {
            @Override public void onClick(View v) { openTetherSettings(HotspotActivity.this); }
        }), Ui.lp(-2, -2));
        body.addView(b);

        body.addView(Ui.section(this, "Equipos con WiFi Share en esta red"));
        peersBox = Ui.card(this);
        body.addView(peersBox);
        refresh();
    }

    private void refresh() {
        if (statusBox == null) return;
        statusBox.removeAllViews();
        NetInfo.Iface hs = NetInfo.hotspotIface();
        WiFiShareNode n = App.node();
        boolean ours = Holder.reservation != null;
        LinearLayout r = Ui.hbox(this);
        r.addView(Ui.iconBadge(this, R.drawable.ic_hotspot, 48));
        LinearLayout col = Ui.vbox(this);
        col.setPadding(Ui.dp(this, 12), 0, 0, 0);
        col.addView(Ui.text(this, ours ? "Hotspot de WiFi Share activo" : hs != null ? "Hotspot del sistema activo" : "Hotspot desactivado", 17, true, false));
        String ip = hs != null ? hs.ip : null;
        col.addView(Ui.text(this, ip != null ? "IP del servidor: " + ip + (n != null ? ":" + n.port() : "")
                : ours ? "Obteniendo IP…" : "Activa una de las opciones de abajo", 13, false, true));
        r.addView(col, Ui.weight(1));
        statusBox.addView(r);
        if (ours && Holder.ssid != null) {
            statusBox.addView(Ui.spacer(this, 10));
            statusBox.addView(Ui.row(this, R.drawable.ic_wifi, "Red: " + Holder.ssid, "Contraseña: " + (Holder.pass == null ? "(abierta)" : Holder.pass), null));
            Bitmap q = QrUtil.encode(QrUtil.wifiPayload(Holder.ssid, Holder.pass), Ui.dp(this, 220), 0xFF111111, 0xFFFFFFFF);
            if (q != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(q);
                iv.setBackground(ThemeEngine.pill(this, 0xFFFFFFFF));
                int s = Ui.dp(this, 220);
                LinearLayout.LayoutParams lp = Ui.lp(s, s);
                lp.gravity = Gravity.CENTER_HORIZONTAL;
                lp.topMargin = Ui.dp(this, 8);
                statusBox.addView(iv, lp);
                android.widget.TextView t = Ui.text(this, "Escanea con la cámara del otro teléfono para unirte. En Windows, elige la red en el icono Wi-Fi y escribe la contraseña.", 12, false, true);
                t.setGravity(Gravity.CENTER);
                statusBox.addView(t);
            }
        }
        peersBox.removeAllViews();
        int c = 0;
        if (n != null) for (Rows.Dev d : Rows.devices(n)) {
            if (!d.online) continue;
            if (hs != null && !sameSubnet(hs.ip, d.host)) continue;
            if (c++ > 0) peersBox.addView(Ui.divider(this));
            peersBox.addView(Ui.row(this, Rows.platformIcon(d.platform), d.name, d.host + (d.paired ? " · vinculado" : " · sin vincular"), Rows.dot(this, true)));
        }
        if (c == 0) peersBox.addView(Ui.text(this, "Ninguno todavía. Cuando un equipo se una a la red y abra WiFi Share, aparecerá aquí. (Android no permite a las apps listar todos los clientes del hotspot; se muestran los que ejecutan WiFi Share.)", 13, false, true));
    }

    private static boolean sameSubnet(String a, String b) {
        if (a == null || b == null) return false;
        int i = a.lastIndexOf('.'), j = b.lastIndexOf('.');
        return i > 0 && j > 0 && a.substring(0, i).equals(b.substring(0, j));
    }

    // ------------------------------------------------------------------ LocalOnlyHotspot (API 26+)

    private void startLocalOnly() {
        if (Build.VERSION.SDK_INT < 26 || Holder.starting) return;
        String[] perms = Build.VERSION.SDK_INT >= 33 ? new String[]{"android.permission.NEARBY_WIFI_DEVICES"}
                : new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION};
        final String needed = perms[0];
        withPermissions(perms, new Runnable() {
            @Override public void run() {
                if (!has(needed)) {
                    Holder.error = Build.VERSION.SDK_INT >= 33 ? "Hace falta el permiso «Dispositivos cercanos» para crear el hotspot."
                            : "Android exige el permiso de ubicación para crear el hotspot (no se usa tu ubicación).";
                    rebuild();
                    return;
                }
                if (Build.VERSION.SDK_INT < 33 && !locationOn()) {
                    Holder.error = "Activa la ubicación del teléfono: Android la requiere para crear el hotspot en esta versión.";
                    rebuild();
                    try { startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); } catch (Exception ignored) {}
                    return;
                }
                doStart();
            }
        });
    }

    private boolean locationOn() {
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return true;
        if (Build.VERSION.SDK_INT >= 28) return lm.isLocationEnabled();
        return lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
    }

    @TargetApi(26)
    private void doStart() {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm == null) return;
        String perm = Build.VERSION.SDK_INT >= 33 ? "android.permission.NEARBY_WIFI_DEVICES" : android.Manifest.permission.ACCESS_FINE_LOCATION;
        if (checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        Holder.starting = true;
        Holder.error = null;
        rebuild();
        try {
            wm.startLocalOnlyHotspot(new WifiManager.LocalOnlyHotspotCallback() {
                @Override public void onStarted(WifiManager.LocalOnlyHotspotReservation res) {
                    Holder.starting = false;
                    Holder.reservation = res;
                    readConfig(res);
                    afterChange();
                }

                @Override public void onStopped() {
                    Holder.starting = false;
                    Holder.reservation = null;
                    Holder.ssid = Holder.pass = null;
                    afterChange();
                }

                @Override public void onFailed(int reason) {
                    Holder.starting = false;
                    Holder.reservation = null;
                    Holder.error = reason == ERROR_INCOMPATIBLE_MODE
                            ? "Este teléfono no puede crear el hotspot mientras está activo el punto de acceso del sistema o, en algunos modelos, conectado a otra Wi-Fi. Desconéctalo o usa la opción 2."
                            : reason == ERROR_TETHERING_DISALLOWED ? "El administrador del dispositivo no permite crear hotspots."
                            : reason == ERROR_NO_CHANNEL ? "No hay un canal Wi-Fi disponible ahora mismo. Inténtalo de nuevo."
                            : "Android no pudo crear el hotspot (código " + reason + "). Usa la opción 2.";
                    afterChange();
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (SecurityException e) {
            Holder.starting = false;
            Holder.error = "Android denegó el permiso para crear el hotspot.";
            rebuild();
        } catch (Exception e) {
            Holder.starting = false;
            Holder.error = "No se pudo crear el hotspot: " + e.getMessage();
            rebuild();
        }
    }

    @SuppressWarnings("deprecation")
    @TargetApi(26)
    private static void readConfig(WifiManager.LocalOnlyHotspotReservation res) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.net.wifi.SoftApConfiguration c = res.getSoftApConfiguration();
                Holder.ssid = c.getSsid();
                Holder.pass = c.getPassphrase();
            } else {
                WifiConfiguration c = res.getWifiConfiguration();
                if (c != null) { Holder.ssid = c.SSID; Holder.pass = c.preSharedKey; }
            }
        } catch (Exception ignored) {}
    }

    @TargetApi(26)
    private void stopLocalOnly() {
        Object r = Holder.reservation;
        Holder.reservation = null;
        Holder.ssid = Holder.pass = null;
        if (r != null) ((WifiManager.LocalOnlyHotspotReservation) r).close();
        rebuild();
    }

    private void afterChange() {
        if (!isFinishing()) rebuild();
        // la IP de la nueva interfaz tarda un momento en aparecer
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() { if (!isFinishing()) refresh(); WiFiShareNode n = App.node(); if (n != null) n.scan(); }
        }, 2500);
    }

    /** Abre los ajustes de punto de acceso; si el fabricante no expone esa pantalla, los ajustes de red. */
    static void openTetherSettings(Context c) {
        Intent[] tries = {
                new Intent().setComponent(new ComponentName("com.android.settings", "com.android.settings.TetherSettings")),
                new Intent("android.settings.TETHER_SETTINGS"),
                new Intent(Settings.ACTION_WIRELESS_SETTINGS),
                new Intent(Settings.ACTION_SETTINGS)};
        for (Intent i : tries) {
            try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; } catch (Exception ignored) {}
        }
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override public void onEvent(String type, Object payload) {
        if (Bus.DEVICES.equals(type) || Bus.NODE.equals(type)) refresh();
    }
}
