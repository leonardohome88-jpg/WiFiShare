package com.wifishare.core;

/** Registro desacoplado de la plataforma (android.util.Log en Android, consola en JVM). */
public final class Log {
    public interface Sink { void log(char level, String tag, String msg); }

    private static volatile Sink sink = new Sink() {
        @Override public void log(char level, String tag, String msg) {
            System.err.println(level + "/" + tag + ": " + msg);
        }
    };
    public static volatile boolean debug = false;

    private Log() {}

    public static void setSink(Sink s) { sink = s; }

    public static void d(String tag, String msg) { if (debug) sink.log('D', tag, msg); }
    public static void i(String tag, String msg) { sink.log('I', tag, msg); }
    public static void w(String tag, String msg) { sink.log('W', tag, msg); }
    public static void e(String tag, String msg, Throwable t) { sink.log('E', tag, msg + (t == null ? "" : ": " + t)); }
}
