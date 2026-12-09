#!/usr/bin/env bash
# Pruebas de interoperabilidad WSP/1 entre el motor Java (el que usa la app Android)
# y el motor .NET (el que usa WiFi Share Desktop). Se ejecutan nodos reales que se
# comunican por TCP/UDP en la máquina local. Uso: tests/interop/run.sh
set -u
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
WORK="${WORK:-$(mktemp -d)}"
JAVA_CLI="$ROOT/android/cli/build/install/wifishare-cli/bin/wifishare-cli"
NET_CLI="dotnet $ROOT/windows/src/WiFiShare.Cli/bin/Release/net8.0/wifishare-cli.dll"
PASS=0; FAIL=0; PIDS=()
cleanup() { for p in "${PIDS[@]:-}"; do kill "$p" 2>/dev/null; done; }
trap cleanup EXIT

ok()   { echo "  ✔ $1"; PASS=$((PASS+1)); }
bad()  { echo "  ✘ $1"; FAIL=$((FAIL+1)); }
check(){ if eval "$2"; then ok "$1"; else bad "$1"; fi; }
same() { [ "$(sha256sum < "$1" | cut -c1-64)" = "$(sha256sum < "$2" | cut -c1-64)" ]; }
waitfor() { for _ in $(seq 1 100); do grep -q "$2" "$1" 2>/dev/null && return 0; sleep 0.2; done; return 1; }

echo "== Compilando"
(cd "$ROOT/android" && gradle -q -c settings-jvm.gradle :cli:installDist :core:test) || { echo "fallo Java"; exit 1; }
(cd "$ROOT/windows" && dotnet build src/WiFiShare.Cli -c Release -v q -nologo >/dev/null) || { echo "fallo .NET"; exit 1; }

cd "$WORK"
mkdir -p src/Fotos/2024 src/Docs
echo "== Preparando datos en $WORK"
head -c 157286400 /dev/urandom > src/video_grande.mp4          # 150 MB
for i in $(seq 1 40); do head -c $((20000 + i * 3000)) /dev/urandom > "src/Fotos/2024/IMG_$i.jpg"; done
printf 'Informe trimestral\n' > src/Docs/informe.pdf
head -c 2000000 /dev/urandom > src/Docs/datos.xlsx
head -c 3000000 /dev/urandom > src/archivo.zip
: > src/vacio.txt
head -c 400000000 /dev/urandom > big_resume.bin                # 400 MB para la prueba de corte

start_java() { $JAVA_CLI serve --data "$1" --name "$2" --recv "$1/recv" --port "$3" --udp "$4" ${5:-} > "$1.log" 2>&1 & PIDS+=($!); LAST=$!; waitfor "$1.log" READY; }
start_net()  { $NET_CLI serve --data "$1" --name "$2" --recv "$1/recv" --port "$3" --udp "$4" ${5:-} > "$1.log" 2>&1 & PIDS+=($!); LAST=$!; waitfor "$1.log" READY; }

echo "== 1. Windows (.NET) → Android (Java): vinculación por código numérico + envío"
start_java JS "Pixel (Java)" 47620 47619 "--accept-pairing --auto-accept --share src"; JS_PID=$LAST
$NET_CLI pair 127.0.0.1 --peer-port 47620 --data NC --port 47640 --udp 47641 > pair1.log 2>&1
check "vinculación SAS .NET→Java" "grep -q '^PAIRED' pair1.log"
check "ambos muestran el mismo código" "[ \"\$(grep -o 'sas=[0-9]*' pair1.log | tail -1)\" = \"\$(grep -o 'sas=[0-9]*' JS.log | tail -1)\" ]"
$NET_CLI send first src/video_grande.mp4 src/Fotos src/Docs src/archivo.zip src/vacio.txt --data NC --port 47640 --udp 47641 > send1.log 2>&1
check "transferencia completada" "grep -q 'RESULT Completed' send1.log"
check "video 150 MB íntegro" "same src/video_grande.mp4 JS/recv/video_grande.mp4"
check "40 imágenes con su carpeta" "[ \$(ls JS/recv/Fotos/2024 | wc -l) -eq 40 ] && same src/Fotos/2024/IMG_40.jpg JS/recv/Fotos/2024/IMG_40.jpg"
check "documentos y comprimidos" "same src/Docs/datos.xlsx JS/recv/Docs/datos.xlsx && same src/archivo.zip JS/recv/archivo.zip"
check "archivo vacío" "[ -f JS/recv/vacio.txt ] && [ ! -s JS/recv/vacio.txt ]"
echo "     $(grep RESULT send1.log)"

