export PATH=/usr/local/bin:/usr/bin:/bin:$HOME/.local/bin
for t in cmake ninja make gcc aarch64-linux-gnu-gcc x86_64-linux-gnu-gcc clang zig x86_64-w64-mingw32-gcc; do echo $t=$(command -v $t); done
ls /usr/include/wayland-client.h /usr/include/X11/Xlib.h /usr/include/xkbcommon 2>&1 | head
ls $HOME/.local/share
ls /usr/aarch64-linux-gnu 2>&1 | head -3
ls /mnt/c/Users/aziml/my_projects/JingZero/src/main/resources/natives/glfw
ls /mnt/c/Users/aziml/my_projects/JingZero/src/main/resources/natives/zstd
