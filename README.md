# AygoBridge

Experimental Android MirrorLink server for parked Toyota Aygo x-touch. Independent project, unaffiliated with Toyota, Pioneer or Samsung. No MirrorLink certification.

## Status

The installed S25 Android 17 build can expose the phone's USB NCM function as usb0 when Android's privileged virtual-tethering path is started from a shell helper. The Toyota then gets DHCP, discovers the server, fetches UPnP descriptions and requests the application list. It queries both listed IDs. It has never requested an icon or sent LaunchApplication, and the user sees an empty MirrorLink screen. The real 0810 firmware's UI binary explains this: it launches a listed app only when the app's provider is a vendor it recognises. As of 0.14 the advertised provider is `SAMSUNG_ELECTRONICS` (see AGENTS.md). This is read from the firmware and not yet confirmed on the car; no head-unit video or touch has been demonstrated.

The phone draws an 800 x 480 dashboard with shortcuts for Google Maps, Flitsmeister and Spotify, plus media controls. Optional phone screen sharing requires explicit Android capture consent. This prototype does not implement Android Auto and is not certified. A working USB IPv4 interface is required. The application cannot enable NCM or DHCP by itself, so a helper does it over adb (see USB network).

## Build

On Windows install PowerShell 7, JDK 17 and Android SDK platform 35 with Build Tools 35.0.0. Set ANDROID_HOME and run `./Build.ps1`. Override versions with `-ToolsVersion` and `-Platform`.

The script runs the local protocol tests and writes `build/AygoBridge.apk`. A new development key is generated in the ignored `build` folder and uses password `android`. To update an existing local install, supply `-SigningKey` and `-StorePass`. Never commit either key or a production secret.

Local tests check actual SOAP XML parsing, two app entries, and a synthetic RFB framebuffer and pointer event. They do not prove compatibility with any head unit.

## USB network

MirrorLink runs over USB NCM. The phone must run the DHCP server and use an address in 192.168.2-127.x (ETSI TS 103 544-1, 5.4.1). The helper `NcmShare` is part of the APK. It switches USB to NCM, gives the phone 192.168.7.2 and offers the car 192.168.7.44. It serves again after you move the cable, stops after 60 minutes, then sets USB back.

1. Install the APK, turn on USB debugging and connect the phone to a computer with adb.
2. Run `./Ncm.ps1 start -AllowInternet` (Windows) or `./ncm.sh start --allow-internet`.
3. Move the cable to the car, open AygoBridge and press Start USB link.
4. `status` shows the helper's log and `stop` ends it early.

Without the internet option, the helper only works on phones that name the USB network `ncm0`. The Galaxy S25 names it `usb0`. Android serves that name only through virtual tethering, which cannot be limited to the USB link, so the car could use mobile data while the helper runs.

This version of the helper has not run on a phone yet.

## Virtual phone

`./VirtualPhone.ps1` (Windows, after `./Build.ps1`) opens Google's Android emulator in a window, installs AygoBridge and opens it. The first run downloads an Android image. It needs the SDK packages `emulator` and `cmdline-tools;latest`, and hardware acceleration (`emulator -accel-check`). It only ever addresses the emulator, not a phone on USB.

The phone has a second network card for a head unit VM, on 127.0.0.1:7044. Start that QEMU with `-netdev socket,id=phone,connect=127.0.0.1:7044` and a network card its system supports. The phone is 192.168.7.2 and offers 192.168.7.44 over DHCP. After restarting the phone from its own menu, run `./VirtualPhone.ps1 link` again.

The card is only named `usb0`. USB, the switch to NCM and the `NcmShare` helper are not part of this test.

## Virtual test

`tests/virtual/run.sh` (Ubuntu 24.04, root) checks the helper against Android 17's TetheringManager classes. It then starts a virtual machine in which a virtual phone and a virtual car talk over a Linux USB NCM link with DHCP, and checks every pixel.

The virtual car follows the MirrorLink standard and what the Aygo was seen doing. It is not Pioneer's software, and it accepts an app that the Aygo may hide.

## Safety

Test while parked. Do not claim certification or override vehicle restrictions. The unauthenticated display endpoint is for isolated USB testing only.
