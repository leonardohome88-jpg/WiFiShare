package com.wifishare.app;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;

import com.wifishare.core.PeerStore;
import com.wifishare.core.Protocol;
import com.wifishare.core.WiFiShareNode;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/** Ajustes: dispositivo, apariencia (Glassmorphism personalizable), seguridad, transferencias y almacenamiento. */
public final class SettingsActivity extends BaseActivity {
    private static final int REQ_BG = 21;
    private static final int[] CARD_COLORS = {0, 0xFFFFFFFF, 0xFF1E2128, 0xFFE8F1FF, 0xFFF3E8FF, 0xFFFFEEE6, 0xFFE6F6EE, 0xFF0F1B2D, 0xFF2A1730};

    @Override protected String screenTitle() { return "Ajustes"; }

    private Prefs p() { return App.prefs(); }

    @Override protected void build(LinearLayout body) {
        // ---------------- dispositivo
        body.addView(Ui.section(this, "Este dispositivo"));
        LinearLayout dev = Ui.card(this);
        final EditText name = Ui.input(this, "Nombre visible en la red", p().deviceName(), false);
        dev.addView(name);
        dev.addView(Ui.spacer(this, 8));
        dev.addView(Ui.button(this, "Guardar nombre", R.drawable.ic_check, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String s = name.getText().toString().trim();
                if (s.length() == 0 || s.length() > 60) { toast("Escribe un nombre de 1 a 60 caracteres."); return; }
                p().deviceName(s);
                NodeService.reload(SettingsActivity.this);
                toast("Nombre guardado. Los demás dispositivos lo verán en unos segundos.");
            }
        }), Ui.lp(-2, -2));
        WiFiShareNode n = App.node();
        if (n != null) dev.addView(Ui.text(this, "\nHuella: " + n.identity.fingerprint + "\nID: " + n.identity.deviceId
                + "\nProtocolo " + Protocol.NAME + " · puerto " + n.port() + " · versión " + BuildConfigCompat.versionName(this), 12, false, true));
        body.addView(dev);

        // ---------------- apariencia
        body.addView(Ui.section(this, "Apariencia"));
        LinearLayout ap = Ui.card(this);
        ap.addView(Ui.text(this, "Modo", 13, true, false));
        ap.addView(Rows.chips(this, new String[]{"Automático", "Claro", "Oscuro"}, p().themeMode(), new Rows.OnPick() {
            @Override public void pick(int i) { p().themeMode(i); themeChanged(); }
        }));
        ap.addView(Ui.text(this, "Tema", 13, true, false));
        int pi = 0;
        for (int i = 0; i < ThemeEngine.PRESET_IDS.length; i++) if (ThemeEngine.PRESET_IDS[i].equals(p().preset())) pi = i;
        ap.addView(Rows.chips(this, ThemeEngine.PRESET_NAMES, p().customBackground() ? -1 : pi, new Rows.OnPick() {
            @Override public void pick(int i) { p().preset(ThemeEngine.PRESET_IDS[i]); p().customBackground(false); themeChanged(); }
        }));
        ap.addView(Ui.spacer(this, 6));
        LinearLayout bgRow = Ui.hbox(this);
        bgRow.addView(Ui.button(this, "Usar mi imagen de fondo", R.drawable.ic_image, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
                try { startActivityForResult(i, REQ_BG); } catch (Exception e) { toast("No hay selector de imágenes disponible."); }
            }
        }));
        if (p().customBackground()) {
            View g = new View(this);
            bgRow.addView(g, Ui.lp(Ui.dp(this, 8), 1));
            bgRow.addView(Ui.button(this, "Quitar", R.drawable.ic_close, false, new View.OnClickListener() {
                @Override public void onClick(View v) { p().customBackground(false); themeChanged(); }
            }));
        }
        ap.addView(bgRow);
        final Switch auto = Ui.toggle(this, "Paleta automática a partir del fondo", p().autoPalette());
        auto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean v) { p().autoPalette(v); themeChanged(); }
        });
        ap.addView(auto);
        ap.addView(Ui.text(this, "Desenfoque del fondo", 13, true, false));
        ap.addView(slider(25, p().blur(), new Setter() { @Override public void set(int v) { p().blur(v); } }));
        ap.addView(Ui.text(this, "Transparencia de las tarjetas", 13, true, false));
        ap.addView(slider(90, p().transparency(), new Setter() { @Override public void set(int v) { p().transparency(v); } }));
        ap.addView(Ui.text(this, "Color de acento", 13, true, false));
        int[] acc = new int[ThemeEngine.ACCENTS.length + 1];
        System.arraycopy(ThemeEngine.ACCENTS, 0, acc, 1, ThemeEngine.ACCENTS.length);
        ap.addView(swatches(acc, p().accent(), new Setter() { @Override public void set(int v) { p().accent(v); } }));
        ap.addView(Ui.text(this, "Color de las tarjetas", 13, true, false));
        ap.addView(swatches(CARD_COLORS, p().cardColor(), new Setter() { @Override public void set(int v) { p().cardColor(v); } }));
        ap.addView(Ui.text(this, "El primer círculo (con borde) significa automático.", 11, false, true));
        body.addView(ap);

        // ---------------- seguridad
        body.addView(Ui.section(this, "Seguridad y privacidad"));
        LinearLayout sec = Ui.card(this);
        sec.addView(toggle("Permitir nuevas vinculaciones", p().acceptPairing(), new Toggler() { @Override public void set(boolean v) { p().acceptPairing(v); } }));
        sec.addView(toggle("Aceptar archivos automáticamente de dispositivos vinculados", p().autoAccept(), new Toggler() { @Override public void set(boolean v) { p().autoAccept(v); } }));
        sec.addView(toggle("Compartir mi biblioteca de vídeos e imágenes con dispositivos vinculados", p().shareLibrary(), new Toggler() { @Override public void set(boolean v) { p().shareLibrary(v); } }));
        sec.addView(Ui.text(this, "Contraseña de vinculación (opcional)", 13, true, false));
        final EditText pw = Ui.input(this, p().password().length() > 0 ? "•••••• (establecida)" : "Sin contraseña", "", true);
        sec.addView(pw);
        LinearLayout pr = Ui.hbox(this);
        pr.setPadding(0, Ui.dp(this, 8), 0, 0);
        pr.addView(Ui.button(this, "Guardar contraseña", R.drawable.ic_shield, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String s = pw.getText().toString();
                if (s.length() < 4) { toast("Usa al menos 4 caracteres."); return; }
                p().password(s);
                NodeService.reload(SettingsActivity.this);
                toast("Contraseña guardada: se pedirá al vincular nuevos dispositivos.");
                rebuild();
            }
        }));
        if (p().password().length() > 0) {
            View g = new View(this);
            pr.addView(g, Ui.lp(Ui.dp(this, 8), 1));
            pr.addView(Ui.button(this, "Quitar", R.drawable.ic_close, false, new View.OnClickListener() {
                @Override public void onClick(View v) { p().password(""); NodeService.reload(SettingsActivity.this); rebuild(); }
            }));
        }
        sec.addView(pr);
        sec.addView(Ui.text(this, "\nLas transferencias van siempre cifradas (AES-256-GCM) y se verifican con SHA-256. Solo se aceptan conexiones de la red local.", 12, false, true));
        body.addView(sec);

        // dispositivos vinculados y bloqueados
        body.addView(Ui.section(this, "Dispositivos"));
        LinearLayout dv = Ui.card(this);
        List<PeerStore.Peer> peers = n == null ? new java.util.ArrayList<PeerStore.Peer>() : n.peers.all();
        dv.addView(Ui.row(this, R.drawable.ic_link, peers.size() + " dispositivo(s) vinculado(s)", "Renombrar, probar, desvincular o bloquear",
                Ui.iconButton(this, R.drawable.ic_chevron_right, "Gestionar", new View.OnClickListener() {
                    @Override public void onClick(View v) { startActivity(new Intent(SettingsActivity.this, ConnectActivity.class)); }
                })));
        if (n != null) for (final PeerStore.Blocked b : n.peers.blockedList()) {
            dv.addView(Ui.divider(this));
            final WiFiShareNode fn = n;
            dv.addView(Ui.row(this, R.drawable.ic_block, b.name, "Bloqueado", Ui.button(this, "Desbloquear", 0, false, new View.OnClickListener() {
                @Override public void onClick(View v) { fn.peers.unblock(b.deviceId); rebuild(); }
            })));
        }
        body.addView(dv);

        // ---------------- transferencias
        body.addView(Ui.section(this, "Transferencias y almacenamiento"));
        LinearLayout tr = Ui.card(this);
        tr.addView(toggle("Modo de poca memoria (bloques de 64 KB, una transferencia a la vez)", p().lowRam(), new Toggler() {
            @Override public void set(boolean v) { p().lowRam(v); if (v) p().maxConcurrent(1); }
        }));
        tr.addView(Ui.text(this, "Transferencias simultáneas", 13, true, false));
        tr.addView(Rows.chips(this, new String[]{"1", "2", "3", "4"}, p().maxConcurrent() - 1, new Rows.OnPick() {
            @Override public void pick(int i) { p().maxConcurrent(i + 1); NodeService.reload(SettingsActivity.this); rebuild(); }
        }));
        tr.addView(Ui.text(this, "Carpeta de destino", 13, true, false));
        tr.addView(Rows.chips(this, new String[]{"Descargas/WiFiShare", "Carpeta privada de la app"}, p().destination(), new Rows.OnPick() {
            @Override public void pick(int i) { p().destination(i); rebuild(); }
        }));
        tr.addView(Ui.text(this, "Ahora: " + AndroidStorage.root(this).getAbsolutePath(), 12, false, true));
        tr.addView(toggle("Organizar automáticamente por tipo (Vídeos, Imágenes, Documentos…)", p().organize(), new Toggler() { @Override public void set(boolean v) { p().organize(v); } }));
        body.addView(tr);

        // ---------------- servicio
        body.addView(Ui.section(this, "Servicio"));
        LinearLayout sv = Ui.card(this);
        sv.addView(Ui.text(this, "WiFi Share se mantiene activo con una notificación para poder recibir archivos con la pantalla apagada. Puedes detenerlo; se reinicia al abrir la app.", 12, false, true));
        sv.addView(Ui.spacer(this, 8));
        sv.addView(Ui.button(this, "Detener WiFi Share", R.drawable.ic_close, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                startService(new Intent(SettingsActivity.this, NodeService.class).setAction("stop"));
                finishAffinity();
            }
        }), Ui.lp(-2, -2));
        body.addView(sv);
    }

    interface Setter { void set(int v); }

    interface Toggler { void set(boolean v); }

    private Switch toggle(String label, boolean v, final Toggler t) {
        Switch s = Ui.toggle(this, label, v);
        s.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) { t.set(on); NodeService.reload(SettingsActivity.this); }
        });
        return s;
    }

    private SeekBar slider(int max, int val, final Setter s) {
        SeekBar sb = Ui.slider(this, max, val);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {}
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) { s.set(b.getProgress()); themeChanged(); }
        });
        return sb;
    }

    private View swatches(int[] colors, int selected, final Setter s) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.hbox(this);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 10));
        for (final int c : colors) {
            View v = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(c == 0 ? ThemeEngine.withAlpha(ThemeEngine.text(this), 30) : c);
            boolean on = c == selected;
            g.setStroke(Ui.dp(this, on ? 3 : 1), on ? ThemeEngine.text(this) : ThemeEngine.withAlpha(ThemeEngine.text(this), 80));
            v.setBackground(g);
            v.setContentDescription(c == 0 ? "Automático" : String.format("#%06X", c & 0xFFFFFF));
            LinearLayout.LayoutParams lp = Ui.lp(Ui.dp(this, 36), Ui.dp(this, 36));
            lp.rightMargin = Ui.dp(this, 10);
            Ui.pressable(v);
            v.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { s.set(c); themeChanged(); } });
            row.addView(v, lp);
        }
        hs.addView(row);
        return hs;
    }

    private void themeChanged() {
        ThemeEngine.invalidate();
        rebuild();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_BG || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        toast("Aplicando fondo…");
        Rows.bg(new Runnable() {
            @Override public void run() {
                // Solo el fondo de la interfaz se reduce a 1600 px; no afecta a ningún archivo compartido.
                Bitmap b = Media.decodeSampled(SettingsActivity.this, u, 1600);
                boolean ok = false;
                if (b != null) {
                    File f = ThemeEngine.backgroundFile(SettingsActivity.this);
                    File tmp = new File(f.getPath() + ".tmp");
                    try {
                        FileOutputStream o = new FileOutputStream(tmp);
                        b.compress(Bitmap.CompressFormat.JPEG, 90, o);
                        o.close();
                        ok = tmp.renameTo(f);
                    } catch (Exception ignored) {}
                    b.recycle();
                }
                final boolean fok = ok;
                Bus.ui(new Runnable() {
                    @Override public void run() {
                        if (!fok) { toast("No se pudo usar esa imagen."); return; }
                        p().customBackground(true);
                        themeChanged();
                    }
                });
            }
        });
    }
}
