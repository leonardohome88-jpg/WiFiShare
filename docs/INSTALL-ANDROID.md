# WiFi Share para Android — instalación y uso

**Archivo:** `dist/WiFiShare-1.0.0.apk` (≈350 KB, firmado). Requiere Android 5.0 o posterior.

## Instalar
1. Copia el APK al teléfono o tablet (por ejemplo, desde WiFi Share Desktop con «Enviar», o con un cable una sola vez).
2. Ábrelo desde «Archivos/Descargas». Si Android lo pide, permite **instalar apps de origen desconocido** para esa aplicación
   (Android 8+: Ajustes › Apps › *app con la que lo abriste* › Instalar apps desconocidas; Android 5–7: Ajustes › Seguridad › Orígenes desconocidos).
3. Abre **WiFi Share**. La primera vez pedirá:
   * **Notificaciones** (Android 13+): para avisarte de archivos entrantes y mostrar el progreso.
   * **Almacenamiento** (Android 6–10): para guardar en `Descargas/WiFiShare`. Si lo rechazas se guardan en la carpeta privada de la app.
   * **Cámara**: solo cuando escaneas un QR.
   * **Fotos y vídeos** (al abrir la Biblioteca): para mostrar y compartir tu galería con tus otros dispositivos.
   * **Dispositivos Wi-Fi cercanos / Ubicación**: solo para crear el hotspot (Android exige este permiso para esa función).

## Conectar
* **Mismo Wi-Fi**: los dispositivos aparecen solos en «Dispositivos disponibles». Toca uno para vincularlo y comprueba que
  **el código de 6 cifras coincide** en las dos pantallas.
* **Código QR**: en Windows abre *Dispositivos*; en el teléfono *Conectar con Windows › Escanear QR*. Se vincula sin escribir nada.
* **IP manual**: *Conectar con Windows › Introducir IP* (por ejemplo `192.168.1.20` o `192.168.1.20:47620`).
* **Sin router — hotspot del teléfono**: *Crear Hotspot*.
  * Android 8+: la app crea una red local temporal; Android elige el nombre y la contraseña (las APIs públicas no
    permiten cambiarlos). La app los muestra junto con un QR para unirse desde el PC u otro móvil.
  * Android 5–7, o si el sistema lo impide: la app abre los ajustes de **Zona Wi-Fi/Anclaje** del sistema, donde sí puedes
    poner nombre y contraseña, y te indica los pasos.
* **Sin router — hotspot del PC**: actívalo en WiFi Share Desktop (*Hotspot*) y escanea su QR con la cámara del teléfono.

## Usar
* **Enviar archivos**: elige archivos, fotos/vídeos o una carpeta completa, y el dispositivo destino. También desde el botón
  **Compartir** de cualquier app (Galería, Archivos…).
* **Recibir**: deja la app abierta o en segundo plano (hay un servicio con notificación permanente mientras está activa).
  Si no tienes activada la aceptación automática, aparece una ventana para aceptar o rechazar.
* **Transferencias**: progreso, velocidad y tiempo restante; cancelar y reintentar. *Historial* con búsqueda, filtros y orden.
* **Biblioteca**: ver los vídeos e imágenes de otro dispositivo vinculado; los vídeos se reproducen por streaming y se pueden
  guardar en calidad original.
* **Ajustes**: nombre, tema (claro/oscuro/automático, temas, fondo propio, desenfoque, transparencia, colores),
  seguridad (contraseña, bloqueos), carpeta y organización de recibidos, modo poca memoria y transferencias simultáneas.

## Desinstalar
Mantén pulsado el icono › Desinstalar. Los archivos recibidos en `Descargas/WiFiShare` se conservan.
