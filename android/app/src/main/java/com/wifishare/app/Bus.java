package com.wifishare.app;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CopyOnWriteArrayList;

/** Difusión de eventos del motor a las pantallas abiertas, siempre en el hilo principal. */
public final class Bus {
    public interface Listener { void onEvent(String type, Object payload); }

    public static final String DEVICES = "devices";
    public static final String PAIRING = "pairing";
    public static final String TRANSFER = "transfer";
    public static final String HISTORY = "history";
    public static final String NODE = "node";

    private static final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<Listener>();
    private static final Handler main = new Handler(Looper.getMainLooper());

    private Bus() {}

    public static void register(Listener l) { listeners.addIfAbsent(l); }

    public static void unregister(Listener l) { listeners.remove(l); }

    public static void post(final String type, final Object payload) {
        main.post(new Runnable() {
            @Override public void run() { for (Listener l : listeners) l.onEvent(type, payload); }
        });
    }

    public static void ui(Runnable r) { main.post(r); }
}
