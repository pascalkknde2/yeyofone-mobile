# SIP account QR codes

On iOS and Android, open **SIP accounts**. Tap **+** for manual entry or the QR icon beside it to open the camera. Scan a code supplied by your SIP provider, review its settings, enter the account password, and tap **Save**.

A code can contain a SIP address such as `sips:1001@pbx.example` or a version 1 account profile:

```json
{
  "version": 1,
  "displayName": "Pascal Kankonde",
  "username": "1001",
  "domain": "pbx.example",
  "registrar": "sips:pbx.example",
  "transport": "TLS",
  "port": 5061,
  "srtp": "REQUIRED"
}
```

The example above uses TLS, so the provider must listen on a TLS port (5061 by default). If your PBX offers only UDP or TCP on port 5060, as a default FusionPBX/FreeSWITCH install does, use a plain profile instead. This one, also in [sip-account-profile-tcp.example.json](sip-account-profile-tcp.example.json), registered a real extension from the Android app over TCP:

```json
{
  "version": 1,
  "displayName": "Nathan Ndion",
  "username": "1004",
  "domain": "pbx.example",
  "registrar": "sip:pbx.example",
  "transport": "TCP",
  "port": 5060,
  "srtp": "DISABLED"
}
```

A `sip:` registrar goes with UDP or TCP; a `sips:` registrar needs TLS. SRTP can only be `REQUIRED` with TLS.

To generate a QR code, copy [the example JSON file](sip-account-profile.example.json), replace the sample values with your provider’s settings, then paste the entire JSON object into the **Text** field of a QR generator and generate the image.

A version 1 profile requires the number `1` in `version`, plus `username` and `domain`. The display name defaults to the username. Transport defaults to UDP, and the default port is 5060 for UDP/TCP or 5061 for TLS. The supported SRTP policies are `DISABLED` and `REQUIRED`. TLS defaults to required SRTP. Keep passwords out of QR codes.

## Try a sample scan

Open this image on another screen and scan it from **SIP accounts**.

![Sample SIP account QR code](sip-account-example.png)

The editor should show username `4107`, domain `qr-check.example`, port `5071`, and TLS transport. Close the editor after checking the fields. The sample uses a reserved example domain.

On 5 December 2026, Apple Vision and the Android app’s ZXing decoder both read this image. The iOS parser produced the expected TLS draft, and both platforms passed their account QR parser tests. The QR button opened the scanner on a Samsung Galaxy A17. A full camera-to-editor check was still open then (the 16 December check below closes it on Android). The isolated Android emulator stalled during app startup before it reached the scanner.

On 16 December 2026 the TCP profile above (with a real extension and domain) was turned into a QR image, which Apple Vision decoded byte for byte. The iOS and Android parsers produced the same TCP draft with port 5060 and SRTP off. The Android app saved an account with those settings and the password, registered over TCP (the PBX listed it as `Registered(TCP)`), and the test account was then deleted. That account's editor was filled in by hand, so it covered saving and registering, not the camera scan.

Later the same day, the Samsung Galaxy A17's camera scanned that QR image from a Mac screen. The Android app opened Add account with display name, username, domain, registrar, TCP, port 5060 and SRTP off filled in, and the password blank. The draft was not saved. The iPhone's camera scan is recorded below.

## Try the TCP sample

This code holds the TCP profile above, so it matches a PBX that offers UDP or TCP on port 5060. Scan it from **SIP accounts** the same way.

![Sample TCP SIP account QR code](sip-account-tcp-example.png)

The editor should show display name `Nathan Ndion`, username `1004`, domain `pbx.example`, registrar `sip:pbx.example`, port `5060`, TCP transport and SRTP off, with the password blank. The sample uses a reserved example domain, so it will not register. Close the editor after checking the fields.

On 17 December 2026 an iPhone 13 Pro Max scanned this TCP sample image from a Mac screen. The iOS app opened Add account with display name `Nathan Ndion`, username `1004`, authentication username `1004`, domain `pbx.example`, registrar `sip:pbx.example`, port `5060` and TCP selected, and the password blank. The SRTP checkbox was below the part of the screen that was captured. The draft was not saved. The Android camera has so far scanned the real-domain code above, not this image.
