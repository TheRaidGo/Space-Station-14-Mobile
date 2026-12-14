# SS14 Launcher — Android (Kotlin)

A native Android port of the [Space Station 14 launcher](https://github.com/space-wizards/SS14.Launcher),
written from scratch in Kotlin with Jetpack Compose. It mirrors the real launcher's
network behaviour against the official Space Wizards endpoints.

## What it does

- **Server browser** — pulls the live server list from the SS14 hub
  (`https://hub.spacestation14.com/api/servers`) and per-server details from
  `api/servers/info`, with search by name / address / map.
- **News** — reads the official news feed (`post/index.xml`).
- **Account** — logs in against `auth.spacestation14.com`, stores the token locally
  in DataStore, pings/refreshes it, and can log out.
- **Engine manager** — resolves a server's advertised engine version from the
  Robust build manifest, downloads the correct platform archive, verifies its
  SHA-256 and safely extracts it into app storage.
- **Playable surface + touch controls** — “Play in launcher” opens a full-screen
  game surface (WebView) with an on-screen **WASD joystick**, a look pad and
  action buttons (LMB/RMB, E, R, Q, Shift, Tab, Jump). Keyboard/mouse/pointer
  events are injected into the page; the soft keyboard can be summoned for chat.
- **Connect hand-off** — builds an `ss14://` / `ss14s://` URI and hands it to an
  installed SS14 client (or any handler) via an Android `ACTION_VIEW` intent.

### A note on "native port"

RobustToolbox / the desktop SS14 client has no official Android runtime, so the
Windows/game binary cannot be executed natively on a phone by any Java/Kotlin
launcher. This project therefore ships a **native launcher plus a playable game
surface**:

- All real launcher features (hub, auth, news, build download) run natively.
- “Play in launcher” hosts a full-screen **WebView game surface** with the touch
  overlay. Point it (Settings → *Game surface*) at any web-hosted build or
  remote-play/streaming client; `{connect}` is replaced with the selected
  server’s `ss14://` address.
- “Open in SS14 client” still hands the `ss14://` URI to an installed handler.

To run the *actual desktop SS14 client* on Android you need a compatibility
layer (e.g. an emulator such as Winlator) or game streaming (Moonlight/Steam
Link). Such a client can be embedded as the game-surface target, and the touch
overlay is designed to drive it.

## Project layout

```
app/src/main/java/dev/spacestation14/launcher/
├── Config.kt                 # all real SS14 endpoints
├── SS14Application.kt        # creates the AppContainer
├── MainActivity.kt
├── di/AppContainer.kt        # manual dependency wiring
├── data/
│   ├── api/                  # HubApi, AuthApi, RobustApi, NewsApi (OkHttp)
│   ├── model/Models.kt       # kotlinx.serialization DTOs
│   ├── local/                # DataStore: settings + auth token
│   └── repo/                 # ServerRepository, AccountRepository
├── engine/EngineManager.kt   # download + SHA-256 verify + unzip
└── ui/
    ├── LauncherApp.kt        # nav + bottom bar
    ├── theme/Theme.kt        # Material 3 theme
    ├── game/                 # GameActivity, WebView surface, touch controls
    ├── components/Common.kt
    └── screens/              # Servers, ServerDetail, News, Account, Settings
```

## Building

Requirements: **JDK 17** and **Android SDK Platform 34** (via Android Studio
Hedgehog or newer recommended).

```powershell
# from D:\git\SS14LauncherAndroid
.\gradlew.bat assembleDebug
```

The APK is produced at
`app\build\outputs\apk\debug\app-debug.apk`.

If you build from the command line, make sure `local.properties` points at your
SDK, e.g.:

```properties
sdk.dir=C\:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
```

Or simply open the `D:\git\SS14LauncherAndroid` folder in Android Studio and
press **Run**.

## Endpoints mirrored from SS14.Launcher

| Purpose        | URL |
| -------------- | --- |
| Auth           | `https://auth.spacestation14.com/` |
| Hub / servers  | `https://hub.spacestation14.com/api/servers` |
| Server info    | `https://hub.spacestation14.com/api/servers/info?url=…` |
| Robust builds  | `https://robust-builds.cdn.spacestation14.com/manifest.json` |
| Robust modules | `https://robust-builds.cdn.spacestation14.com/modules.json` |
| News feed      | `https://spacestation14.com/post/index.xml` |

## Documentation

- [`models.md`](models.md) — архитектура, пайплайн запуска, Wayland-композитор,
  инварианты и правила работы с проектом.
- [`THIRD_PARTY.md`](THIRD_PARTY.md) — сторонние компоненты и их лицензии.

## License

This project is licensed under the **GNU Affero General Public License v3.0 or
later** — see [`LICENSE`](LICENSE).

The launcher interfaces with Space Station 14 and its MIT-licensed launcher for
interoperability; the Wayland compositor is derived from Omalauncher (MIT) and
that notice is preserved in [`THIRD_PARTY.md`](THIRD_PARTY.md).