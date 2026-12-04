export PATH=/usr/local/bin:/usr/bin:/bin
id -u; sudo -n true && echo SUDO_OK
dpkg -l | grep -E 'libx11-dev|libxrandr-dev|libxinerama|libxcursor|libxi-dev|libxkbcommon|wayland|libgl1|crossbuild|gcc-aarch64|libc6-dev-arm64' | awk '{print $2,$3}'
cat /etc/os-release | head -2; dpkg --print-foreign-architectures
