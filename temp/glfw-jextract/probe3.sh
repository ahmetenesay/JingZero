export PATH=/usr/local/bin:/usr/bin:/bin
for h in X11/extensions/Xrandr.h X11/extensions/Xinerama.h X11/Xcursor/Xcursor.h X11/extensions/XInput2.h X11/extensions/shape.h X11/XKBlib.h wayland-client.h xkbcommon/xkbcommon.h wayland-cursor.h wayland-egl.h linux/input.h; do
 echo $h: $(ls /usr/include/$h /usr/include/x86_64-linux-gnu/$h /usr/include/aarch64-linux-gnu/$h 2>/dev/null | head -1); done
which wayland-scanner apt-get dpkg-deb
cd /tmp && apt-get download libwayland-dev:amd64 2>&1 | tail -2
