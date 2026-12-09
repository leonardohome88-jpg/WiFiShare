# Protocolo WiFi Share — WSP/1

Especificación del protocolo que comparten **WiFi Share Android** y **WiFi Share Desktop (Windows)**.
Ambas aplicaciones implementan exactamente este documento (Java en `android/core`, C# en
`windows/src/WiFiShare.Core`) y se validan entre sí con la batería de pruebas de `tests/interop`
y los vectores de `protocol/test-vectors.json`.

Todo ocurre dentro de la red local (router, hotspot Android o hotspot Windows). No existe ningún
servidor externo, ni nube, ni dependencia de Internet.

## 1. Transporte y puertos

| Uso | Transporte | Puerto |
|---|---|---|
| API local + transferencias + streaming | HTTP/1.1 sobre TCP | **47620** (si está ocupado: 47621‥47629) |
| Descubrimiento | UDP multicast `239.255.71.71` + broadcast | **47619** |

* Todos los cuerpos JSON van en UTF-8. Errores: `{"error":"<codigo>","message":"<texto>"}`.
* Los datos de los archivos **nunca** se modifican: no se recomprime, no se convierte, no se reduce calidad.
* Las IP privadas son las únicas aceptadas (10/8, 172.16/12, 192.168/16, 169.254/16, loopback);
  el servidor rechaza con `403` las conexiones desde direcciones públicas.

## 2. Identidad del dispositivo

* Cada instalación genera un par de claves **EC P-256** persistente.
* `pubKey` = SubjectPublicKeyInfo DER codificado en Base64 estándar.
* `deviceId` = primeros 16 bytes de `SHA-256(SPKI DER)` en hexadecimal minúscula (32 caracteres).
  Así el identificador no puede falsificarse sin poseer la clave privada.
* `fingerprint` (huella mostrada al usuario y usada en el QR) = primeros 8 bytes de `SHA-256(SPKI)` en hex
  mayúscula agrupados de 4 en 4: `3F2A-91C0-77B1-0E4D`.

## 3. Descubrimiento (UDP 47619)

Datagramas JSON (máx. 1 KB):

```json
{"wsp":1,"t":"hello","id":"<deviceId>","name":"Pixel de Ana","platform":"android","port":47620,"fp":"3F2A-91C0-77B1-0E4D"}
{"wsp":1,"t":"query","id":"<deviceId>","name":"...","platform":"windows","port":47620,"fp":"..."}
```

* `hello`: anuncio. Se envía al arrancar, cada 5 s mientras la app está activa y como respuesta (unicast) a un `query`.
* `query`: petición de anuncio; los receptores responden con `hello` unicast a la IP/puerto de origen.
* Destinos de envío: grupo multicast, `255.255.255.255` y la dirección de broadcast de **cada** interfaz IPv4
  activa (esto cubre router, hotspot Android `192.168.43.x / 192.168.x.x` y hotspot Windows `192.168.137.x`).
* Un dispositivo se considera desaparecido si no se recibe `hello` en 16 s.
* Android adquiere un `WifiManager.MulticastLock` mientras escucha.
* Alternativa sin descubrimiento: conexión manual por IP (`GET /api/v1/info`).

## 4. Endpoints

