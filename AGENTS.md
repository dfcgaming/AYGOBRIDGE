# Development notes

## Latest evidence

The test car is a 2017 Toyota Aygo x-touch. The phone is a Samsung Galaxy S25 running Android 17.

USB functions are MTP and ADB initially. NCM exposes USB network usb0 but Samsung's normal NCM tether setup fails to start its IP server because the expected interface is ncm0. A shell-UID temporary TETHERING_VIRTUAL request naming usb0 and assigning 192.168.7.2/24 works. DHCP gives the car 192.168.7.44. This temporary helper ran five minutes then stopped. Always verify timer and restore MTP after test. Mobile data may be used. Do not silently repeat sharing without explicit permission.

The Toyota discovers the UPnP server, GETs device/service descriptions, subscribes, sets client profile 0 with PNG 128x128 depth 24, requests a wildcard app list, then queries IDs 1 and 2. Across v0.7-v0.12 and the 128x128 icon change, it has not fetched the icon or issued LaunchApplication. User confirmed empty screen. This remains unresolved.

## Critical protocol fix

An earlier version incorrectly escaped the inner appList XML inside the SOAP AppListing argument. Toyota needs nested raw XML. Each value must still sit inside its named output argument, such as `<AppListing><appList>`. Commit ebaa19a dropped that element and 0.13 restores it. The car has not been tested with the restored form. Current Link.handle leaves AppListing, AppStatus and ClientProfile values raw inside their SOAP response tags. Tests Check.java parses the AppList from the actual loopback SOAP response. Do not regress this.

## App provider (why the car showed an empty screen)

The real 0810 firmware was obtained, booted in a VM and its UI binary AvMain disassembled. Its launch gate `APL_SPL_SessionMirrorLink::isToyota13DAApplication` (called from `createApplicationInfo`) lists a MirrorLink app only when it matches a built-in vendor identity, by plain string/category compare with no certificate on that path. The firmware's own debug log confirmed, with `listing = 0` for an unrecognised app, that this is why the car showed an empty screen.

The Samsung identity (code at 0x546860) was proven on the firmware to need ALL of the following; removing any one gives `listing = 0`:

1. device.xml `<manufacturer>` = `SAMSUNG_ELECTRONICS`
2. app `<providerName>` = `Samsung Electronics` — this exact tag (the firmware ignores `<provider>`, which 0.14 wrongly used) and this exact capitalisation
3. `remotingInfo` protocolID `VNC`
4. `appInfo` appCategory `0x00010001`
5. `displayInfo` contentCategory with bit `0x00010000` set

The icon does not have to be served for listing. Only app id 2 needs to list; id 1 stays the VNC-category Display entry. `Link.java` sends all five on id 2 and `Check.java` asserts the providerName, contentCategory and device manufacturer. The owner (d) chose the Samsung identity; the app name stays `AygoBridge`, which is independent and not affiliated with Samsung, and no signature is forged. Note 0.14's `<provider>` change had no effect on the car and is corrected here. Listing is proven on the firmware; end-to-end LaunchApplication delivery (tap -> the phone receiving LaunchApplication) is still being verified, so list-and-launch is not yet proven end to end.

## Without adb, root or a computer

The owner ruled out adb completely on 2026-12-27, also on the phone itself. So no Wireless debugging pairing, no Shizuku. Commit 4a26fb1 holds an untested version that did that. Don't bring it back.

What a normal app may do on Android 17, read in AOSP android17-release:

- Network: not itself. TETHER_PRIVILEGED and MANAGE_USB are signature|privileged, NETWORK_SETTINGS is signature. TetheringService also requires the last one for any request that names an interface, and since tethering became a public API it refuses apps with only WRITE_SETTINGS. A shell that the app starts has the app's own UID, so no more rights.
- Android starts DHCP on its own for a phone in NCM mode, but only for names in config_tether_ncm_regexs. The S25 calls the interface usb0.
- Ethernet tethering does not help on the S25. AOSP would track "(usb|eth)\d+" since Android 15, but this phone's filter is "eth\d" (`dumpsys ethernet`, 2026-12-27), so usb0 is skipped.
- USB tethering switches the S25 to RNDIS (rndis0), which the unit has no driver for. An address like 10.52.110.153 comes from there.
- With NCM active Android looks for "ncm\d" to serve (`tetherableNcmRegexs`), and usb0 doesn't match. So on this phone nothing without adb gives the car cable an address. 192.168.7.2 on usb0 is a leftover of the old helper until the phone restarts.
- Also read on the S25: Knox SystemManager.setUsbNetState still works but starts the same RNDIS tethering, and needs a licence and USB debugging off. The *#0808# menu has ACM, RNDIS, MTP and modem, no NCM. /dev/ttyGS0 is system only, /config/usb_gadget and /dev/usb-ffs refuse even the adb shell, and ports below 1024 are closed to apps, so no DHCP server of our own.
- The unit has no serial, Open Accessory or Bluetooth networking route, and udhcpc has no fallback address. The owner refused a box, adb, root and a firmware change (2026-12-27), so no route is left within those limits.
- "Use Wi-Fi" in UsbCheck lets the link run on wlan instead, for a box in the car (NCM to the unit, Wi-Fi to the phone) or the virtual unit. Off at each app start, because RFB has no password. NOT TESTED yet.
- NCM must already be the phone's USB mode. It was stored earlier with svc usb. No Settings switch for it is known.
- Screen: Cast mirrors the phone's own screen through MediaProjection. CarTouch, an accessibility service, does the touches and turns the phone to landscape. Android asks for the sharing at each start and stops it when the phone locks.
- Sound: Cast uses playback capture. An app can refuse it. Not known for Spotify.

