set -e
export PATH=/usr/local/bin:/usr/bin:/bin
SRC=/mnt/c/Users/aziml/my_projects/JingZero/temp/glfw-jextract/glfw-3.5.1
W=$HOME/glfwbuild
SR=$W/sysroot
mkdir -p $W/debs $SR
cd $W/debs
PK="libwayland-dev libwayland-bin libxkbcommon-dev libxrandr-dev libxinerama-dev libxcursor-dev libxi-dev libxext-dev libxrender-dev libxfixes-dev x11proto-dev libx11-dev libxau-dev libxdmcp-dev xtrans-dev"
for p in $PK; do apt-get download $p:amd64 2>&1 | tail -1; done
for f in *.deb; do dpkg-deb -x $f $SR; done
ls $SR/usr/include | head -30
ls $SR/usr/bin
find $SR -name '*.pc' | head -30
