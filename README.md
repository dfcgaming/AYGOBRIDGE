# AygoBridge

Experimental Android MirrorLink server for parked Toyota Aygo x-touch. Independent project, unaffiliated with Toyota, Pioneer or Samsung. No MirrorLink certification.

## Status

The installed S25 Android 17 build can expose the phone's USB NCM function as usb0 when Android's privileged virtual-tethering path is started from a shell helper. The Toyota then gets DHCP, discovers the server, fetches UPnP descriptions and requests the application list. It queries both listed IDs but the app list stayed empty, and the user saw an empty MirrorLink screen. The real 0810 firmware, booted in a VM, explains this: it lists an app only when the app sends the full identity it expects. That set was proven on the firmware (`listing = 1`): device manufacturer `SAMSUNG_ELECTRONICS`, app `<providerName>Samsung Electronics`, VNC, appCategory `0x00010001` and contentCategory bit `0x00010000` (see AGENTS.md). The app now sends all five. Listing is proven on the firmware; end-to-end launch (tap to stream) is still being verified, and nothing is confirmed on the physical car yet.

The car screen is a 770 x 417 page with your apps and media controls (see Apps on the car screen). Optional phone screen sharing requires explicit Android capture consent. This prototype does not implement Android Auto and is not certified. A working USB IPv4 interface is required. The application cannot enable NCM or DHCP by itself. Without a computer, Android's Ethernet tethering switch may do it on a phone whose USB mode is NCM already (not tested yet, see AGENTS.md). The helper below does it over adb.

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

## Apps on the car screen

When the car opens AygoBridge it shows your apps as icons, with Flitsmeister, Google Maps and Spotify first. Tap one and it opens on a separate 720 x 480 screen that only the car sees. Touches in the car go to that app. The strip on the left has Home, Back and Play / pause. The phone's own screen stays free, and an app that is already open on the phone moves to the car.

Android only lets the adb shell do this, so a helper has to run on the phone:

1. Install AygoBridge, turn on USB debugging and connect the phone to a computer.
2. Run `./Screen.ps1 start` (Windows) or `./screen.sh start`. `status` shows its log and `stop` ends it.
3. Open AygoBridge. Its log says "App screen helper connected".

The helper keeps running after you move the cable, until the phone restarts. Only AygoBridge can use it. The car screen also works while the phone is locked (Android 13 and newer), so whoever sits at the car screen can use your apps. Without the helper, apps open on the phone itself.

Some apps refuse to open on a second screen. Apps that block screenshots stay black. Sound stays on the phone or Bluetooth.

## Virtual phone

`./VirtualPhone.ps1` (Windows, after `./Build.ps1`) opens Google's Android emulator in a window, installs AygoBridge and opens it. The first run downloads an Android image. It needs the SDK packages `emulator` and `cmdline-tools;latest`, and hardware acceleration (`emulator -accel-check`). It only ever addresses the emulator, not a phone on USB.

The phone has a second network card for a head unit VM, on 127.0.0.1:7044. Start that QEMU with `-netdev socket,id=phone,connect=127.0.0.1:7044` and a network card its system supports. `tools/LinkBridge.java` sits in between and stops with the phone, because the Windows emulator quits when a TCP link to it drops. The phone is 192.168.7.2 and offers 192.168.7.44 over DHCP. After restarting the phone from its own menu, run `./VirtualPhone.ps1 link` again.

The card is only named `usb0`. USB, the switch to NCM and the `NcmShare` helper are not part of this test.

## Virtual test

`tests/virtual/run.sh` (Ubuntu 24.04, root) checks the helper against Android 17's TetheringManager classes. It then starts a virtual machine in which a virtual phone and a virtual car talk over a Linux USB NCM link with DHCP, and checks every pixel.

The virtual car follows the MirrorLink standard and what the Aygo was seen doing. It is not Pioneer's software, and it accepts an app that the Aygo may hide.

## Safety

Test while parked. Do not claim certification or override vehicle restrictions. The unauthenticated display endpoint is for isolated USB testing only.
