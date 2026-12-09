# Pruebas

## Cómo repetirlas

```bash
./build.sh                      # compila todo, genera dist/ y ejecuta la batería de interoperabilidad
bash tests/interop/run.sh       # solo la batería Java ↔ .NET
```

Requisitos: JDK 17, Gradle 8, Android SDK 34 (`ANDROID_HOME`), .NET SDK 8 con la carga *WindowsDesktop*
(para compilar la app WPF; las pruebas del motor solo necesitan el SDK normal), NSIS 3 para el instalador.

## Resultados de la última ejecución

**Pruebas unitarias**
* Java (`android/core`, `ProtocolVectorsTest`): vectores de `protocol/test-vectors.json` — correctas.
* .NET (`WiFiShare.Core.Tests`): 3/3 correctas.

**Interoperabilidad (`tests/interop/run.sh`)** — 29 correctas, 0 fallidas. Nodos reales comunicándose por TCP/UDP:

1. Windows → Android: vinculación por QR; vídeo de 150 MB íntegro; 40 imágenes con su carpeta; documentos y comprimidos; archivo vacío (45 archivos, 165 MB).
2. Duplicados: reenviar el mismo vídeo no crea copia.
3. Biblioteca y streaming (Android sirve, Windows reproduce): lista; `206 Partial Content`; bytes del rango idénticos.
4. Android → Windows: vinculación por QR, 43 archivos íntegros, carpetas conservadas, streaming completo íntegro.
5. Contraseña de vinculación: incorrecta rechazada, correcta aceptada.
6. Corte: se mata el proceso receptor a mitad de un archivo de 400 MB → el emisor reconecta, reanuda desde el parcial y el archivo llega íntegro.
7. Cancelación a mitad: emisor marca cancelada; receptor cancela y borra parciales.
8. Windows → Windows y Android → Android.
9. Seguridad: dispositivo no vinculado → 401; firma alterada rechazada; token de streaming inválido rechazado.
10. Descubrimiento UDP entre nodos Java y .NET en el puerto 47619.

**Compilación y análisis**
* Android: `assembleRelease` + `lintRelease` → 0 errores (5 avisos: tráfico HTTP sin TLS —necesario en la red local sin
  certificados; los archivos van cifrados con AES-GCM y el streaming va sin cifrar pero protegido por token HMAC—, uso de `getUsableSpace`, accesibilidad de la vista de zoom, orientación fija del escáner QR,
  `dataExtractionRules` solo aplica a Android 12+ — en versiones anteriores la copia ya está desactivada con `allowBackup=false`).
* Windows: `dotnet build -c Release` → 0 errores, 0 avisos de código.

## Lista de pruebas pendientes en dispositivos reales

Marcar cada casilla solo después de hacerla de verdad.

- [ ] Instalar el APK en Android 5, 6, 8, 10, 11, 13 y 14, en teléfono y tablet
- [ ] Instalar `WiFiShare-Setup-1.0.0.exe` en Windows 10 y Windows 11; desinstalar
- [ ] Mismo router: Android ↔ Windows en ambos sentidos (vídeo > 1 GB, carpeta con subcarpetas, 200+ fotos)
- [ ] Hotspot del teléfono (Android 8+ desde la app; Android 5–7 desde ajustes) con el PC conectado a él
- [ ] Hotspot de Windows con el teléfono conectado a él
- [ ] Android ↔ Android y Windows ↔ Windows en red real
- [ ] Vinculación por QR, por código de 6 cifras, por IP manual y con contraseña
- [ ] Aceptar/rechazar desde la notificación de Android y desde la ventana de Windows
- [ ] Cortar el Wi-Fi a mitad y comprobar la reanudación
- [ ] Biblioteca: miniaturas, visor de imágenes, streaming de vídeo con avance rápido en ambos sentidos
- [ ] Temas claro/oscuro/automático, fondo propio, desenfoque, transparencia y colores en las dos apps
- [ ] Equipo Android con 1–2 GB de RAM en modo poca memoria
