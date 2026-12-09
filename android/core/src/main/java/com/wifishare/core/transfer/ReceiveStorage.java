package com.wifishare.core.transfer;

import java.io.File;

/** Dónde y cómo guarda la plataforma los archivos recibidos. */
public interface ReceiveStorage {
    /** Carpeta de archivos parciales (.wspart); debe estar en el mismo volumen que el destino. */
    File partialDir();

    /**
     * Carpeta final para un archivo. {@code relDirs} son las carpetas saneadas de relPath
     * (vacío si es un archivo suelto). La plataforma decide si organiza por categoría.
     */
    File destinationDir(String[] relDirs, String name, String mime, String senderName);

    /** Notificación de archivo guardado (Android: indexar en la galería con MediaScanner). */
    void onSaved(File file, String mime);
}
