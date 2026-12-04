export PATH=/usr/local/bin:/usr/bin:/bin
W=$HOME/glfwbuild
SR=$W/sysroot
SRC=/mnt/c/Users/aziml/my_projects/JingZero/temp/glfw-jextract/glfw-3.5.1
# copy source to native fs to avoid /mnt slowness
rm -rf $W/src; cp -r $SRC $W/src
export PKG_CONFIG_PATH=$SR/usr/lib/x86_64-linux-gnu/pkgconfig:$SR/usr/share/pkgconfig
export PKG_CONFIG_SYSROOT_DIR=$SR
export PATH=$SR/usr/bin:$PATH
INC="-I$SR/usr/include"
for arch in x64 arm64; do
  if [ $arch = arm64 ]; then CC=aarch64-linux-gnu-gcc; PROC=aarch64; else CC=gcc; PROC=x86_64; fi
  B=$W/build-$arch; rm -rf $B
  cmake -S $W/src -B $B -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON \
    -DCMAKE_SYSTEM_NAME=Linux -DCMAKE_SYSTEM_PROCESSOR=$PROC -DCMAKE_C_COMPILER=$CC \
    -DGLFW_BUILD_EXAMPLES=OFF -DGLFW_BUILD_TESTS=OFF -DGLFW_BUILD_DOCS=OFF \
    -DGLFW_BUILD_X11=ON -DGLFW_BUILD_WAYLAND=ON \
    -DCMAKE_C_FLAGS="$INC -I$SR/usr/include/x86_64-linux-gnu" -DCMAKE_PREFIX_PATH=$SR/usr \
    -DCMAKE_FIND_ROOT_PATH_MODE_INCLUDE=BOTH -DCMAKE_FIND_ROOT_PATH_MODE_LIBRARY=BOTH 2>&1 | tail -25
  cmake --build $B 2>&1 | tail -15
  ls -la $B/src/libglfw*
done
