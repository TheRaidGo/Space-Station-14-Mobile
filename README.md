# Space Station 14 Mobile — Android (Kotlin)

<p align="center">
  <img src="art/ss14-icon.png" alt="Space Station 14" width="128" />
</p>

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
- **Native Linux client** — downloads a `proot` rootfs (Ubuntu 24.04), SDL3 and
  the .NET runtime, installs the server's RobustToolbox `linux-arm64` build and
  content, then runs the real `Robust.Client.dll` inside the phone.
- **In-process Wayland compositor** — the guest renders through SDL3/Wayland into
  an in-process compositor (`wl/`) that blits `wl_shm`/dma-buf buffers into an
  Android `SurfaceView`. Touch controls sit on top: WASD joystick, look pad,
  LMB/RMB and action buttons, plus a customizable in-game keyboard (EN/RU) with a
  Gboard-style symbols tab (`?123`, `=\<`), a settings tab (`⚙`) for key size,
  key/panel opacity, colour themes, one-handed layout, enabled layouts and voice
  dictation, and a toggle key that closes the keyboard.
- **Connect hand-off** — builds an `ss14://` / `ss14s://` URI and hands it to an
  installed SS14 client (or any handler) via an Android `ACTION_VIEW` intent.

### How it runs

- The launcher UI (hub, auth, news, engine/content download) is native Kotlin.
- The game is the **actual Linux SS14 client**, executed with `proot` in an
  Ubuntu rootfs. `X11/VNC has been removed`; the only display backend is the
  built-in Wayland compositor.
- The compositor advertises `wl_shm` and `zwp_linux_dmabuf_v1`; linear,
  CPU-mappable dmabuf planes are read into the same pixel store as shm, and
  anything unsupported is refused with `failed` so clients fall back to `wl_shm`.
  It never needs a kernel DRM node.
- GPU acceleration is optional and detected per device:
  - **Adreno 6xx+**: Turnip (Vulkan) + Zink;
  - **Mali**: PanVK-kbase (Vulkan) + Zink;
  - everything else (PowerVR, Xclipse, older Adreno/Mali): llvmpipe.
  The driver is probed (`eglinfo`) and the launcher falls back to software if the
  probe fails.
- **Languages**: English is the default for non-Russian devices; Russian is
  selected automatically on Russian phones. Settings → Language switches
  System / English / Русский. Settings → In-game keyboard (or the `⚙` key in the
  keyboard itself) customizes key size, key/panel opacity, colour theme,
  one-handed layout, which layouts (EN/RU) are available and voice dictation,
  which pastes Android speech-recognition text into the game. The keyboard also
  has a Gboard-style symbols tab (`?123`, `=\<`, `ABC`).
- **Performance**: Settings → Performance mode only drops audio, TTS, the FPS
  counter and heavy effects (soft shadows, blur, AO, HQ parallax, particles); it
  no longer forces software rendering. The renderer is chosen separately by the
  GPU acceleration switch, so a device with a good GPU keeps it while the effects
  are off. `wlbridge` uses ARM NEON for shm pixel conversion and a 4-thread
  parallel blit for large dirty rects; content blobs download in parallel.
- **GPU composition**: Settings → GPU composition composes on the GPU with
  EGL/GLES and imports the guest's dma-buf frames as external textures
  (`EGL_EXT_image_dma_buf_import`), so importable frames are never copied on the
  CPU. A plane is only treated this way when the driver confirms it is
  importable; everything else keeps the `wl_shm`/CPU path, and the CPU blit
  remains the fallback if the GL context cannot be created. Experimental and off
  by default; only active when the client actually presents dma-buf.
- The launcher follows the system orientation (auto-rotate in both directions); GameActivity runs in
  its own task in sensor landscape.

### GPU support

| GPU | Driver | Status |
| --- | --- | --- |
| Qualcomm Adreno 6xx/7xx/8xx | Turnip + Zink | hardware |
| ARM Mali (Valhall/Immortalis, many Bifrost) | PanVK-kbase + Zink | hardware |
| Google Tensor, Exynos (Mali) | PanVK-kbase + Zink | hardware |
| Adreno 5xx and older | — | software (llvmpipe) |
| PowerVR / Xclipse / other | — | software (llvmpipe) |

Only the two open Vulkan drivers can be used inside `proot`; proprietary Android
GPU blobs are not usable there. The software path always works.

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
├── linux/                    # proot rootfs, apt, GPU drivers, content, launch
├── wl/                       # in-process Wayland compositor + SurfaceView host
├── audio/AudioBridge.kt      # PulseAudio pipe-sink -> AudioTrack
├── i18n/Strings.kt           # English/Russian strings, system-language resolution
└── ui/
    ├── LauncherApp.kt        # nav + bottom bar
    ├── theme/Theme.kt        # Material 3 theme
    ├── game/                 # GameActivity, Wayland surface, touch controls
    ├── components/Common.kt
    └── screens/              # Servers, ServerDetail, News, Account, Settings, Linux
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