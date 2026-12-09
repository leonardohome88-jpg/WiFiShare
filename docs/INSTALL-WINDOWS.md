# WiFi Share Desktop — instalación y uso

**Archivo:** `dist/WiFiShare-Setup-1.0.0.exe` (≈52 MB). Windows 10 (1809 o posterior) u 11, 64 bits.
Incluye su propio runtime de .NET: no hay que instalar nada más.

## Instalar
1. Ejecuta `WiFiShare-Setup-1.0.0.exe`. El instalador no está firmado con un certificado comercial, así que
   **SmartScreen** puede mostrar «Windows protegió su PC»: pulsa *Más información › Ejecutar de todas formas*.
2. Acepta el aviso de administrador (UAC): se necesita para instalar en *Archivos de programa* y crear las reglas del Firewall.
3. Elige carpeta y componentes:
   * WiFi Share (obligatorio) — aplicación, menú Inicio, reglas de Firewall **solo para redes privadas y de dominio**.
   * Acceso directo en el escritorio.
   * «Enviar con WiFi Share» en el menú contextual del Explorador.
   * Enlaces `wifishare://` (vinculación desde un enlace).
4. Al terminar se abre la **guía de configuración inicial**: nombre del equipo, carpeta de recepción y comprobación del Firewall.

> **Importante:** Windows debe considerar tu Wi-Fi como **red privada** (Configuración › Red e Internet › Wi-Fi › *tu red* ›
> Tipo de perfil de red › Privada). En redes públicas el Firewall bloquea WiFi Share, como debe ser.

## Usar
* **Inicio**: estado, IP, accesos rápidos, dispositivos disponibles y transferencias activas.
* **Enviar**: arrastra archivos o carpetas a la ventana (o usa *Elegir archivos / Elegir carpeta*), elige el dispositivo y pulsa *Enviar*.
* **Dispositivos**: QR y huella de este PC, dispositivos encontrados, vinculados y bloqueados; vincular por IP o enlace;
  renombrar, comprobar conexión, desvincular, bloquear.
* **Transferencias / Historial**: progreso, MB/s, tiempo restante, cancelar, reintentar; búsqueda, filtros, orden,
  totales, espacio usado y borrado de registros.
* **Biblioteca**: vídeos e imágenes de este PC o de un dispositivo vinculado; visor con zoom (rueda, doble clic) y
  navegación (← →); reproductor con streaming, avance/retroceso, volumen y pantalla completa (F11 / doble clic).
* **Hotspot**: activa el *Punto de acceso móvil* de Windows, cambia nombre y contraseña y muestra un QR para que el
  teléfono se una. Windows exige que el PC tenga alguna conexión de red activa para permitirlo; si no es posible,
  la página explica el motivo y abre la Configuración de Windows.
* **Ajustes**: apariencia (Mica en Windows 11, fondo propio, desenfoque, transparencia, acento, color de tarjetas, paleta
  automática), seguridad, carpetas, inicio con Windows y bandeja.
* Al cerrar la ventana la app sigue en la **bandeja del sistema** para recibir (desactivable en Ajustes).

Datos de la app: `%APPDATA%\WiFiShare` (identidad y vínculos cifrados con DPAPI, ajustes, historial, registro).
Archivos recibidos: `Descargas\WiFiShare` (configurable).

## Desinstalar
*Configuración › Aplicaciones › WiFi Share › Desinstalar* (o *Inicio › WiFi Share › Desinstalar WiFi Share*).
Se eliminan la app, accesos directos, reglas de Firewall, menú contextual, protocolo e inicio automático.
Opcionalmente también los ajustes y vínculos. **Los archivos recibidos nunca se borran.**
