# Video meetings

How video meetings work, and how to give each person their own meeting user. Applies to the
Android, iOS and desktop apps with the FusionPBX server.

## How it works

People on the same phone system who type the same room name meet with audio and video. The media
goes through a LiveKit server on the PBX; the apps never talk to each other directly.

1. The app asks the YeyoFone add-on on the PBX (`/app/yeyofone/api.php`, action `meeting_token`) for
   a pass. It signs in with the person's FusionPBX API key.
2. The add-on gives a 10-minute pass for **one room only**. It refuses people whose FusionPBX user
   has no extension.
3. The app joins `wss://sysinfos.co.uk:7443` with that pass.

The name shown in a meeting is the FusionPBX **username** plus the extension, for example
`pascal · 1001`. The room name is not case sensitive, and rooms are separate for each phone system.

The server needs these ports open, including at the hosting provider's firewall: TCP 7443,
TCP 7881 and UDP 7882. Install and remove it with `yeyofone-desktop/pbx/install-livekit.sh`
(dry run by default, `--apply`, `--rollback`).

## Names without a server change

While every device shares one meeting user (for example `meet1005`), LiveKit shows that user's
name for everybody. The apps work around it: after joining, and again whenever someone joins, each
app sends the account name it already has (for example "Sarah Ndion") over the LiveKit data channel
with the topic `name` (UTF-8 text, trimmed, at most 60 characters). Every app shows the announced
name on tiles, the stage, the participants list, chat and raised-hand badges, and falls back to the
participant's own LiveKit name when none arrived (an older app, or a web guest). Nothing on the PBX
changes. The name is self-declared, so it is a label, not proof of identity; separate meeting users
(below) are the way to get names the server vouches for.

## One meeting user for each person

Do not share one key between people: everyone would show the same name, and a lost phone would
mean changing the key everywhere. The example below is for the Samsung and extension 1001.
Repeat it for every extension.

### In FusionPBX

Sign in at `https://sysinfos.co.uk` as an administrator.

1. Go to **Accounts › Users** and click **Add**.
2. Enter a username and a strong password. The username is the name shown in meetings, so choose
   one you want people to see, for example `pascal`. Put the user in the group **user**, not an
   administrator group.
3. Click **Save**, then open the new user again.
4. Find **API Key**, click **Generate**, copy the key, and click **Save**. The key does not work
   until you save.
5. Go to **Accounts › Extensions**, open **1001**, add the new user under **Users**, and click
   **Save**.
6. Use one user for each person, and one extension for each user, so the name and extension in the
   meeting are correct.

### On each device

1. Open **Settings › Phone system** on the phone or the Mac.
2. If it shows a connection with a **Disconnect** button, tap **Disconnect** first.
3. Enter `https://sysinfos.co.uk` and that person's own key, then tap **Connect**.
4. Join a room. The tile should show the new name, for example `pascal · 1001`.

Never paste a key into chat or a document. Each person types their own on their own device.

## Afterwards

- **Lost phone or leaked key:** open that user in FusionPBX, click **Generate** again, save, and
  reconnect the device. Other people's keys keep working.
- **The shared test user:** during testing, one user (`meet1005`, extension 1005) was used on the
  Mac, the Samsung and the iPhone. Once everyone has their own user, regenerate its key or delete
  it.

## If it does not work

| What you see                                   | Likely cause                                              |
| ---------------------------------------------- | --------------------------------------------------------- |
| "Connect your phone system" or a key refused   | The key was not saved in FusionPBX, or was copied wrongly |
| "Meetings aren't set up"                       | LiveKit is not installed on the PBX, or its config is off |
| Permission error when joining                  | The user has no extension assigned                        |
| Joins but no video or sound                    | A hosting-provider firewall blocks 7443, 7881 or 7882     |
| Camera starts late on the Mac                  | Seen once after a rejoin; bring the window to the front   |
