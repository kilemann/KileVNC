#!/bin/bash
# To TigerVNC-servere på runneren: 5971 med VNC-passord, 5972 med RSA-AES
echo hemmelig | vncpasswd -f > /tmp/pw; chmod 600 /tmp/pw
openssl genrsa -traditional -out /tmp/rsa.pem 2048 2>/dev/null
nohup Xtigervnc :71 -rfbport 5971 -geometry 1280x720 -depth 24 -PasswordFile /tmp/pw -SecurityTypes VncAuth >/tmp/a.log 2>&1 &
nohup Xtigervnc :72 -rfbport 5972 -geometry 1024x768 -depth 24 -PasswordFile /tmp/pw -SecurityTypes RA2_256 -RSAKey /tmp/rsa.pem >/tmp/b.log 2>&1 &
sleep 3
DISPLAY=:71 xsetroot -solid '#2d5f8a'; DISPLAY=:72 xsetroot -solid '#7a4a2d'
DISPLAY=:72 nohup xlogo -geometry 300x300+300+200 >/dev/null 2>&1 &
DISPLAY=:71 LC_ALL=C.UTF-8 nohup xterm -u8 -fa Mono -fs 16 -geometry 80x22+60+40 -e 'cat > /tmp/typed.txt' >/dev/null 2>&1 &
DISPLAY=:71 nohup stdbuf -oL xev -geometry 140x100+1120+600 -event mouse -event keyboard >/tmp/xev.txt 2>&1 &
# x11vnc på en vanlig X-skjerm, som på en Linux-PC
nohup Xvfb :73 -screen 0 1024x768x24 >/dev/null 2>&1 &
sleep 1
DISPLAY=:73 LC_ALL=C.UTF-8 nohup xterm -u8 -fa Mono -fs 16 -geometry 70x24+0+0 -e 'cat > /tmp/typed3.txt' >/dev/null 2>&1 &
nohup x11vnc -display :73 -rfbport 5973 -rfbauth /tmp/pw -forever -shared >/tmp/c.log 2>&1 &
sleep 2