| Método | Ruta | Autenticación | Descripción |
|---|---|---|---|
| GET | `/api/v1/info` | ninguna | Identidad pública del dispositivo |
| POST | `/api/v1/pair/request` | ninguna | Inicia vinculación |
| POST | `/api/v1/pair/{pairingId}/reveal` | ninguna (id aleatorio) | Revela el nonce comprometido |
| GET | `/api/v1/pair/{pairingId}` | ninguna (id aleatorio) | Estado de la vinculación |
| POST | `/api/v1/pair/{pairingId}/finish` | prueba HMAC | Confirmación final |
| POST | `/api/v1/pair/{pairingId}/cancel` | ninguna (id aleatorio) | Cancela |
| POST | `/api/v1/ping` | firmada | Comprueba vínculo y presencia |
| POST | `/api/v1/unpair` | firmada | El otro extremo olvida el vínculo |
| POST | `/api/v1/transfers` | firmada | Oferta de transferencia |
| GET | `/api/v1/transfers/{tid}` | firmada | Estado + offsets de reanudación |
| PUT | `/api/v1/transfers/{tid}/files/{fid}?offset=N` | firmada | Datos cifrados por bloques |
| POST | `/api/v1/transfers/{tid}/files/{fid}/complete` | firmada | Verificación SHA-256 |
| POST | `/api/v1/transfers/{tid}/cancel` | firmada | Cancela la transferencia |
| GET | `/api/v1/library?kind=all|video|image&offset=0&limit=200` | firmada | Biblioteca multimedia |
| GET | `/api/v1/library/{id}/thumb` | firmada | Miniatura JPEG |
| GET | `/api/v1/stream/{id}?d=&e=&t=` | token HMAC en URL | Archivo original con soporte `Range` |

### 4.1 `GET /api/v1/info`

```json
{"protocol":"wsp/1","deviceId":"…","name":"Escritorio-Oficina","platform":"windows","model":"Windows 11 Pro",
 "appVersion":"1.0.0","port":47620,"pubKey":"MFkwEwYHKoZI…","fingerprint":"3F2A-91C0-77B1-0E4D",
 "requiresPassword":false,"acceptsPairing":true}
```

## 5. Vinculación (emparejamiento autorizado)

Criptografía: ECDH P-256 estático-estático + comparación de código numérico (SAS) con compromiso
de nonce, lo que impide que un atacante intermedio "fuerce" que los códigos coincidan.

Definiciones:

* `Z = SHA-256(x)` donde `x` es la coordenada X (32 bytes) del secreto ECDH.
  (En .NET: `ECDiffieHellman.DeriveKeyFromHash(pub, SHA256)`; en Java: `SHA-256(KeyAgreement("ECDH").generateSecret())`.)
* `HKDF(ikm, salt, info, L)` = HKDF-SHA256 (RFC 5869).
* `idLow`, `idHigh` = los dos `deviceId` ordenados lexicográficamente.
* `masterKey = HKDF(Z, UTF8(idLow + "|" + idHigh), "WS1 master", 32)`
* `authKey  = HKDF(masterKey, ∅, "WS1 auth", 32)`
* `SAS = (uint32_be(HKDF(Z, nonceA ‖ nonceB, "WS1 sas", 4)) mod 1 000 000)` → 6 dígitos con ceros a la izquierda.

Flujo (A = quien inicia, B = quien recibe la solicitud):

1. A → `GET /info` de B. Obtiene `pubKey_B`. Si llegó por QR, A comprueba que la huella coincide con la del QR.
2. A genera `nonceA` (16 bytes aleatorios) y envía `POST /pair/request`:
   ```json
   {"deviceId":"…","name":"…","platform":"android","model":"…","pubKey":"<A>",
    "commit":"<b64 SHA-256(nonceA)>","qrToken":"<opcional>","passwordProof":"<opcional>"}
   ```
   `passwordProof = b64(HMAC-SHA256(SHA-256(UTF8(password)), "WS1-PW\n" + pubKey_A + "\n" + pubKey_B))`
3. B valida `deviceId == id(pubKey)`, que A no esté bloqueado, la contraseña (si B la exige) y el límite
   de 5 solicitudes/minuto. Responde `{"pairingId":"<b64url 16B>","deviceId","name","platform","model","pubKey","nonce":"<b64 nonceB>","status":"pending"}`.
4. A → `POST /pair/{id}/reveal {"nonce":"<b64 nonceA>"}`. B verifica el compromiso. Ambos calculan el SAS.
   * Si `qrToken` coincide con el token de un solo uso mostrado en el QR de B (válido 5 min), B acepta automáticamente.
   * Si no, B muestra **"¿Vincular con <nombre>? Código: 123 456"** y A muestra el mismo código.
