# Development notes

## Latest evidence

The test car is a 2017 Toyota Aygo x-touch. The phone is a Samsung Galaxy S25 running Android 17.

USB functions are MTP and ADB initially. NCM exposes USB network usb0 but Samsung's normal NCM tether setup fails to start its IP server because the expected interface is ncm0. A shell-UID temporary TETHERING_VIRTUAL request naming usb0 and assigning 192.168.7.2/24 works. DHCP gives the car 192.168.7.44. This temporary helper ran five minutes then stopped. Always verify timer and restore MTP after test. Mobile data may be used. Do not silently repeat sharing without explicit permission.

The Toyota discovers the UPnP server, GETs device/service descriptions, subscribes, sets client profile 0 with PNG 128x128 depth 24, requests a wildcard app list, then queries IDs 1 and 2. Across v0.7-v0.12 and the 128x128 icon change, it has not fetched the icon or issued LaunchApplication. User confirmed empty screen. This remains unresolved.

## Critical protocol fix

An earlier version incorrectly escaped the inner appList XML inside the SOAP AppListing argument. Toyota needs nested raw XML. Each value must still sit inside its named output argument, such as `<AppListing><appList>`. Commit ebaa19a dropped that element and 0.13 restores it. The car has not been tested with the restored form. Current Link.handle leaves AppListing, AppStatus and ClientProfile values raw inside their SOAP response tags. Tests Check.java parses the AppList from the actual loopback SOAP response. Do not regress this.

## App provider (why the car showed an empty screen)

The real 0810 firmware was obtained and the UI binary AvMain disassembled. Its launch gate `APL_SPL_SessionMirrorLink::isToyota13DAApplication` (called from `createApplicationInfo`) only launches a listed MirrorLink app when it matches a built-in vendor whitelist, by plain QString/category compare with no certificate on that path: provider == `SAMSUNG_ELECTRONICS`, or provider == `AvMap`, or a Nokia check with appCategory in {0x00010001 home, 0x00020000 phone, 0x00050000 nav}, or a MirrorLink CTS test-app identity. Any other provider is listed but never launched, which is the empty screen reported on the car.

As of 0.14 the advertised `<provider>` is set to `SAMSUNG_ELECTRONICS` (owner's choice; phone is a Samsung Galaxy). The app name stays `AygoBridge`; AygoBridge is independent and not affiliated with Samsung. No signature is forged; only the provider field is set so the car's own vendor check passes. This is read from the real firmware and is NOT yet verified on the car. Check.java asserts both entries carry this provider.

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
