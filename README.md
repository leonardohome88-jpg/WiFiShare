# WiFi Share

**Comparte sin límites, sin cables y sin Internet.**

Ecosistema de transferencia de archivos y multimedia entre **Android** y **Windows** por la red Wi-Fi local.
Sin nube, sin servidores externos, sin USB. Las dos aplicaciones hablan el mismo protocolo
([WSP/1](docs/PROTOCOL.md)) y comparten nombre, logotipo, colores y estilo visual (Glassmorphism / Fluent).

| | Android | Windows |
|---|---|---|
| Versiones | Android 5.0 (API 21) → Android 14 (API 34), teléfonos y tablets | Windows 10 1809+ y Windows 11 (x64) |
| Tecnología | Java 8, SDK de Android sin AndroidX (APK de ~350 KB) | C# / .NET 8 / WPF, autocontenido (no hay que instalar .NET) |
| Entregable | `dist/WiFiShare-1.0.0.apk` | `dist/WiFiShare-Setup-1.0.0.exe` |

## Qué hace

* **Enviar y recibir** archivos, varios a la vez y carpetas completas (con su estructura), en ambos sentidos:
  Android↔Windows, Android↔Android, Windows↔Windows, tablet↔PC. Arrastrar y soltar en Windows,
  «Compartir» del sistema en Android, menú contextual «Enviar con WiFi Share» en el Explorador.
* **Motor real**: bloques de 256 KB (64 KB en modo poca memoria), nunca el archivo entero en RAM, progreso,
  MB/s, tiempo restante, cancelar, reintentar, reanudación tras un corte, detección de duplicados,
  verificación SHA-256 y cifrado AES-256-GCM de cada bloque. Los originales nunca se modifican.
* **Conexión**: mismo router con detección automática (UDP 47619), hotspot de Android (LocalOnlyHotspot en
  Android 8+, instrucciones guiadas en 5–7), hotspot de Windows (API oficial de Windows), IP manual.
* **Vinculación**: código QR, código numérico de 6 cifras (SAS) que se confirma en las dos pantallas,
  detección automática, IP manual y contraseña opcional. Los dispositivos vinculados se recuerdan; se
  pueden bloquear.
* **Biblioteca multimedia**: miniaturas, galería con zoom y navegación, reproductor de vídeo por
  **streaming HTTP Range** (adelantar/retroceder sin descargar todo), duración y resolución, pantalla
  completa, guardar el original sin pérdida de calidad. (El streaming viaja sin cifrar dentro de la red local,
  protegido por un token temporal; las transferencias de archivos siempre van cifradas.)
* **Historial** con búsqueda, filtros y orden; estadísticas de volumen y espacio usado.
* **Personalización** idéntica en ambas apps: modo claro/oscuro/automático, 6 temas, imagen de fondo
  propia con desenfoque, transparencia, color de acento y de tarjetas, paleta automática extraída del fondo.

## Estructura del repositorio

```
docs/PROTOCOL.md          Protocolo WSP/1 (API local documentada)
docs/ARCHITECTURE.md      Arquitectura y módulos A–H
docs/INSTALL-ANDROID.md   Instalación y uso en Android
docs/INSTALL-WINDOWS.md   Instalación y uso en Windows
docs/COMPATIBILITY.md     Qué está probado y qué no (sin adornos)
docs/TESTING.md           Pruebas ejecutadas y cómo repetirlas
protocol/test-vectors.json  Vectores criptográficos comunes Java/.NET
android/core              Motor WSP/1 en Java (lo usa la app)
android/app               App Android
android/cli               Nodo Java de línea de comandos (pruebas)
windows/src/WiFiShare.Core     Motor WSP/1 en C#
windows/src/WiFiShare.Desktop  App WPF
windows/src/WiFiShare.Cli      Nodo .NET de línea de comandos (pruebas)
windows/installer/WiFiShare.nsi  Instalador NSIS
tests/interop/run.sh      29 pruebas reales Java ↔ .NET por TCP/UDP
branding/                 Logotipo e iconos comunes
build.sh                  Compila todo y genera dist/
```

## Compilar

```bash
./build.sh
```

Detalles y requisitos en [docs/TESTING.md](docs/TESTING.md). La firma del APK usa
`android/signing/keystore.properties` (no se incluye en el repositorio; sin ella el APK queda sin firmar).