## Sound

Read from AvMain and libQtTerminalMode (firmware 0810):

- `isRTPNecessary` and `doEntryActionRTPLaunching` look for an app with protocolID `RTP`, a comma-separated format list with `99` and appCategory `0xF0000001`. Link.java sends it as app 3. Without it the unit still switches its audio source to MirrorLink and stays silent.
- The unit launches app 3 itself after app 2 and expects `RTP://ip:port`. It binds UDP 5004, sends one byte to that port, repeats it every 500 ms while nothing arrives, and plays `udpsrc ! rtpL16depay ! audioconvert ! queue ! alsasink`: L16 big endian, 48 kHz, stereo, payload type 99. The queue starts after 115200 bytes (0.6 s), so sound always lags by at least that.
- It sends nothing when it stops; the port closes and ICMP tells us (Sound.java).

SoundTap.java records with AudioSource.REMOTE_SUBMIX as the shell user, inside the AppScreen helper. It gets apps that refuse screen recording too, and mutes the phone's own speaker while it runs. After an app update the helper must be restarted.

Tested on the Android 15 emulator, helper as uid 2000 in the shell SELinux domain, with a test client on the phone itself in the car's place: 1000 Hz left and 1500 Hz right came back correct, 160 packets a second, none lost in 60 s, worst delay 138 ms. The recording stops 2.5 s after the port closes, and a second start works. Not tested: Samsung, the head unit, the USB link.

The recording follows the phone's media volume, which Android keeps apart for this output (remote_submix). At 5 of 15 the sound is 32 dB too soft; at 15 it is unchanged. Setting it during the recording left the speaker's own volume at 5. PhoneSound therefore sets it to full, but only once Android reports remote_submix as the media output (Android 13 and up).

## Picture speed

Read in the 0810 firmware (libQtTerminalMode and AvMain), and measured on it in the VM where noted:

- The unit asks for RGB565 and lists encodings 0, -223, -524 and -523. It also decodes run-length encoding (-525) without listing it: QTmRfbClient::framebufferUpdate goes by each rectangle's own encoding number. Each row is a 16-bit big-endian count of runs, then per run the colour low byte first and the length minus one. Measured: the app grid is byte-identical to the raw one.
- Every run-length rectangle makes AvMain copy and redraw the whole picture, whatever its size. Raw rectangles count once per update. So send one rectangle.
- UI_MRL_AppBasicCtrl::updateDisplayImage scales the picture to fit 770x417 (Normal screen format) or 800x417 (Wide) with smooth software scaling, unless it already has that size. Hence Rfb.W and Rfb.H.
- The unit asks for the next picture when it reaches the last rectangle, but takes in the next one only after AvMain has copied and scaled the previous one. Pictures therefore do not pile up.
- The context message (-524) makes the receiving thread wait for AvMain, which rebuilds the app information. It goes only with full pictures.
- An incremental request may stay open until something changes. A tiny update every 5 seconds keeps the link alive. Measured: still up after 92 seconds.

Rfb logs a "Picture:" line every 10 seconds while the picture changes. Look at it after a test in the car.

## Reference APK

The public RCD330 Android Auto bridge at https://github.com/austine-roy/rcd330-mirrorlink/releases/tag/working-audio was verified against its published SHA256. Its class dex was disassembled to local ignored working files, not added to this repo. It contains reference layouts with appID 0x1 VNC server category F0000001 and appID 0x2 home category 00010001, both with 128 x 128 PNG at /icons/static-test-v1.png, profile ID 0, resourceStatus free and no displayInfo for these entries. Current Link sends matching IDs/categories/icon path and 128-pixel icon. It identifies as uncertified. This other head unit's success does not prove Toyota compatibility.

Samsung Galaxy S3 owners historically reported DriveLink working with the Aygo. No actual Samsung server APK or matching car trace was found. Do not use unofficial binaries from random mirrors.

## Virtual testing

tests/virtual holds a pretend head unit, not Pioneer firmware. No public firmware image for the 2017 Aygo unit was found in December 2026. Steps up to GetApplicationStatus copy the car; later steps follow ETSI TS 103 544. A pass does not explain the empty screen in the car. Remaining known differences from the standard: no X_mirrorLinkVersion (a car then assumes 1.0), and no signatures on the device description and application list, which need certification.

NcmShare picks TETHERING_NCM for ncmN and TETHERING_VIRTUAL for other names. In Android 17, TetheringRequest rejects local-only scope for virtual tethering, so it always asks for the user's consent flag. It uses reflection because the API is not in the public SDK.

## Code and next work

Link.java contains SSDP, SOAP, app listing, UPnP events and VNC endpoint. UsbCheck.java manages virtual display, shortcuts and USB rediscovery. Rfb.java contains the VNC-like framebuffer wire handling. Cast.java uses Android-granted screen capture.

Next obtain exact raw request/reply XML from an interoperable Aygo-compatible legacy device or official head-unit documentation. Investigate head-unit firmware / MirrorLink version compatibility and app certification filtering. Do not spoof trust/certification. Test a genuine 128 PNG GET and launch only if head unit requests it. Make server/home status independent of unrelated RFB clients. Keep the Start button in sync after USB loss or timeout. Validate VNC context and disconnect handling after launch.

Build.ps1 creates a default private dev signing key under ignored build/. Existing install updates need its original key supplied with -SigningKey and -StorePass. The previously installed development key is only in the local work folder and must never be copied into this repository.
