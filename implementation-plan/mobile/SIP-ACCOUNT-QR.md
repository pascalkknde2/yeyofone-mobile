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

A version 1 profile requires `username` and `domain`. The display name defaults to the username. Transport defaults to UDP, and the default port is 5060 for UDP/TCP or 5061 for TLS. The supported SRTP policies are `DISABLED` and `REQUIRED`. TLS defaults to required SRTP. Keep passwords out of QR codes.
