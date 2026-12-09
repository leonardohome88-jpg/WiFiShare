# Compatibilidad — qué está probado y qué no

Regla de este documento: **una función solo figura como «probada» si se ejecutó de verdad**. Todo lo demás
figura como «compilado, sin probar en dispositivo», aunque el código esté terminado.

El desarrollo se hizo en un entorno Linux en la nube **sin emulador Android (sin aceleración KVM), sin
teléfonos físicos y sin Windows**. Por eso las interfaces gráficas no se han podido ejecutar todavía.

## 1. Protocolo y motor de transferencia — PROBADO

Probado con nodos reales (motor Java de la app Android ↔ motor .NET de la app Windows) comunicándose por
TCP/UDP en la misma máquina (`tests/interop/run.sh`, 29/29 correctas, ver [TESTING.md](TESTING.md)):

| Función | Android→Windows | Windows→Android | Android↔Android | Windows↔Windows |
|---|:-:|:-:|:-:|:-:|
| Descubrimiento UDP | ✔ | ✔ | — | — |
| Vinculación QR / contraseña | ✔ | ✔ | — | — |
| Envío de archivos grandes (150–400 MB) y carpetas | ✔ | ✔ | ✔ | ✔ |
| SHA-256 íntegro tras la transferencia | ✔ | ✔ | ✔ | ✔ |
| Duplicados | — | ✔ | — | — |
| Reanudación tras matar el receptor | — | ✔ | — | — |
| Cancelación con limpieza de parciales | ✔ | ✔ | — | — |
| Streaming HTTP Range (206, bytes idénticos) | ✔ | ✔ | — | — |
| Rechazo de no vinculados, firmas alteradas y tokens falsos | ✔ | ✔ | — | — |

«—» = esa combinación concreta no tiene una prueba propia (el código es el mismo motor en ambos extremos).
Vinculación con código SAS de 6 cifras: cubierta por los vectores de prueba criptográficos comunes, no por
una prueba de extremo a extremo con confirmación manual.

## 2. App Android — COMPILADA, SIN PROBAR EN DISPOSITIVO

* Compila con `minSdk 21` / `targetSdk 34`; Android Lint (que comprueba el uso de APIs por nivel, `NewApi`)
  termina con **0 errores**. Todas las APIs posteriores a Android 5.0 están protegidas por comprobaciones de versión.
* APK firmado y verificado con `apksigner`.
* **No probado en ninguna versión de Android real ni emulada.** Pendiente de probar como mínimo en:

| Versión | Motivo para probarla |
|---|---|
| Android 5.0/5.1 (API 21–22) | mínimo soportado; sin permisos en tiempo de ejecución; hotspot solo vía ajustes |
| Android 6–7 (API 23–25) | permiso de almacenamiento en ejecución |
| Android 8–9 (API 26–28) | LocalOnlyHotspot, canales de notificación |
| Android 10 (API 29) | almacenamiento con legacy storage |
| Android 11–12 (API 30–32) | almacenamiento con ámbito, hotspot con SoftApConfiguration |
| Android 13 (API 33) | permisos NEARBY_WIFI_DEVICES, POST_NOTIFICATIONS, READ_MEDIA_* |
| Android 14 (API 34) | tipo de servicio en primer plano, acceso parcial a fotos |
| Tablet | diseño adaptable (rejillas de 2–4 columnas) |
| Equipo de poca RAM (≤2 GB) | modo poca memoria, miniaturas reducidas |

Limitaciones conocidas por diseño (APIs públicas de Android):
* El hotspot creado por la app (Android 8+) tiene nombre y contraseña elegidos por Android; no se pueden fijar sin APIs ocultas, que no se usan.
* En Android 5–7 la app no puede activar el hotspot: abre los ajustes del sistema y muestra instrucciones.
* La reproducción de vídeo usa los códecs del dispositivo (VideoView). Formatos que el teléfono no soporte no se reproducen, pero se pueden guardar sin pérdida.

## 3. App Windows — COMPILADA, SIN EJECUTAR EN WINDOWS

* Compila sin errores ni avisos de código con el SDK oficial de .NET 8 (`net8.0-windows10.0.19041.0`, mínimo Windows 10 1809).
* Publicada autocontenida para x64; instalador NSIS generado.
* El motor (`WiFiShare.Core`) es exactamente el que pasó las 29 pruebas de interoperabilidad.
* **No ejecutada en Windows 10 ni 11.** Pendiente de probar: interfaz, Mica (Windows 11 22H2+), bandeja y notificaciones,
  hotspot de Windows, Firewall, instalador/desinstalador, menú contextual, arrastrar y soltar, reproductor (códecs de Media Foundation).
* No hay versión ARM64 ni de 32 bits.

Limitaciones conocidas:
* El *Punto de acceso móvil* de Windows solo se puede activar si el PC tiene una conexión de red (lo exige Windows) y el adaptador lo admite.
* El instalador no está firmado con certificado de código: SmartScreen avisará la primera vez.

## 4. Redes

* Funciona dentro de la red local; **no usa Internet en ningún momento**.
* Redes con aislamiento de clientes (Wi-Fi de invitados, hoteles, algunas redes públicas) impiden que los dispositivos
  se vean entre sí: usar el hotspot del teléfono o del PC.
* Solo IPv4 privada (10/8, 172.16/12, 192.168/16, 169.254/16).