5. A consulta `GET /pair/{id}` hasta obtener `{"status":"accepted","proof":"<b64 HMAC(masterKey,"WS1-CONFIRM-B\n"+pairingId)>"}`
   (o `rejected` / `expired`; la solicitud caduca a los 120 s).
6. El usuario de A confirma que el código coincide (o el QR ya lo garantizó). A verifica `proof` y envía
   `POST /pair/{id}/finish {"proof":"<b64 HMAC(masterKey,"WS1-CONFIRM-A\n"+pairingId)>"}`. B lo verifica y
   ambos guardan el vínculo `{deviceId, name, platform, pubKey, masterKey}`.

### Contenido del código QR

```
wifishare://pair?v=1&h=192.168.1.20,192.168.137.1&p=47620&id=<deviceId>&fp=<fingerprint>&tk=<qrToken>&n=<nombre url-encoded>
```

## 6. Peticiones firmadas

Cabeceras de la petición:

| Cabecera | Valor |
|---|---|
| `X-WS-Device` | `deviceId` del emisor |
| `X-WS-Time` | milisegundos Unix (tolerancia ±10 min) |
| `X-WS-Nonce` | 16 bytes aleatorios Base64url (no se aceptan repetidos en 20 min) |
| `X-WS-Signature` | `b64(HMAC-SHA256(authKey, canonical))` |

```
canonical = "WS1-REQ\n" + METHOD + "\n" + pathAndQuery + "\n" + time + "\n" + nonce + "\n" + bodyHash
bodyHash  = hex(SHA-256(cuerpo))   (cuerpo vacío → hash del vacío)
          = "STREAM"               (solo para PUT de datos, protegidos por AES-GCM)
```

Respuestas JSON a peticiones firmadas llevan
`X-WS-Signature = b64(HMAC(authKey, "WS1-RES\n" + nonceDeLaPetición + "\n" + status + "\n" + hex(SHA-256(cuerpo))))`
y el cliente la verifica. Dispositivo no vinculado → `401 not_paired`; bloqueado → `403 blocked`.

## 7. Transferencia de archivos

### 7.1 Oferta — `POST /api/v1/transfers`

```json
{"transferId":"<uuid>","senderName":"Pixel de Ana","totalSize":123456789,
 "files":[{"fileId":"f0","name":"video.mp4","relPath":"Vacaciones/video.mp4","size":104857600,
           "mime":"video/mp4","mtime":1733700000000}]}
```

`relPath` usa `/`, nunca contiene `..`, rutas absolutas ni caracteres de control (el receptor lo valida y
sanea). Respuesta: `{"transferId":"…","status":"pending"|"accepted"|"rejected"}`.
El receptor muestra la notificación con aceptar / rechazar, salvo que el usuario haya activado
"aceptar automáticamente de dispositivos de confianza".

### 7.2 Estado — `GET /api/v1/transfers/{tid}`

```json
{"transferId":"…","status":"pending|accepted|rejected|cancelled|completed",
 "chunkSize":262144,"files":[{"fileId":"f0","offset":52428800,"state":"waiting|partial|verified|duplicate|corrupt"}]}
```

`offset` es el punto de reanudación (siempre múltiplo de `chunkSize`). Los archivos parciales se guardan
como `<hash>.wspart` con `hash = hex(SHA-256(senderId|relPath|size|mtime))`, de modo que una transferencia
interrumpida se reanuda aunque se reinicie la aplicación o se reenvíe la oferta.

### 7.3 Datos — `PUT /api/v1/transfers/{tid}/files/{fid}?offset=N`

Cabeceras extra: `X-WS-Salt` (16 bytes b64url aleatorios por subida), `X-WS-Chunk` (tamaño de bloque, 16 KiB–4 MiB).
Cuerpo: secuencia de tramas

