package com.wifishare.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.VideoView;

import com.wifishare.core.WiFiShareNode;
import com.wifishare.core.library.Library;

/**
 * Reproductor: los vídeos de otro dispositivo se reproducen por streaming HTTP con Range (se puede
 * adelantar/retroceder sin descargarlos); los locales se abren directamente. Sin conversión de formato.
 */
public final class VideoPlayerActivity extends Activity {
    private VideoView video;
    private TextView title;
    private ProgressBar spinner;
    private LinearLayout top;
    private Library.Item item;
    private String peer;
    private int resumeAt;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int idx = getIntent().getIntExtra("index", 0);
        if (Media.sessionItems.isEmpty()) { finish(); return; }
        item = Media.sessionItems.get(Math.max(0, Math.min(idx, Media.sessionItems.size() - 1)));
        peer = Media.sessionPeer;
        if (b != null) resumeAt = b.getInt("pos", 0);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        video = new VideoView(this);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        spinner = new ProgressBar(this);
        root.addView(spinner, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        top = Ui.hbox(this);
        top.setPadding(Ui.dp(this, 8), Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 8));
        top.setBackgroundColor(0x66000000);
        top.addView(white(Ui.iconButton(this, R.drawable.ic_chevron_left, "Cerrar", new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        })));
        title = Ui.text(this, item.name, 14, true, false);
        title.setTextColor(0xFFFFFFFF);
        title.setPadding(Ui.dp(this, 10), 0, 0, 0);
        top.addView(title, Ui.weight(1));
        if (peer != null) top.addView(white(Ui.iconButton(this, R.drawable.ic_download, "Guardar original", new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        })));
        else top.addView(white(Ui.iconButton(this, R.drawable.ic_send, "Enviar a un dispositivo", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Uri u = new MediaLibrary(VideoPlayerActivity.this).localUri(item.id);
                if (u != null) startActivity(new Intent(VideoPlayerActivity.this, SendActivity.class).setAction(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, u));
            }
        })));
        top.addView(white(Ui.iconButton(this, R.drawable.ic_fullscreen, "Pantalla completa", new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFullscreen(); }
        })));
        root.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        setContentView(root);

        final MediaController mc = new MediaController(this);
        mc.setAnchorView(video);
        video.setMediaController(mc);
        video.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(MediaPlayer mp) {
                spinner.setVisibility(View.GONE);
                title.setText(item.name + "\n" + Ui.clock(mp.getDuration()) + " · " + mp.getVideoWidth() + "×" + mp.getVideoHeight()
                        + " · " + Ui.size(item.size) + (peer != null ? " · streaming" : ""));
                if (resumeAt > 0) video.seekTo(resumeAt);
                video.start();
                mc.show(3000);
            }
        });
        video.setOnInfoListener(new MediaPlayer.OnInfoListener() {
            @Override public boolean onInfo(MediaPlayer mp, int what, int extra) {
                if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) spinner.setVisibility(View.VISIBLE);
                else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END || what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) spinner.setVisibility(View.GONE);
                return false;
            }
        });
        video.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                spinner.setVisibility(View.GONE);
                Ui.dialog(VideoPlayerActivity.this, "No se puede reproducir",
                        Ui.text(VideoPlayerActivity.this, "El reproductor de Android no admite este formato o la conexión se interrumpió (" + what + "/" + extra + ")."
                                + (peer != null ? " Puedes guardar el original y abrirlo con otra app." : ""), 14, false, true),
                        peer != null ? "Guardar original" : "Abrir con…", new Runnable() {
                            @Override public void run() { if (peer != null) save(); else openExternal(); }
                        }, "Cerrar", null);
                return true;
            }
        });
        video.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { top.setVisibility(top.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE); }
        });
        start();
    }

    private View white(android.widget.ImageView v) {
        v.setColorFilter(0xFFFFFFFF);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(0x33FFFFFF);
        v.setBackground(g);
        return v;
    }

    private void start() {
        if (peer == null) {
            Uri u = new MediaLibrary(this).localUri(item.id);
            if (u == null) { finish(); return; }
            video.setVideoURI(u);
            return;
        }
        Media.pool.execute(new Runnable() {
            @Override public void run() {
                String url = null;
                try { WiFiShareNode n = App.node(); if (n != null) url = n.streamUrl(peer, item.id); } catch (Exception ignored) {}
                final String fu = url;
                Bus.ui(new Runnable() {
                    @Override public void run() {
                        if (isFinishing()) return;
                        if (fu == null) { android.widget.Toast.makeText(VideoPlayerActivity.this, "El dispositivo no está disponible", android.widget.Toast.LENGTH_LONG).show(); finish(); return; }
                        video.setVideoURI(Uri.parse(fu));
                    }
                });
            }
        });
    }

    private void toggleFullscreen() {
        boolean land = getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        setRequestedOrientation(land ? ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(land ? 0 : View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private void openExternal() {
        Uri u = new MediaLibrary(this).localUri(item.id);
        if (u == null) return;
        if ("file".equals(u.getScheme())) { FileShareProvider.open(this, new java.io.File(u.getPath())); return; }
        try { startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
        catch (Exception ignored) {}
    }

    private void save() {
        android.widget.Toast.makeText(this, "Guardando el original en segundo plano…", android.widget.Toast.LENGTH_SHORT).show();
        final Library.Item it = item;
        final String p = peer;
        final android.content.Context app = getApplicationContext();
        Rows.bg(new Runnable() {
            @Override public void run() {
                String msg;
                try { msg = "Vídeo guardado en " + Media.saveToReceived(app, p, it, null).getAbsolutePath(); }
                catch (Exception e) { msg = "No se pudo guardar: " + e.getMessage(); }
                final String m = msg;
                Bus.ui(new Runnable() { @Override public void run() { android.widget.Toast.makeText(app, m, android.widget.Toast.LENGTH_LONG).show(); } });
            }
        });
    }

    @Override protected void onSaveInstanceState(Bundle o) {
        super.onSaveInstanceState(o);
        if (video != null) o.putInt("pos", video.getCurrentPosition());
    }

    @Override protected void onPause() {
        super.onPause();
        if (video != null) { resumeAt = video.getCurrentPosition(); video.pause(); }
    }
}