echo "== 2. Duplicados: reenviar el mismo video no crea copia"
$NET_CLI send first src/video_grande.mp4 --data NC --port 47640 --udp 47641 > send2.log 2>&1
check "detectado como duplicado" "grep -q 'Duplicate video_grande.mp4' send2.log && [ ! -f 'JS/recv/video_grande (1).mp4' ]"

echo "== 3. Biblioteca multimedia y streaming HTTP Range (Android sirve, Windows reproduce)"
$NET_CLI library first --data NC --port 47640 --udp 47641 > lib.log 2>&1
check "lista de videos e imágenes" "grep -q 'video_grande.mp4' lib.log && grep -c 'image' lib.log | grep -q 40"
VID=$(grep video_grande lib.log | cut -f1)
$NET_CLI fetch first "$VID" part.bin --range 100000000-100999999 --data NC --port 47640 --udp 47641 > fetch.log 2>&1
check "206 Partial Content con el rango pedido" "grep -q 'STATUS 206 bytes 100000000-100999999/157286400' fetch.log"
check "bytes del rango idénticos al original" "[ \"\$(dd if=src/video_grande.mp4 bs=1000000 skip=100 count=1 2>/dev/null | sha256sum | cut -c1-64)\" = \"\$(sha256sum < part.bin | cut -c1-64)\" ]"

echo "== 4. Android (Java) → Windows (.NET): vinculación por QR + envío"
start_net NS "PC-Oficina (.NET)" 47650 47651 "--accept-pairing --auto-accept --share src --print-qr"; NS_PID=$LAST
QR=$(grep '^QR ' NS.log | cut -d' ' -f2-)
$JAVA_CLI pair x --qr "$QR" --data JC --port 47660 --udp 47661 > pair2.log 2>&1
check "vinculación por QR sin confirmación manual" "grep -q '^PAIRED' pair2.log && ! grep -q 'PAIRING Pending' NS.log"
$JAVA_CLI send first src/video_grande.mp4 src/Fotos src/Docs --data JC --port 47660 --udp 47661 > send4.log 2>&1
check "transferencia completada" "grep -q 'RESULT COMPLETED' send4.log"
check "video íntegro en Windows" "same src/video_grande.mp4 NS/recv/video_grande.mp4"
check "carpetas conservadas" "same src/Fotos/2024/IMG_7.jpg NS/recv/Fotos/2024/IMG_7.jpg"
echo "     $(grep RESULT send4.log)"
$JAVA_CLI library first --data JC --port 47660 --udp 47661 --kind video > lib2.log 2>&1
VID2=$(grep video_grande lib2.log | cut -f1)
$JAVA_CLI fetch first "$VID2" whole.mp4 --data JC --port 47660 --udp 47661 > fetch2.log 2>&1
check "streaming completo .NET→Java íntegro" "same src/video_grande.mp4 whole.mp4"

echo "== 5. Contraseña de vinculación"
start_net NP "PC-Protegido" 47670 47671 "--accept-pairing --password s3creta"
$JAVA_CLI pair 127.0.0.1 --peer-port 47670 --data JP1 --port 47680 --udp 47681 --peer-password mala > pw1.log 2>&1
check "contraseña incorrecta rechazada" "grep -q 'FAILED' pw1.log"
$JAVA_CLI pair 127.0.0.1 --peer-port 47670 --data JP2 --port 47682 --udp 47683 --peer-password s3creta > pw2.log 2>&1
check "contraseña correcta aceptada" "grep -q '^PAIRED' pw2.log"

