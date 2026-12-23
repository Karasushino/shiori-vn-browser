# 栞 Shiori

A small Android TV and phone browser for web ports of visual novels. No games are included.

## Install
Download `shiori.apk` from the [latest release](../../releases/tag/latest) and sideload it.

## Controls
| Action | TV remote | Phone |
| --- | --- | --- |
| Move cursor | D-pad (tap to nudge, hold to glide) | Touch the page |
| Click | OK (hold and move to drag) | Tap |
| Back | Back (previous page, then the shelf) | Back |
| Menu | Hold Back, or Menu | Two-finger tap |
| Scroll wheel | Channel up / down | Swipe |
| Edit a shelf entry | Hold OK | Long press |

Auto-hide fades the cursor out when it stops moving; clicking does not bring it back. The menu can also keep it always visible or hidden.

## Sending your shelf to the TV
Both devices must be on the same network.
1. On the TV choose **Add from phone**. It shows a QR code, an address and a PIN.
2. Scan the code with the phone camera. Add one link on the page, or tap **Send my whole shelf**.

Without scanning, use **Send to TV** in Shiori and type the address and PIN.

This sends addresses, titles and cover links. It does not send saves or screenshot covers.
The TV only listens while that screen is open. The connection is not encrypted.

## Saves
Saves stay in the app's WebView storage. Uninstalling or clearing the app's data deletes them.
Removing a shelf entry does not.

### Save backup
Shiori copies each game's **localStorage** into the app's files when you leave, open the menu, and
every 30 seconds. If the site's storage is later empty, it offers to restore. The menu can also restore
the latest copy or the one from an earlier session.

It does not cover IndexedDB, game files, uninstalling or **Clear data**.

## Signing
Android only installs an update signed with the same key as the installed app. Add two repository
secrets (Settings > Secrets and variables > Actions):

- `SIGNING_KEYSTORE_B64`: base64 of a keystore with the key alias `shiori`
- `SIGNING_PASSWORD`: its password (used for both store and key)

```
keytool -genkeypair -keystore shiori.jks -alias shiori -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 shiori.jks
```
Keep the keystore private and backed up.
