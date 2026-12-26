# AygoBridge

Experimental Android MirrorLink server for parked Toyota Aygo x-touch. Independent project, unaffiliated with Toyota, Pioneer or Samsung. No MirrorLink certification.

## Status

The installed S25 Android 17 build can expose the phone's USB NCM function as usb0 when Android's privileged virtual-tethering path is started from a shell helper. The Toyota then gets DHCP, discovers the server, fetches UPnP descriptions and requests the application list. It queries both listed IDs. It has never requested an icon or sent LaunchApplication. The user still sees an empty MirrorLink screen. No head-unit video or touch has been demonstrated.

The phone draws an 800 x 480 dashboard with shortcuts for Google Maps, Flitsmeister and Spotify, plus media controls. Optional phone screen sharing requires explicit Android capture consent. This prototype does not implement Android Auto and is not certified. A working USB IPv4 interface is required. The application cannot enable NCM or DHCP by itself.

## Build

On Windows install PowerShell 7, JDK 17 and Android SDK platform 35 with Build Tools 35.0.0. Set ANDROID_HOME and run `./Build.ps1`. Override versions with `-ToolsVersion` and `-Platform`.

The script runs the local protocol tests and writes `build/AygoBridge.apk`. A new development key is generated in the ignored `build` folder and uses password `android`. To update an existing local install, supply `-SigningKey` and `-StorePass`. Never commit either key or a production secret.

Local tests check actual SOAP XML parsing, two app entries, and a synthetic RFB framebuffer and pointer event. They do not prove compatibility with any head unit.

## Safety

Test while parked. Do not claim certification or override vehicle restrictions. The unauthenticated display endpoint is for isolated USB testing only.
