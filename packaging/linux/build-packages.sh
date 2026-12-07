#!/usr/bin/env bash
# Builds the .deb and .rpm from the app image made by `./gradlew :desktop:createDistributable`.
# The menu entry, icons and /usr/bin link are ordinary package files (not install scripts), so
# upgrades can't remove them. Needs dpkg-deb for .deb and rpmbuild for .rpm.
#   packaging/linux/build-packages.sh <app-image-dir> <version> <out-dir> [deb] [rpm]
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
app="$(cd "$1" && pwd)"; version="$2"; mkdir -p "$3"; out="$(cd "$3" && pwd)"; shift 3
types=("$@"); [ ${#types[@]} -eq 0 ] && types=(deb rpm)
summary="Files, music and videos from your own Nextcloud server"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# One file tree, shared by both formats.
stage="$work/root"
mkdir -p "$stage/opt/hex-cloud" "$stage/usr/bin" "$stage/usr/share/applications"
cp -a "$app/." "$stage/opt/hex-cloud/"
ln -s /opt/hex-cloud/bin/HexCloud "$stage/usr/bin/hex-cloud"
install -m644 "$here/hex-cloud.desktop" "$stage/usr/share/applications/hex-cloud.desktop"
for dir in "$here"/icons/*/; do
  size="$(basename "$dir")"
  install -Dm644 "$dir/hex-cloud.png" "$stage/usr/share/icons/hicolor/$size/apps/hex-cloud.png"
done
chmod -R u+rwX,go+rX,go-w "$stage"

for t in "${types[@]}"; do
  case "$t" in
  deb)
    deb="$work/deb"
    cp -a "$stage" "$deb"
    mkdir -p "$deb/DEBIAN"
    size_kb="$(du -sk "$deb/opt" | cut -f1)"
    cat > "$deb/DEBIAN/control" <<CONTROL
Package: hex-cloud
Version: $version
Architecture: amd64
Maintainer: Chibisueru <noreply@github.com>
Installed-Size: $size_kb
Depends: libc6 (>= 2.34), libstdc++6, libssl3 | libssl3t64, zlib1g, libfreetype6, libfontconfig1, libx11-6, libxext6, libxi6, libxrender1, libxtst6, libasound2 | libasound2t64
Recommends: xdg-utils
Section: net
Priority: optional
Homepage: https://github.com/Chibisueru/HexCloud
Description: $summary
 A Nextcloud client with folders, favorites, trash, a music library and video
 playback with styled (ASS) subtitles.
CONTROL
    dpkg-deb --root-owner-group -Zxz --build "$deb" "$out/hex-cloud_${version}_amd64.deb" >/dev/null
    ;;
  rpm)
    top="$work/rpmbuild"
    mkdir -p "$top"/{BUILD,RPMS,SPECS,SOURCES,SRPMS}
    cat > "$top/SPECS/hex-cloud.spec" <<SPEC
Name:           hex-cloud
Version:        $version
Release:        1
Summary:        $summary
License:        LicenseRef-Unknown
URL:            https://github.com/Chibisueru/HexCloud
BuildArch:      x86_64
# The bundled Java runtime brings its own libraries; only list what the system must provide.
AutoReqProv:    no
Requires:       glibc >= 2.34, libstdc++, openssl-libs, zlib, freetype, fontconfig, libX11, libXext, libXi, libXrender, libXtst, alsa-lib
Recommends:     xdg-utils
%global debug_package %{nil}
%global __strip /bin/true
%global _build_id_links none
%global __brp_check_rpaths %{nil}

%description
A Nextcloud client with folders, favorites, trash, a music library and video
playback with styled (ASS) subtitles.

%install
cp -a "$stage/." %{buildroot}/

%files
/opt/hex-cloud
/usr/bin/hex-cloud
/usr/share/applications/hex-cloud.desktop
/usr/share/icons/hicolor/*/apps/hex-cloud.png
SPEC
    rpmbuild --define "_topdir $top" -bb "$top/SPECS/hex-cloud.spec" >/dev/null
    cp "$top"/RPMS/x86_64/*.rpm "$out/"
    ;;
  esac
done
ls -la "$out"