```
[u32 BE  L = longitud del texto cifrado incluido el tag (0 = fin de archivo)] [L bytes]
fileKey = HKDF(masterKey, salt, "WS1 file|" + transferId + "|" + fileId, 32)
bloque i (i = offset/chunkSize, offset/chunkSize + 1, …)
nonce   = 00 00 00 00 ‖ u64_be(i)       (12 bytes)
AAD     = UTF8(transferId + "|" + fileId + "|" + i)
trama   = AES-256-GCM(fileKey, nonce, AAD, bloque)   (tag de 16 bytes al final)
```

Todos los bloques tienen `chunkSize` bytes salvo el último. El receptor descifra y escribe por bloques
(nunca carga el archivo completo en memoria), y calcula SHA-256 incrementalmente. Si la conexión se corta
antes de la trama `0`, los bloques ya verificados se conservan para reanudar.
Respuesta: `{"fileId":"f0","received":N,"state":"partial"|"uploaded"}`. Receptor ocupado → `503 busy`
(el emisor reintenta). Transferencia cancelada por el receptor → `410 cancelled`.

### 7.4 Verificación — `POST …/files/{fid}/complete {"sha256":"<hex>"}`

El emisor calcula SHA-256 mientras lee el original (en la reanudación vuelve a leer localmente el prefijo).
El receptor compara tamaño y hash:

* coincide → se mueve a la carpeta de destino → `{"state":"verified","savedAs":"Videos/video.mp4"}`
* ya existía un archivo idéntico (mismo nombre, tamaño y SHA-256) → se descarta la copia → `"duplicate"`
* existe uno distinto con el mismo nombre → se guarda como `video (1).mp4`
* no coincide → se borra el parcial → `"corrupt"` (el emisor reintenta desde 0 una vez).

### 7.5 Cancelación — `POST /api/v1/transfers/{tid}/cancel`

Cualquiera de los dos extremos puede cancelar. Los parciales de una transferencia cancelada se eliminan.

## 8. Biblioteca multimedia y streaming

`GET /api/v1/library` →

```json
{"total":2,"items":[{"id":"v1842","name":"clip.mp4","kind":"video","mime":"video/mp4","size":73400320,
 "mtime":1733700000000,"duration":61234,"width":1920,"height":1080}]}
```

`GET /api/v1/library/{id}/thumb` → `image/jpeg` (miniatura generada por el sistema; el original no se toca).

`GET /api/v1/stream/{id}?d=<deviceId>&e=<expiraMs>&t=<b64url(HMAC(authKey,"WS1-STREAM\n"+id+"\n"+e))>`

URL de capacidad para reproductores nativos (MediaPlayer/MediaElement) que no pueden firmar cabeceras.
Soporta `Range: bytes=a-b` → `206 Partial Content`, `Accept-Ranges: bytes`, `HEAD`. Sirve los **bytes
originales**: se puede adelantar/retroceder sin descargar todo el archivo. Validez máxima 12 h.
Nota de seguridad: el contenido en streaming viaja sin cifrar (los reproductores del sistema no admiten
el cifrado por tramas); el acceso sigue estando restringido a dispositivos vinculados por el token HMAC.
Las transferencias de archivos siempre van cifradas.

## 9. Límites y robustez

* Bloque por defecto 256 KiB (64 KiB en el modo "equipo con poca RAM").
* Transferencias simultáneas configurables (1–4; por defecto 2). El receptor limita las subidas
  concurrentes y responde `503` cuando se supera.
* Timeouts de socket: 30 s de inactividad. Reintentos automáticos del emisor: 5 con espera exponencial
  (1, 2, 4, 8, 16 s), reanudando desde el offset que informa el receptor.
* Cabeceras HTTP máx. 16 KB; JSON máx. 4 MB (ofertas de carpetas muy grandes).
