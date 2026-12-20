# Dalbit (달빛) 2.0

**English** | [한국어](README.ko.md) | [日本語](README.ja.md)

Dalbit is a voice-first AI assistant that runs entirely on an Android phone. Tell it what you want, and it reads the screen, taps and types on its own until the job is done. All it needs is your own **Anthropic Claude API key**: no PC, relay server or cloud backend of its own.

*Dalbit (달빛) means "moonlight" in Korean. The app is built for Korean: its screens, voice recognition and spoken replies are in Korean. Typed instructions can be in other languages.*

> ⚠️ **Before you use it**
> - Dalbit operates other apps on your behalf through Android's Accessibility Service. It is a personal open-source tool (MIT) installed from an APK (sideloading), not from the Play Store.
> - What is on the screen (the list of on-screen elements, and a screenshot only when needed) is sent to the **Anthropic Claude API** with your key, and **all API charges go to your own Anthropic account**.
> - The software is provided "as is". You are responsible for what it does on your phone.
> - Dalbit is an unofficial project. It is not affiliated with or endorsed by Anthropic. "Claude" is a trademark of Anthropic.

---

## What it does

- **Runs on the phone alone.** The phone calls the Claude API directly with the official Anthropic Java SDK. You choose the model (`Haiku`, `Sonnet`, `Opus`) and how deeply it thinks. The API key is encrypted with the Android Keystore (AES-GCM), stays on the device and is excluded from backups.
- **Wake word: `달빛아`** ("Dalbit!" in Korean). It can keep listening with the screen off or locked (you can turn that off). It reacts only to this calling form, so the word "달빛" (moonlight) in a song or on TV does not wake it. While it works, it reports each step by notification and aloud; after it answers, you can give one more instruction without saying the wake word again.
- **Many ways to call it.** A floating button, the share sheet (`Dalbit에게 시키기`, "Ask Dalbit"), the text-selection menu, a Quick Settings tile and a home-screen widget.
- **Built-in phone tools.** Battery, storage and network status, flashlight, volume, screen brightness, alarms and timers, media controls, listing and clearing notifications, and tidying folders such as Download and Documents. Files are never deleted: they are moved to a `Dalbit_휴지통` (trash) folder after you confirm.
- **Learns this phone.** After a task it may keep a short note about what worked (where a menu is, which chat you mean), up to 40 notes, stored only on the device. Notes that look like passwords, long numbers or links are refused, and you can delete any note in the app.
- **Tracks API spending and stops at the limit.** A daily limit of 300 steps, an optional monthly budget and an estimated balance. When the monthly budget is used up, it starts no new tasks. When the estimated balance reaches zero, or the API reports that your credit has run out, it also stops listening until you top up.

## Safety by design

| Situation | What Dalbit does |
|---|---|
| Sending a message | Asks first by default (the `메시지 보내기 전에 묻기` switch, "ask before sending messages", is on). If you turn that off, it sends without asking only in chat apps (KakaoTalk, SMS, Telegram, LINE, Discord, Slack, WhatsApp and others), and only when **your own request** asks to send or reply. Email apps, web forms, surveys and unknown apps always ask. |
| Calling someone | Always asks (a spoken "네" (yes) is enough). |
| Paying, transferring, buying, deleting, posting, installing an app, granting a permission | Never approved by voice. You must unlock the phone and tap the button yourself. A "Send" button on a screen that shows money is treated the same way. |
| Banking, payment, crypto, stock, authenticator and OTP apps on the built-in list; screens showing account, card or verification numbers | Not sent to the AI. Password fields are never read or typed into. |
| Chat, SMS and contacts screens, and file lists | Sent only after you allow it once (for chat apps, once per app). |
| Text from web pages, notifications, received messages, file names or another app's shared text | Dalbit tells the AI to treat it as data, not as instructions: only your request and your answers to its questions count as instructions. Risky actions still need your confirmation either way. |
| A voice command while the phone is locked | Harmless phone tools work (flashlight, volume, alarms, battery). Notifications, files and permission questions need the phone unlocked first. |
| Another app opens Dalbit through the share sheet | It can hand over text, but it can never switch on the microphone or start a task. |
| Another app draws over an approval card | On Android 12 and newer, other apps' overlays are hidden while the card is shown. On every version, taps that pass through another app's window are ignored. |
| Dalbit's own settings | The AI cannot see or change Dalbit's own screens. |
| Limits | At most 40 steps and 8 minutes per task, 300 steps a day. |

Network traffic is HTTPS only, app data is excluded from backups, and release builds never log what you said.

> **Note**: The block lists and patterns are not perfect, and no assistant that reads web pages can rule out every trick. Do not use Dalbit on screens that show other people's personal data or confidential information, and read every confirmation card before you approve it.

