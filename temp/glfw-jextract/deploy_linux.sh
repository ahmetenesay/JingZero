export PATH=/usr/local/bin:/usr/bin:/bin
W=$HOME/glfwbuild
N=/mnt/c/Users/aziml/my_projects/JingZero/src/main/resources/natives/glfw
for a in x64 arm64; do
  mkdir -p $N/linux-$a
  cp -L $W/build-$a/src/libglfw.so.3.5 $N/linux-$a/libglfw.so
  file $N/linux-$a/libglfw.so
  readelf -d $N/linux-$a/libglfw.so | grep NEEDED
done
