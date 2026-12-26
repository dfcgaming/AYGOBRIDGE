# Development notes

Keep testing parked. Do not claim certification or override head-unit safety restrictions. Keep local device identifiers, captured logs, keys, APKs and machine-specific paths out of Git.

Start with src/Link.java for SSDP, SOAP, events and VNC endpoint selection. The car asked for profile 0, wildcard filter and a 128 x 128 PNG at depth 24. It queried both IDs after event notification. That does not prove listing acceptance. No icon GET or LaunchApplication was seen. Reconnect USB to reset the head-unit session.

Version 0.12 uses padded IDs, server 1 and home 2, both with relative icon URLs. Check the listing against ETSI TS 103 544-9 sections 5.2 and 6.2. Test icon fetching, launch, then video separately. Validate requested IDs and session ownership before wider deployment. Inspect Rfb.java for transport, UsbCheck.java for the virtual display and Cast.java for consent-based sharing. ProtocolCheck.java and tests/Check.java are local tests only.