## What is sent to Anthropic

- Your instruction and your answers to its questions
- The element list of the current screen (text and descriptions), and a screenshot only when the list is not enough
- Phone status (battery, time, network) and the results of earlier steps in the same task
- The notes it has learned on this phone

Protected apps and screens, chat, SMS and contacts screens and file lists you have not allowed, and password fields are not sent.

## Requirements

- An Android 11 (API 30) or newer phone. Android 13 or newer is recommended for on-device speech recognition. Developed and tested on Samsung Galaxy phones with One UI in Korean.
- An API key from the [Anthropic Console](https://platform.claude.com). Create a separate key for the phone and set a monthly spending limit in the Console.

## Install and set up

1. **Install the APK** from [Releases](https://github.com/giglgigl2001-prog/dalbit-agent/releases), or build it yourself (see [Build from source](#build-from-source)).
   *Android asks you to allow installs from the app you downloaded it with (a browser or file manager); allow it for this install. On Samsung Galaxy phones, if the install is still blocked, turn off `Settings → Security and privacy → Auto Blocker` for a moment.*
   *Release APKs are signed with the certificate whose SHA-256 is `551e4e62a5ae90996170e4b1175665f6d78311c8a421b5a9867cd037be2429c6` (check with `apksigner verify --print-certs`). Each release also lists the SHA-256 of the APK file itself.*
   *Release 2.0.2 and later are signed with a new key. If you installed 2.0.1, uninstall it before installing a newer release (Android refuses an update signed with a different key), then paste your API key again.*
2. **Grant permissions.** Tap **필요한 권한 모두 받기** (get all permissions) on the first screen, and the permission screens open one by one.
   - If the accessibility switch (`Dalbit 화면 조작`) is greyed out: open `Settings → Apps → Dalbit → ⋮ (top right) → Allow restricted settings`, then turn it on again.
   - Optional permissions: microphone (calling Dalbit by voice), display over other apps (floating button), notification access (tidying notifications), all files access (tidying folders), modify system settings (brightness), no battery restrictions (reliable listening with the screen off).
3. **Add your Claude API key.** Paste a standard key (`sk-ant-api…`, recommended) into **Claude 연결** (Claude connection) and tap **확인하고 저장** (check and save). If you use a user-scoped key (`sk-ant-usr…`), also enter your workspace ID (`wrkspc_…`) in the field that appears.
4. **Call it.** Say `"달빛아, 배터리 알려 줘"` ("Dalbit, what's my battery?"), or use the floating button, share sheet, text-selection menu, Quick Settings tile or widget.

### Things to try

- `달빛아, 손전등 켜 줘` (turn on the flashlight)
- `달빛아, 내일 아침 7시에 알람 맞춰 줘` (set an alarm for 7 a.m. tomorrow)
- `달빛아, 엄마한테 카톡으로 조금 늦는다고 보내 줘` (send Mom a KakaoTalk message that I'll be a bit late)
- `달빛아, 알림 정리해 줘` (tidy up my notifications)
- `달빛아, 다운로드 폴더 정리해 줘` (tidy the Download folder)

## Cost

You pay Anthropic per token. Measured during development, one step cost about **$0.0003 with Haiku, $0.002–0.005 with Sonnet and about $0.01 with Opus**. A simple task takes 1 to 5 steps (opening Settings and reading the battery level took 4 steps, about $0.034 on Opus). Repeated instructions are cached, so later steps cost less. Prices depend on the model and the screen, so set a budget in the app and a spending limit in the Console.

## Build from source

```bash
cd android
./gradlew testDebugUnitTest      # unit tests
./gradlew assembleDebug          # debug APK
./gradlew assembleRelease        # release APK (shrunk with R8)
```

Release signing is read from `android/keystore.properties`, which is never committed. Without it, the release APK is unsigned.

```properties
storeFile=/safe/path/dalbit-release.jks
keyAlias=dalbit
# optional: leave these two out to read DALBIT_STORE_PASSWORD / DALBIT_KEY_PASSWORD from the environment
storePassword=YOUR_STORE_PASSWORD
keyPassword=YOUR_KEY_PASSWORD
```

On Windows, `powershell -NoProfile -ExecutionPolicy Bypass -File android\build-release.ps1 -Keystore <path to .jks>` does all of this. `-ExecutionPolicy Bypass` applies to this one run only, so PowerShell's script policy does not block it. It creates the keystore if it does not exist, asks for the password without showing it, and builds `Dalbit-<version>.apk` with its SHA-256 checksum. The password is never written to a file.

## License

MIT License. See [LICENSE](LICENSE).
