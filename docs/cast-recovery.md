# Local casting recovery

The optional **Restore casting / 恢复投屏** row in Launcher settings reconnects Wi-Fi on the TV.
Use it when phones cannot discover the receiver after standby. It briefly interrupts networking;
opening the menu or waking the TV alone never triggers a reconnect.

On the investigated MiTV-ASTR0 (Android 11), reconnecting Wi-Fi restored SSDP multicast reception
after MediaTek `qmHandleRxReplay` drops. This is a recovery action, not a firmware fix or proof that
every future discovery failure has the same cause. A successful message means Wi-Fi reconnected;
confirm discovery and playback from the phone.

## Build and install

```sh
TV_HOST=192.168.1.34 TV_PACKAGE=com.ts.launcher CAST_RECOVERY_HELPER=1 launcher/build-and-install.sh
```

The helper uses application ID `<launcher package>.castrecovery`, is signed with the same key,
and has no app tile, boot receiver, wake listener, or accessibility service. Its exported service
requires a signature permission, so only apps signed with that key can request recovery.

Its target SDK is 28 because Android 10+ restricts `WifiManager.setWifiEnabled` for newer-target
ordinary apps. The main launcher stays on target 34. No root, remote ADB connection, router access,
or runtime permission grant is needed. This path is tested on Android 11; vendor restrictions on
other TVs can still deny it.

The foreground service waits for Wi-Fi to disable, leaves it off for three seconds, turns it back
on, then waits up to 30 seconds for a Wi-Fi connection and IP address. It refuses the operation when
Wi-Fi is off or the active connection is Ethernet. Repeated requests while running are ignored.
A persisted restore flag and service redelivery cover process loss during the offline interval.

To remove the capability, uninstall only `<launcher package>.castrecovery`; the settings row then
disappears when the menu is reopened.

## Verify on a TV

1. Open Launcher settings and navigate down from TV system settings to Restore casting with the
   remote. Opening/closing the menu should preserve the Wi-Fi connection.
2. Select Restore casting. Expect a short network interruption, followed by the reconnect message.
   Back/Home navigation during recovery must not prevent Wi-Fi from being enabled again.
3. Reopen the casting list in Douyin or Bilibili, select the TV and play a video. Test again during a
   naturally recurring fault to confirm the helper recovers that occurrence.
4. When Wi-Fi is intentionally disabled or Ethernet is active, recovery must leave networking alone.

## Source files

Paths below are relative to the repository root. Existing HDMI/theme work is unchanged.

| File | Purpose |
| --- | --- |
| `launcher/app/src/main/java/com/gathin/tvhome/CastRecovery.java` | Detect the signed companion, start recovery and show completion/error messages; marshal a framework ResultReceiver across app boundaries. |
| `launcher/app/src/main/java/com/gathin/tvhome/LauncherSettingsActivity.java` | Show the optional row and invoke recovery only when selected. |
| `launcher/app/src/main/res/layout/activity_launcher_settings.xml` | Place the remote-focusable recovery row after TV system settings. |
| `launcher/app/src/main/res/values/strings.xml` | English row and status text. |
| `launcher/app/src/main/res/values-zh-rCN/strings.xml` | Simplified Chinese row and status text. |
| `launcher/app/src/main/AndroidManifest.xml` | Declare companion package visibility and its signature permission. |
| `launcher/cast-recovery/build.gradle` | Build/sign the isolated target-28 compatibility app. |
| `launcher/cast-recovery/src/main/AndroidManifest.xml` | Declare Wi-Fi permissions and the signature-protected foreground service. |
| `launcher/cast-recovery/src/main/java/com/gathin/tvhome/castrecovery/RecoveryService.java` | Perform the state-driven disable/delay/enable/reconnect sequence; restore Wi-Fi after service redelivery. |
| `launcher/cast-recovery/src/main/res/values/strings.xml` | English helper notification text. |
| `launcher/cast-recovery/src/main/res/values-zh-rCN/strings.xml` | Simplified Chinese helper notification text. |
| `launcher/settings.gradle` | Register the optional companion module. |
| `launcher/build-and-install.sh` | Build/install the companion when `CAST_RECOVERY_HELPER=1`. |
| `.gitignore` | Exclude the companion's generated build directory. |
| `docs/cast-recovery.md` | Explain operation, installation, limitations and manual verification. |

## Verified on 2026-10-26

On MiTV-ASTR0 / Android 11, a live failure was captured before installation: multicast SSDP 0,
unicast SSDP 2, independent multicast 0/3 and unicast 3/3. Installing/restarting the launcher and
opening its settings left multicast at 0. After selecting the recovery row using D-pad Down/OK,
Wi-Fi reconnected without rebooting and multicast SSDP recovered to 2; independent multicast and
unicast were both 3/3. HOME remained `com.ts.launcher/com.gathin.tvhome.MainActivity`, and the helper
service finished. A shell-origin service request was denied by the signature permission.

The first device test exposed a cross-app Parcelable callback class-loading crash before Wi-Fi
was disabled. Converting the callback to a framework ResultReceiver fixed it; the successful device
run used the corrected APK. The 99 existing launcher JVM tests passed; the helper release lint
reported no errors (three advisory warnings). The user also confirmed that the phone could discover the TV and cast successfully. Wi-Fi-off/Ethernet guard and process-death redelivery are implemented but were not deliberately
forced on the live TV during this run.
