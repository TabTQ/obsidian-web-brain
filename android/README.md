# Brain for Android

A phone app for your Obsidian web brain. It reaches the server over your tailnet,
pairs with a QR code, and keeps working offline: notes you opened stay readable and
captures wait in an outbox until the brain is reachable again.

## What's in it

| Module | What it does |
| --- | --- |
| `app` | Navigation, links from widgets and QR codes, the share target |
| `core:model` | The data the server sends, shared by every module |
| `core:network` | `BrainClient` for the server's `/api/v1` and live events, pairing links |
| `core:security` | Device key storage, encrypted with the Android Keystore |
| `core:data` | Repositories, offline cache, capture outbox, live updates |
| `core:designsystem` | Colours, type, shapes and shared components from the mockups |
| `feature:*` | Connect, Home, Search, Note, Capture, Settings, one screen each |
| `widgets` | Home screen quick capture widget and a Quick Settings tile |

## Build

You need JDK 17 and the Android SDK (Android Studio sets both up).

```
cd android
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`. Every push to the
`feature/android-app` branch also builds it in GitHub Actions; the APK is attached
to the run as `brain-debug-apk`.

Unit tests: `./gradlew testDebugUnitTest :core:model:test :core:network:test`.

## Make the brain reachable from your phone

1. Install Tailscale on the computer that runs the brain and on your phone, signed
   in to the same tailnet.
2. On the brain's computer, serve it over HTTPS inside the tailnet:
   ```
   tailscale serve --bg 3000
   ```
   Use the port your brain listens on. Tailscale prints an address like
   `https://my-pc.tailnet-name.ts.net`. Open it in the phone's browser once to check.
3. Open the web app at that tailnet address when you pair, because the pairing QR
   code carries the address the web app was opened at. If you opened it at
   `localhost`, type the tailnet address in the phone app instead.

The app only talks HTTPS, except to `localhost` and the emulator's `10.0.2.2` for
development.

## Pair the phone

1. In the web app open Settings, then Devices and access, then Pair a phone.
2. Pick a name and what the phone may do (read, write, or full).
3. In the app, tap Scan QR code and point it at the screen, or type the address
   and the six-digit code. The code works once and expires after ten minutes.

The phone gets its own key. You can rename it, change its access or revoke it from
the same page, and the app will show that it's been disconnected.
