# Arquitectura de WiFi Share

Dos aplicaciones nativas (Android en Java, Windows en C#) construidas sobre **dos implementaciones
del mismo motor** (`android/core` y `windows/src/WiFiShare.Core`) que siguen línea a línea
[PROTOCOL.md](PROTOCOL.md). Que sean compatibles no es una suposición: `tests/interop/run.sh` levanta
nodos Java y .NET reales que se descubren, vinculan, transfieren y hacen streaming entre sí, y
`protocol/test-vectors.json` fija los resultados criptográficos que ambas deben producir.

```
 ┌──────────── App Android ───────────┐        ┌──────────── App Windows (WPF) ─────────┐
 │ Activities (UI Glassmorphism)       │        │ MainWindow + páginas (UI Fluent/Mica)   │
 │ NodeService (servicio en primer pl.)│        │ AppHost (ciclo de vida, bandeja)        │
 │ AndroidStorage · MediaLibrary       │        │ WinStorage · WinLibrary · Shell (WinRT)  │
 │ HistoryDb (SQLite) · Prefs          │        │ HistoryStore · Settings (DPAPI)          │
 ├─────────── android/core (Java) ─────┤  WSP/1 ├────────── WiFiShare.Core (C#) ──────────┤
 │ discovery · http · pairing ·        │◄──────►│ Discovery · Http · Pairing ·             │
 │ transfer · library · Crypto         │ TCP/UDP│ Transfer · Library · WsCrypto            │
 └─────────────────────────────────────┘        └─────────────────────────────────────────┘
```

## Módulos

### A · Descubrimiento y red
* UDP 47619, multicast `239.255.71.71` + broadcast por cada interfaz IPv4 privada; respuesta `hello` a cada `query`.
* Android: `MulticastLock` mientras el servicio está activo. `NetInfo` detecta Wi-Fi, hotspot propio
  (interfaces `ap*`, `swlan*`, `softap*`, `192.168.43.1`…) y lista las IP.
* Windows: `DiscoveryService.LocalAddresses()` enumera adaptadores activos; el instalador abre el firewall
  solo para redes privadas/dominio.
* Si UDP está bloqueado (redes de invitados con aislamiento de clientes), queda la IP manual y el QR.

### B · Servidor HTTP local y API
* Servidor HTTP/1.1 propio y mínimo en ambos motores (sin dependencias), puerto 47620 (47621‥29 si ocupado).
* Rechaza cualquier origen que no sea una dirección privada/local (`403`).
* Endpoints documentados en PROTOCOL.md §4: info, pairing, transfers, files, library, stream, ping.

### C · Identidad, vinculación y seguridad
* Clave EC P-256 por instalación → `deviceId` y huella derivados de la clave pública.
* Vinculación ECDH + HKDF; código SAS de 6 cifras con compromiso previo (evita MITM) o token QR de un
  solo uso (5 min); contraseña opcional verificada con HMAC (nunca viaja en claro).
* Cada petición posterior va firmada (HMAC-SHA256 con clave derivada, marca de tiempo y nonce).
* Almacenamiento: Android en `SharedPreferences` privadas del paquete (excluidas de copias en la nube);
  Windows cifrado con DPAPI de la cuenta del usuario.
* Bloqueo de dispositivos, confirmación de recepción, historial de conexiones.

### D · Motor de transferencias
* Oferta → aceptación (manual o automática) → `PUT` por bloques cifrados AES-256-GCM → `complete` con SHA-256.
* Lectura/escritura en streaming, búfer fijo; nunca se carga un archivo completo en memoria.
* Archivos parciales `.wspart` + `offset` para reanudar tras un corte; reintentos con espera creciente.
* Detección de duplicados (mismo nombre, tamaño y hash → no se vuelve a copiar).
* Concurrencia configurable (1–4 archivos simultáneos), cancelación en ambos extremos con limpieza de parciales.

### E · Almacenamiento y organización
* Carpeta de recepción configurable; organización opcional por tipo (Vídeos, Imágenes, Música, Documentos,
  Comprimidos, Aplicaciones, Otros) o conservando la estructura de carpetas enviada.
* Android: `Download/WiFiShare`, registro en MediaStore para que aparezcan en la galería;
  `FileShareProvider` propio para abrir/compartir sin `file://`.
* Windows: `Descargas\WiFiShare`; nombres seguros para NTFS, rutas largas habilitadas.

### F · Biblioteca multimedia y streaming
* Android: MediaStore (vídeos e imágenes del dispositivo) o, sin permiso, la carpeta de recibidos.
* Windows: carpetas configurables (Vídeos, Imágenes, recibidos) con miniaturas y metadatos del Shell de Windows.
* `GET /stream/{id}?t=<token>` con soporte `Range` (206 Partial Content) → reproducción y avance
  inmediato sin descargar el archivo. Descargas byte a byte: calidad idéntica al original.

### G · Interfaz y tema compartido
* Android: vistas construidas en código (`Ui`, `Rows`), `ThemeEngine` con desenfoque (`StackBlur`).
* Windows: WPF en código (`Kit`, `Styles.xaml`), Mica en Windows 11 22H2+ (DWM) y fondo desenfocado en el resto.
* Los mismos 6 temas, acentos, colores de tarjeta, fórmula de transparencia y algoritmo de paleta automática
  (12 tonos × 3 luminosidades) en las dos apps.

### H · Integración con el sistema
* Android: servicio en primer plano `connectedDevice`, notificaciones con acciones aceptar/rechazar,
  hoja «Compartir», `LocalOnlyHotspot` (8+), escáner QR (ZXing embebido), arranque bajo demanda.
* Windows: icono de bandeja, notificaciones, instancia única (mutex + tubería con nombre), hotspot con
  `NetworkOperatorTetheringManager`, inicio con Windows, protocolo `wifishare://`, menú contextual
  del Explorador, instalador/desinstalador NSIS.
