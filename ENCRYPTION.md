# Call encryption

How YeyoFone calls are encrypted, and how to set up a new number. Applies to the Android, iOS and
desktop apps with the FusionPBX server.

## How it works

A call has two parts, each protected separately:

| Part       | What it carries                       | Protection             |
| ---------- | ------------------------------------- | ---------------------- |
| Signalling | Login, who is calling whom, ringing   | **TLS**, port 5061     |
| Audio      | The voices                            | **SRTP**               |

The keys for the audio are exchanged inside the signalling (a method called SDES), so SRTP is only
safe when TLS is on. That is why the apps allow **Require SRTP** only with TLS. With it on, a call
fails rather than sending unencrypted audio.

A call is two separate legs, each encrypted to the PBX:

```
Caller  ══ TLS + SRTP ══  PBX  ══ TLS + SRTP ══  Callee
```

**This is not end-to-end encryption.** The PBX decrypts the audio and encrypts it again, so it (and
anyone who controls it) can listen to or record calls.

## Set up a new number (example: 1010)

### 1. Create the extension

In FusionPBX, create the extension with a long, random password.

### 2. Add the account in the app

| Setting   | Value                                                                              |
| --------- | ---------------------------------------------------------------------------------- |
| Server    | `sysinfos.co.uk`                                                                   |
| Transport | TLS                                                                                |
| Port      | 5061                                                                               |
| SRTP      | On (desktop: **Require encrypted audio (SRTP)**; phones: **Require SRTP media**)   |

Save and wait for **Registered**.

### 3. Make the PBX encrypt calls to the number

Without this, other phones cannot ring it: the PBX offers unencrypted audio and the app refuses it
(SIP error 488). The script is [`yeyofone-desktop/pbx/enable-extension-srtp.sh`](yeyofone-desktop/pbx/enable-extension-srtp.sh).

Do step 2 first: the script may need the number to be registered.

From your Mac, in `yeyofone-desktop/pbx`, copy it to the PBX:

```bash
scp enable-extension-srtp.sh root@sysinfos.co.uk:/root/
```

Then on the PBX:

```bash
./enable-extension-srtp.sh 1010            # dry run: shows the change and registered devices
./enable-extension-srtp.sh --apply 1010    # make the change
```

To undo the latest `--apply`:

```bash
./enable-extension-srtp.sh --rollback
```

The script adds `rtp_secure_media=true` to the extension's dial string, which affects only calls
**to** that extension. Backups are kept in `/root/extension-srtp-backup/` on the PBX.

### 4. Test both directions

Call the number, and call from it. The call screen should say **Encrypted**.

## Watch out for

- **Every device on the number must support SRTP.** After step 3, an old desk phone or another app
  without it stops ringing.
- **Outside numbers:** the leg from the PBX to the phone provider is not covered by these settings,
  and may be unencrypted.
- **Recordings and voicemail** stored on the PBX or your devices are not protected by TLS or SRTP.

## Current state (2026-12-19)

Step 3 has been applied to extensions 1001, 1003, 1005 and 1008. Encrypted calls were confirmed
between the iPhone (1008) and Samsung (1001) in both directions, between the desktop app (1005) and
the Samsung in both directions, and from the desktop app to the Android app on 1003.
