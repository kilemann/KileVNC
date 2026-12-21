#!/bin/bash
# Krever: kotlinc, tigervnc-standalone-server, tigervnc-tools, x11vnc, xvfb, x11-apps, x11-xserver-utils, xterm, xdotool, xclip
cd "$(dirname "$0")/../.." || exit 1
export LC_ALL=C.UTF-8
T=$(mktemp -d); PIDS=()
trap 'kill "${PIDS[@]}" 2>/dev/null; rm -rf "$T"' EXIT
kotlinc $(find core/src/main -name '*.kt') tools/integration/Integration.kt -include-runtime -d "$T/it.jar" 2>&1 | grep -E 'error:' && exit 1
echo hemmelig | vncpasswd -f > "$T/pw"; chmod 600 "$T/pw"
openssl genrsa -traditional -out "$T/rsa.pem" 2048 2>/dev/null
run() { java -Dstdout.encoding=UTF-8 -cp "$T/it.jar" IntegrationKt "$@" 2>/dev/null || FAILED=1; }
COMMON=(-geometry 1024x768 -depth 24 -PasswordFile "$T/pw" -localhost -BlacklistThreshold 1000)
Xtigervnc :71 -rfbport 5971 "${COMMON[@]}" -SecurityTypes VncAuth >"$T/a.log" 2>&1 & A=$!; PIDS+=($A)
Xtigervnc :72 -rfbport 5972 "${COMMON[@]}" -SecurityTypes RA2,RA2_256,RA2ne,RA2ne_256,VncAuth -RSAKey "$T/rsa.pem" >"$T/b.log" 2>&1 & PIDS+=($!)
Xvfb :73 -screen 0 1024x768x24 >/dev/null 2>&1 & PIDS+=($!)
sleep 2
x11vnc -display :73 -rfbport 5973 -rfbauth "$T/pw" -forever -shared -localhost >"$T/c.log" 2>&1 & PIDS+=($!)
sleep 2
for d in 71 72 73; do DISPLAY=:$d xsetroot -solid '#3b6ea5'; DISPLAY=:$d xlogo -geometry 300x300+500+300 & PIDS+=($!); done
sleep 1
echo "== TigerVNC, bilde";  run picture 5971 :71
echo "== TigerVNC, innlogging"; run auth 5972 :72 2,5,129,6,130 ""
echo "== TigerVNC, betjening"; run input 5971 :71 resize
echo "== x11vnc, bilde"; run picture 5973 :73
echo "== x11vnc, innlogging"; run auth 5973 :73 2 ""
echo "== x11vnc, betjening"; run input 5973 :73 nei
echo "== Utklippstavle"; run clip 5971 :71 UTF8_STRING 1; run clip 5973 :73 UTF8_STRING 65
echo "== Statussjekk"
Xtigervnc :74 -rfbport 5974 -geometry 800x600 -depth 24 -PasswordFile "$T/pw" -localhost -SecurityTypes VncAuth >"$T/d.log" 2>&1 & PIDS+=($!); sleep 2
run probe 5974 :74
echo "== Brudd"; run freeze 5971 :71 $A; run down 5999 :71
[ -z "$FAILED" ] && echo "ALT OK" || { echo "NOE FEILET"; exit 1; }
