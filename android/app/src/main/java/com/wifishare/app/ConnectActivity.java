package com.wifishare.app;

import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import com.wifishare.core.PeerStore;
import com.wifishare.core.Protocol;
import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.WsClient;
import com.wifishare.core.pairing.PairingManager;
import com.wifishare.core.pairing.PairingSession;

import java.util.List;
import java.util.Map;

/**
 * Conectar / vincular: detección automática, escaneo de QR, IP manual, confirmación con
 * código de 6 dígitos y gestión de dispositivos vinculados y bloqueados.
 */
public final class ConnectActivity extends BaseActivity {
    private LinearLayout foundBox, pairedBox;
    private PairingSession current;
    private Dialog pairDialog;
    private LinearLayout pairContent;

    @Override protected String screenTitle() { return "Conectar dispositivos"; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        handleIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIntent(i);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        Uri data = i.getData();
        if (data != null && "wifishare".equals(data.getScheme())) { startFromQr(data.toString()); return; }
        String h = i.getStringExtra("pairHost");
        if (h != null) startPair(h, i.getIntExtra("pairPort", Protocol.HTTP_PORT), i.getStringExtra("pairFp"), null, null);
    }

    @Override protected void build(LinearLayout body) {
        LinearLayout ways = Ui.card(this);
        ways.addView(Ui.text(this, "Abre WiFi Share en el PC con Windows, otro teléfono o la tableta, conectados a la misma red Wi-Fi o al Hotspot. Elige cómo vincular:", 13, false, true));
        ways.addView(Ui.spacer(this, 10));
        java.util.List<View> btns = new java.util.ArrayList<View>();
        btns.add(Ui.button(this, "Escanear QR", R.drawable.ic_qr, true, new View.OnClickListener() {
            @Override public void onClick(View v) { scan(); }
        }));
        btns.add(Ui.button(this, "Conectar por IP", R.drawable.ic_link, false, new View.OnClickListener() {
            @Override public void onClick(View v) { manualDialog(null, Protocol.HTTP_PORT, null); }
        }));
        btns.add(Ui.button(this, "Mostrar mi QR", R.drawable.ic_receive, false, new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(ConnectActivity.this, ReceiveActivity.class)); }
        }));
        ways.addView(Rows.grid(this, btns, Ui.screenWidthDp(this) >= 480 ? 3 : 1));
        body.addView(ways);

        LinearLayout fh = Ui.hbox(this);
        fh.addView(Ui.section(this, "Detectados en la red"), Ui.weight(1));
        fh.addView(Ui.iconButton(this, R.drawable.ic_refresh, "Buscar de nuevo", new View.OnClickListener() {
            @Override public void onClick(View v) { WiFiShareNode n = App.node(); if (n != null) n.scan(); toast("Buscando…"); }
        }));
        body.addView(fh);
        foundBox = Ui.card(this);
        body.addView(foundBox);

        body.addView(Ui.section(this, "Dispositivos vinculados"));
        pairedBox = Ui.card(this);
        body.addView(pairedBox);
        refresh();
    }

    private void refresh() {
        if (foundBox == null) return;
        foundBox.removeAllViews();
        pairedBox.removeAllViews();
        final WiFiShareNode n = App.node();
        List<Rows.Dev> devs = Rows.devices(n);
        int f = 0, p = 0;
        for (final Rows.Dev d : devs) {
            if (!d.paired) {
                if (f++ > 0) foundBox.addView(Ui.divider(this));
                LinearLayout row = Ui.row(this, Rows.platformIcon(d.platform), d.name,
                        PromptActivity.platformLabel(d.platform) + " · " + d.host + " · huella " + (d.found != null ? d.found.fingerprint : ""),
                        Ui.button(this, "Vincular", R.drawable.ic_link, true, new View.OnClickListener() {
                            @Override public void onClick(View v) { startPair(d.host, d.port, d.found != null ? d.found.fingerprint : null, null, null); }
                        }));
                foundBox.addView(row);
            } else {
                if (p++ > 0) pairedBox.addView(Ui.divider(this));
                LinearLayout row = Ui.row(this, Rows.platformIcon(d.platform), d.name, Rows.devSubtitle(d), Rows.dot(this, d.online));
                Ui.pressable(row);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { manageDialog(d); }
                });
                pairedBox.addView(row);
            }
        }
        if (f == 0) foundBox.addView(Ui.text(this, n == null ? "Iniciando…"
                : "Ningún dispositivo nuevo detectado. Si la red bloquea la detección (Wi-Fi de invitados, aislamiento AP), usa el QR o la IP.", 13, false, true));
        if (p == 0) pairedBox.addView(Ui.text(this, "Aún no hay dispositivos vinculados.", 13, false, true));
        if (n != null && !n.peers.blockedList().isEmpty()) {
            pairedBox.addView(Ui.divider(this));
            pairedBox.addView(Ui.text(this, n.peers.blockedList().size() + " dispositivo(s) bloqueado(s) · gestionar en Ajustes", 12, false, true));
        }
    }

    // ------------------------------------------------------------------ vinculación

    private void scan() {
        withPermissions(new String[]{android.Manifest.permission.CAMERA}, new Runnable() {
            @Override public void run() {
                if (!has(android.Manifest.permission.CAMERA)) { toast("Sin permiso de cámara no se puede escanear. Usa la IP o el código."); return; }
                IntentIntegrator ii = new IntentIntegrator(ConnectActivity.this);
                ii.setDesiredBarcodeFormats(IntentIntegrator.QR_CODE);
                ii.setPrompt("Apunta al código QR de WiFi Share");
                ii.setBeepEnabled(false);
                ii.setOrientationLocked(false);
                ii.initiateScan();
            }
        });
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        IntentResult r = IntentIntegrator.parseActivityResult(req, res, data);
        if (r != null) {
            if (r.getContents() != null) startFromQr(r.getContents());
            return;
        }
        super.onActivityResult(req, res, data);
    }

    private void startFromQr(String text) {
        Map<String, String> m = PairingManager.parseQr(text);
        if (m == null) { toast("Este código QR no es de WiFi Share."); return; }
        final String[] hosts = m.get("h").split(",");
        int port = Protocol.HTTP_PORT;
        try { port = Integer.parseInt(m.get("p")); } catch (Exception ignored) {}
        final String fp = m.get("fp"), tk = m.get("tk");
        final int fport = port;
        showPairDialog("Buscando " + (m.get("n") != null ? m.get("n") : "el dispositivo") + "…", null);
        // El QR incluye todas las IP del otro equipo: se usa la primera que responda desde esta red.
        Rows.bg(new Runnable() {
            @Override public void run() {
                String ok = null;
                for (String h : hosts) {
                    try { WsClient.info(h.trim(), fport); ok = h.trim(); break; } catch (Exception ignored) {}
                }
                final String host = ok;
                Bus.ui(new Runnable() {
                    @Override public void run() {
                        if (host == null) {
                            showPairDialog("No se puede llegar al dispositivo",
                                    "Ninguna de sus direcciones (" + join(hosts) + ") responde desde esta red. Comprueba que ambos estén en la misma Wi-Fi o Hotspot y que el cortafuegos de Windows permita WiFi Share.");
                        } else startPair(host, fport, fp, tk, null);
                    }
                });
            }
        });
    }

    private static String join(String[] a) {
        StringBuilder sb = new StringBuilder();
        for (String s : a) sb.append(sb.length() > 0 ? ", " : "").append(s);
        return sb.toString();
    }

    private void startPair(String host, int port, String fp, String token, String password) {
        WiFiShareNode n = App.node();
        if (n == null) { toast("El servicio aún no está listo."); return; }
        if (host == null || host.trim().isEmpty()) { toast("Falta la dirección IP."); return; }
        current = n.pairing.pairOutgoing(host.trim(), port, fp, token, password);
        currentFp = fp;
        currentToken = token;
        showPairDialog("Conectando con " + host + "…", null);
    }

    private String currentFp, currentToken;

    private void showPairDialog(String title, String msg) {
        if (pairDialog == null || !pairDialog.isShowing()) {
            pairContent = Ui.vbox(this);
            pairDialog = Ui.dialog(this, "Vinculación", pairContent, null, null, "Cerrar", new Runnable() {
                @Override public void run() { cancelCurrent(); }
            });
            pairDialog.setCanceledOnTouchOutside(false);
            pairDialog.setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
                @Override public void onCancel(android.content.DialogInterface d) { cancelCurrent(); }
            });
        }
        pairContent.removeAllViews();
        pairContent.addView(Ui.text(this, title, 17, true, false));
        if (msg != null) {
            TextView t = Ui.text(this, msg, 14, false, true);
            t.setPadding(0, Ui.dp(this, 8), 0, 0);
            pairContent.addView(t);
        }
    }

    private void cancelCurrent() {
        WiFiShareNode n = App.node();
        PairingSession s = current;
        current = null;
        if (n != null && s != null && !s.finished()) n.pairing.confirmOutgoing(s, false);
    }

    private void updatePair(final PairingSession s) {
        if (pairContent == null || pairDialog == null || !pairDialog.isShowing()) return;
        switch (s.state) {
            case CONNECTING:
            case AWAITING_REVEAL:
                showPairDialog("Conectando con " + s.peerHost + "…", null);
                break;
            case PENDING:
            case ACCEPTED:
                if (s.viaQr) {
                    showPairDialog("Vinculando con " + s.peerName + "…", "La identidad se verificó con el código QR.");
                } else if (!s.localConfirmed) {
                    showPairDialog("¿Ves este mismo código en " + s.peerName + "?", null);
                    TextView code = Ui.text(this, s.sasDisplay(), 40, true, false);
                    code.setTextColor(ThemeEngine.accent(this));
                    code.setGravity(Gravity.CENTER);
                    pairContent.addView(code, Ui.matchWrap());
                    pairContent.addView(Ui.text(this, "Confírmalo aquí y también en el otro dispositivo. Huella: " + s.peerFingerprint, 12, false, true));
                    LinearLayout b = Ui.hbox(this);
                    b.setGravity(Gravity.END);
                    b.setPadding(0, Ui.dp(this, 12), 0, 0);
                    b.addView(Ui.button(this, "No coincide", R.drawable.ic_close, false, new View.OnClickListener() {
                        @Override public void onClick(View v) { App.node().pairing.confirmOutgoing(s, false); }
                    }));
                    View gap = new View(this);
                    b.addView(gap, Ui.lp(Ui.dp(this, 8), 1));
                    b.addView(Ui.button(this, "Coincide", R.drawable.ic_check, true, new View.OnClickListener() {
                        @Override public void onClick(View v) { App.node().pairing.confirmOutgoing(s, true); }
                    }));
                    pairContent.addView(b, Ui.matchWrap());
                } else {
                    showPairDialog("Esperando confirmación en " + s.peerName + "…", "Código " + s.sasDisplay() + ". Acepta la solicitud en el otro dispositivo.");
                }
                break;
            case PAIRED:
                showPairDialog("Vinculado con " + s.peerName, "Ya puedes enviar y recibir archivos. El dispositivo quedará recordado.");
                pairContent.addView(Ui.spacer(this, 10));
                final String id = s.peerDeviceId;
                pairContent.addView(Ui.button(this, "Enviar archivos", R.drawable.ic_send, true, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        pairDialog.dismiss();
                        startActivity(new Intent(ConnectActivity.this, SendActivity.class).putExtra("peer", id));
                    }
                }), Ui.lp(-2, -2));
                current = null;
                refresh();
                break;
            default:
                if ("password_required".equals(s.error)) {
                    pairDialog.dismiss();
                    askPassword(s.peerHost, s.peerPort, s.peerName);
                } else {
                    String msg = s.error != null ? s.error : s.state == PairingSession.State.REJECTED ? "El otro dispositivo rechazó la vinculación." : "La vinculación no se completó.";
                    if (msg.contains("password")) msg = "Contraseña incorrecta.";
                    showPairDialog(s.state == PairingSession.State.CANCELLED ? "Vinculación cancelada" : "No se pudo vincular", msg);
                }
                current = null;
        }
    }

    private void askPassword(final String host, final int port, String name) {
        LinearLayout c = Ui.vbox(this);
        c.addView(Ui.text(this, (name != null ? name : host) + " está protegido con contraseña.", 14, false, true));
        c.addView(Ui.spacer(this, 8));
        final EditText pw = Ui.input(this, "Contraseña", "", true);
        c.addView(pw);
        final String fp = currentFp, tk = currentToken;
        Ui.dialog(this, "Contraseña de vinculación", c, "Vincular", new Runnable() {
            @Override public void run() { startPair(host, port, fp, tk, pw.getText().toString()); }
        }, "Cancelar", null);
    }

    private void manualDialog(String host, int port, String name) {
        LinearLayout c = Ui.vbox(this);
        c.addView(Ui.text(this, "Escribe la IP que muestra WiFi Share en el otro equipo (por ejemplo 192.168.1.20). El puerto normal es " + Protocol.HTTP_PORT + ".", 13, false, true));
        c.addView(Ui.spacer(this, 8));
        final EditText ip = Ui.input(this, "Dirección IP", host == null ? "" : host, false);
        ip.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        c.addView(ip);
        c.addView(Ui.spacer(this, 8));
        final EditText pt = Ui.input(this, "Puerto", String.valueOf(port), false);
        pt.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        c.addView(pt);
        c.addView(Ui.spacer(this, 8));
        final EditText pw = Ui.input(this, "Contraseña (si el otro equipo la pide)", "", true);
        c.addView(pw);
        Ui.dialog(this, "Conectar por IP", c, "Conectar", new Runnable() {
            @Override public void run() {
                String h = ip.getText().toString().trim();
                int p = Protocol.HTTP_PORT;
                if (h.contains(":") && h.indexOf(':') == h.lastIndexOf(':')) {
                    try { p = Integer.parseInt(h.substring(h.indexOf(':') + 1)); } catch (Exception ignored) {}
                    h = h.substring(0, h.indexOf(':'));
                } else {
                    try { p = Integer.parseInt(pt.getText().toString().trim()); } catch (Exception ignored) {}
                }
                String pass = pw.getText().toString();
                startPair(h, p, null, null, pass.length() == 0 ? null : pass);
            }
        }, "Cancelar", null);
    }

    // ------------------------------------------------------------------ gestión

    private void manageDialog(final Rows.Dev d) {
        final WiFiShareNode n = App.node();
        if (n == null) return;
        final PeerStore.Peer p = n.peers.get(d.id);
        if (p == null) return;
        LinearLayout c = Ui.vbox(this);
        c.addView(Ui.text(this, PromptActivity.platformLabel(p.platform) + (p.model != null && p.model.length() > 0 ? " · " + p.model : ""), 13, false, true));
        c.addView(Ui.text(this, "Última IP: " + p.host + ":" + p.port, 13, false, true));
        c.addView(Ui.text(this, "Vinculado: " + android.text.format.DateFormat.getDateFormat(this).format(new java.util.Date(p.pairedAt)), 13, false, true));
        if (p.lastSeen > 0) c.addView(Ui.text(this, "Visto: " + android.text.format.DateUtils.getRelativeTimeSpanString(p.lastSeen), 13, false, true));
        c.addView(Ui.text(this, "Huella: " + com.wifishare.core.Crypto.fingerprintOf(com.wifishare.core.Codec.unb64(p.pubKey)), 12, false, true));
        c.addView(Ui.spacer(this, 10));
        final Dialog[] dlg = new Dialog[1];
        c.addView(Ui.button(this, "Enviar archivos", R.drawable.ic_send, true, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg[0].dismiss(); startActivity(new Intent(ConnectActivity.this, SendActivity.class).putExtra("peer", p.deviceId)); }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Ver su biblioteca", R.drawable.ic_library, false, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg[0].dismiss(); startActivity(new Intent(ConnectActivity.this, LibraryActivity.class).putExtra("peer", p.deviceId)); }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Probar conexión", R.drawable.ic_refresh, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                toast("Probando conexión con " + p.name + "…");
                Rows.bg(new Runnable() {
                    @Override public void run() {
                        final boolean ok = n.ping(p.deviceId);
                        Bus.ui(new Runnable() { @Override public void run() { toast(ok ? p.name + " responde correctamente." : p.name + " no responde. ¿Está abierto y en la misma red?"); refresh(); } });
                    }
                });
            }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Cambiar nombre", R.drawable.ic_edit, false, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg[0].dismiss();
                final EditText e = Ui.input(ConnectActivity.this, "Nombre", p.name, false);
                Ui.dialog(ConnectActivity.this, "Nombre del dispositivo", e, "Guardar", new Runnable() {
                    @Override public void run() { if (e.getText().toString().trim().length() > 0) n.peers.rename(p.deviceId, e.getText().toString().trim()); refresh(); }
                }, "Cancelar", null);
            }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Desvincular", R.drawable.ic_trash, false, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg[0].dismiss(); unpair(p, false); }
        }));
        c.addView(Ui.spacer(this, 6));
        c.addView(Ui.button(this, "Bloquear", R.drawable.ic_block, false, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg[0].dismiss(); unpair(p, true); }
        }));
        dlg[0] = Ui.dialog(this, p.name, c, null, null, "Cerrar", null);
    }

    private void unpair(final PeerStore.Peer p, final boolean block) {
        Ui.dialog(this, block ? "¿Bloquear " + p.name + "?" : "¿Desvincular " + p.name + "?",
                Ui.text(this, block ? "Se eliminará el vínculo y se rechazarán sus conexiones hasta que lo desbloquees en Ajustes."
                        : "Habrá que volver a vincularlo para intercambiar archivos.", 14, false, true),
                block ? "Bloquear" : "Desvincular", new Runnable() {
                    @Override public void run() {
                        Rows.bg(new Runnable() {
                            @Override public void run() {
                                WiFiShareNode n = App.node();
                                if (n != null) n.unpair(p.deviceId, block);
                                Bus.post(Bus.DEVICES, null);
                            }
                        });
                    }
                }, "Cancelar", null);
    }

    @Override public void onEvent(String type, Object payload) {
        if (Bus.DEVICES.equals(type) || Bus.NODE.equals(type)) refresh();
        if (Bus.PAIRING.equals(type) && payload instanceof PairingSession && payload == current) updatePair((PairingSession) payload);
    }
}
