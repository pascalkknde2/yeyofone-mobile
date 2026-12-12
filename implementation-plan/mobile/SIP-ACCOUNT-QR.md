# SIP account QR codes

On iOS and Android, open **SIP accounts**. Tap **+** for manual entry or the QR icon beside it to open the camera. Scan a code supplied by your SIP provider, review its settings, enter the account password, and tap **Save**.

A code can contain a SIP address such as `sips:1001@pbx.example` or a version 1 account profile:

```json
{
  "version": 1,
  "displayName": "Office",
  "username": "1001",
  "domain": "pbx.example",
  "registrar": "sips:pbx.example",
  "transport": "TLS",
  "port": 5061,
  "srtp": "REQUIRED"
}
```

To generate a QR code, copy [the example JSON file](sip-account-profile.example.json), replace the sample values with your provider’s settings, then paste the entire JSON object into the **Text** field of a QR generator and generate the image.

A version 1 profile requires the number `1` in `version`, plus `username` and `domain`. The display name defaults to the username. Transport defaults to UDP, and the default port is 5060 for UDP/TCP or 5061 for TLS. The supported SRTP policies are `DISABLED` and `REQUIRED`. TLS defaults to required SRTP. Keep passwords out of QR codes.

## Try a sample scan

Open this image on another screen and scan it from **SIP accounts**.

![Sample SIP account QR code](sip-account-example.png)

The editor should show username `4107`, domain `qr-check.example`, port `5071`, and TLS transport. Close the editor after checking the fields. The sample uses a reserved example domain.

On 5 December 2026, Apple Vision and the Android app’s ZXing decoder both read this image. The iOS parser produced the expected TLS draft, and both platforms passed their account QR parser tests. The QR button opened the scanner on a Samsung Galaxy A17. A full camera-to-editor check remains open. The isolated Android emulator stalled during app startup before it reached the scanner.
