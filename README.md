# AygoBridge

Experimental Android MirrorLink server for parked testing with Toyota Aygo x-touch. Independent project, unaffiliated with Toyota, Pioneer or Samsung. No MirrorLink certification.

## Status

USB network discovery, SOAP app listing and event callbacks were observed on an Aygo with the previous build. The car showed an empty app menu. No end-to-end video or touch has been demonstrated. Version 0.12 changes the app listing and has only passed local tests. This project does not provide Android Auto.

The phone renders an 800 x 480 dashboard with shortcuts for Google Maps, Flitsmeister and Spotify, plus media controls. Optional Android app sharing is view-only. A working USB IPv4 interface is required. The APK cannot enable NCM or start DHCP on its own. Use only a trusted, isolated USB connection. The experimental display protocol lacks authentication. Never use while driving.

## Build and test

On Windows use PowerShell 7, JDK 17 on PATH and Android SDK platform 35 with Build Tools 35.0.0. Set ANDROID_HOME to the SDK root. Run ./Build.ps1 from this directory. Override the tool version with -ToolsVersion if needed. The script runs a local loopback test, creates a development-only keystore in the ignored build directory and produces build/AygoBridge.apk. Keep the key for subsequent updates. No device is needed for the test.

The test checks the XML listing and simulated launch, then validates a synthetic framebuffer and pointer event. It does not test the head unit or Android screen capture.