echo "== 6. Transferencia interrumpida (se mata el receptor a mitad) y reanudación"
$NET_CLI send first big_resume.bin --data NC --port 47640 --udp 47641 > send6.log 2>&1 &
SPID=$!
for _ in $(seq 1 100); do [ -n "$(find JS/recv/.wifishare-partial -name '*.wspart' -size +40M 2>/dev/null)" ] && break; sleep 0.1; done
kill -9 "$JS_PID"; sleep 3
start_java JS "Pixel (Java)" 47620 47619 "--accept-pairing --auto-accept --share src"; JS_PID=$LAST
wait $SPID
check "el emisor reconecta y completa" "grep -q 'RESULT Completed' send6.log"
check "se reanudó desde el parcial (no desde 0)" "grep -q 'reanudando big_resume.bin desde el byte' JS.log"
check "archivo de 400 MB íntegro tras el corte" "same big_resume.bin JS/recv/big_resume.bin"

echo "== 7. Cancelación a mitad de transferencia"
head -c 300000000 /dev/urandom > cancel.bin
$JAVA_CLI cancel-test first cancel.bin --data JC --port 47660 --udp 47661 > cancel.log 2>&1
sleep 1
check "emisor marca cancelada" "grep -q 'RESULT CANCELLED' cancel.log"
check "receptor cancela y borra parciales" "grep -q 'FINISHED .* Cancelled' NS.log && [ ! -f NS/recv/cancel.bin ] && [ -z \"\$(ls NS/recv/.wifishare-partial 2>/dev/null)\" ]"

echo "== 8. Windows → Windows y Android → Android"
start_net NS2 "PC-2" 47690 47691 "--accept-pairing --auto-accept"
$NET_CLI pair 127.0.0.1 --peer-port 47690 --data NC2 --port 47700 --udp 47701 > p8.log 2>&1
$NET_CLI send first src/Docs src/archivo.zip --data NC2 --port 47700 --udp 47701 > s8.log 2>&1
check ".NET → .NET" "grep -q 'RESULT Completed' s8.log && same src/archivo.zip NS2/recv/archivo.zip"
start_java JS2 "Tablet" 47710 47711 "--accept-pairing --auto-accept"
$JAVA_CLI pair 127.0.0.1 --peer-port 47710 --data JC2 --port 47720 --udp 47721 > p9.log 2>&1
$JAVA_CLI send first src/Fotos --data JC2 --port 47720 --udp 47721 > s9.log 2>&1
check "Java → Java" "grep -q 'RESULT COMPLETED' s9.log && same src/Fotos/2024/IMG_1.jpg JS2/recv/Fotos/2024/IMG_1.jpg"

echo "== 9. Seguridad"
check "dispositivo no vinculado recibe 401" "curl -s -o /dev/null -w '%{http_code}' -X POST http://127.0.0.1:47620/api/v1/transfers -d '{}' | grep -q 401"
check "firma alterada rechazada" "[ \"\$(curl -s -X POST http://127.0.0.1:47650/api/v1/ping -H 'X-WS-Device: 0123456789abcdef0123456789abcdef' -H 'X-WS-Time: 1' -H 'X-WS-Nonce: x' -H 'X-WS-Signature: AAAA' | grep -o not_paired)\" = not_paired ]"
check "token de streaming inválido rechazado" "curl -s -o /dev/null -w '%{http_code}' \"http://127.0.0.1:47620/api/v1/stream/$VID?d=x&e=1&t=x\" | grep -q 401"

echo "== 10. Descubrimiento UDP (mismo puerto 47619, nodos Java y .NET)"
$NET_CLI discover --seconds 7 --data ND --port 47730 --udp 47619 > disc.log 2>&1
check ".NET descubre el nodo Java" "grep -q 'Pixel (Java)' disc.log"

echo
echo "Resultado: $PASS correctas, $FAIL fallidas  (datos en $WORK)"
[ "$FAIL" -eq 0 ]
