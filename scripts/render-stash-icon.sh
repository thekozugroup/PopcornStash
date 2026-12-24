#!/bin/bash
# Rebuild from the three original SVG layers with Icon Composer, librsvg and ImageMagick 7.
set -euo pipefail
cd "$(dirname "$0")/.."
res=android/app/src/main/res
source_svg=brand/stash-mark.svg
icon=brand/PopcornStash.icon
flat=brand/popcornstash.png
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for group in kernels popcorn tub; do
    awk -v group="$group" '/<g id=/{hide= !index($0, "id=\"" group "\"")} !hide; /<\/g>/{hide=0}' "$source_svg" |
        rsvg-convert -o "$icon/Assets/$group.png"
done
"/Applications/Icon Composer.app/Contents/Executables/ictool" "$icon" --export-image --output-file "$flat" \
    --platform iOS --rendition Default --width 1024 --height 1024 --scale 1

# Keep the lighting but let the launcher supply its own mask, including on circular launchers.
rsvg-convert "$source_svg" -o "$tmp/alpha.png"
magick "$flat" -depth 8 -strip "PNG32:$res/drawable-nodpi/ic_launcher_flat.png"
magick "$flat" "$tmp/alpha.png" -alpha on -compose CopyOpacity -composite "$tmp/art.png"
magick "$tmp/art.png" -resize 816x816 \
    -gravity center -background none -extent 1024x1024 -depth 8 -strip "PNG32:$res/drawable-nodpi/ic_launcher_mark.png"
{
    cat <<'XML'
<?xml version="1.0" encoding="utf-8"?>
<!-- Generated from brand/stash-mark.svg. Scale and offset match the adaptive colour layer. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp"
    android:viewportWidth="1024" android:viewportHeight="1024">
    <group android:scaleX="0.796875" android:scaleY="0.796875" android:translateX="104" android:translateY="104">
XML
    sed -n 's/.*<path .*d="\([^"]*\)".*/        <path android:fillColor="#FFFFFFFF" android:pathData="\1" \/>/p' "$source_svg"
    printf '%s\n' '    </group>' '</vector>'
} > "$res/drawable/ic_launcher_monochrome.xml"

# Use an edge-to-edge background for OS masks. Keep the larger silhouette on plain icons.
magick -size 1024x1024 gradient:'#3a50b4-#0c227c' "$tmp/art.png" -compose over -composite "$tmp/square.png"
for side in 180 192 512; do
    file="icon-$side"
    if [[ $side == 180 ]]; then file=apple-touch-icon; fi
    magick "$tmp/square.png" -resize "${side}x${side}" -depth 8 -strip "PNG24:web/public/icons/$file.png"
done
magick -size 1024x1024 gradient:'#3a50b4-#0c227c' "$res/drawable-nodpi/ic_launcher_mark.png" \
    -compose over -composite -resize 512x512 -depth 8 -strip PNG24:web/public/icons/icon-maskable-512.png
sed '/<g id="kernels"/i\
  <rect width="1024" height="1024" rx="236" fill="#193497"/>
' "$source_svg" >web/public/favicon.svg
