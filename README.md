# Opener

A small, view-only file opener for Android 9 and newer. It opens files from the "Open with" and "Share" menus of
other apps, or from its own file picker.

It looks at the content of a file, not at the type another app claims it has. So `.c`, `.h` and any other text file
opens as text, and an STL is recognised even without its extension.

## Formats

| Kind | Formats |
| --- | --- |
| Images | SVG, SVGZ, PNG, JPEG, GIF, WebP, BMP, ICO, HEIC and AVIF (if the device can decode them), DNG and some other camera raw files, TIFF, PSD, PSB, TGA, DDS, PCX, QOI, Radiance HDR, PPM/PGM/PBM/PAM/PFM, farbfeld, XBM, XPM, FITS, Sun Raster, X window dumps (XWD), ICNS, Krita, OpenRaster |
| Text | Any text file, with highlighting for common programming, markup and configuration languages. Detects UTF-8, UTF-16 and older encodings, which can also be chosen by hand |
| 3D and CAD | STL, OBJ, PLY, OFF, 3MF, AMF, 3DS, glTF/GLB, DXF, G-code |
| Other | PDF, HTML (as source or rendered offline), `.gz` (shows the file inside), ZIP-based files (lists the contents), hex view for everything else |

Known limits: 3D models show no textures; OBJ ignores `.mtl` colours; glTF must be self-contained and not
Draco-compressed; DXF shows no text or hatches and must be ASCII; fax- and JPEG-compressed TIFF is not supported;
FITS shows the first image and plane only, not tile-compressed ones, and always draws the first row at the bottom
(netpbm writes FITS files the other way up). A picture with missing or corrupt data is shown as far as possible with
"File is damaged" next to its size.
STEP opens as text. FBX and Blender files open as hex.

## Privacy

- The app requests **no permissions**, not even internet access, so Android itself blocks it from using the network.
  `./gradlew assembleRelease` fails if any permission ends up in the manifest.
- It never writes, edits or remembers files. There is no history, no analytics and no backup.
- "View as > Web page" uses the WebView built into Android with scripts, network and file access switched off.
  It is only started when you choose it. WebView may create its own empty working folders inside the app's private data.

## Build

Needs JDK 17+ and the Android SDK (platform 35).

    ./gradlew assembleRelease

The APK is written to `app/build/outputs/apk/release/`. It is signed with the debug key of the computer that built it.
To install a build from a different computer, uninstall the old one first.

`./gradlew test` checks the decoders against sample files written by other programs.

## Third-party code

The only library is [AndroidSVG](https://github.com/BigBadaboom/androidsvg) 1.4 (Apache License 2.0). Everything else
uses the Android platform.
