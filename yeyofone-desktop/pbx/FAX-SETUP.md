# YeyoFone outbound fax

The mobile app uploads a PDF or TIFF to `/app/yeyofone/api.php` with action
`fax_send`. The add-on validates the user's `fax_send` permission, turns the
document into a 1728-pixel-wide Group 3 TIFF with Ghostscript (a TIFF upload is
made into a PDF first with `tiff2pdf`), and inserts a `waiting` record into
FusionPBX's normal fax queue. The FusionPBX fax queue worker then originates the
call through FreeSWITCH and runs `txfax`. T.38 and codec choice follow the PBX's
own fax settings.

## PBX prerequisites

- Create a FusionPBX fax extension and assign it to the user.
- Grant `fax_extension_view`, `fax_inbox_view`/`fax_sent_view`, and `fax_send`.
- Install and enable the FusionPBX fax queue service.
- Ensure FreeSWITCH has `mod_spandsp` and the `txfax` application available.
- Install Ghostscript and, for TIFF uploads, `tiff2pdf` (Debian package
  `libtiff-tools`).
- Allow uploads of 20 MB: PHP `upload_max_filesize` and `post_max_size`, and the
  web server's request body limit. PHP's own default is 2 MB.
- Reinstall the add-on after updating `yeyofone/api.php`:

```sh
./install-yeyofone-api.sh
```

The app does not send fax media directly and therefore does not need T.38 or
UDPTL support in PJSIP. Test with a real destination after confirming the
FreeSWITCH fax queue is processing `waiting` records.
