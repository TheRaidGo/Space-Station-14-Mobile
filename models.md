# models.md — база работы с SS14 Mobile Launcher

Документ описывает, как устроен проект, из каких слоёв он состоит, как проходит
путь «нажал Play → в игре», и какие правила нужно соблюдать, чтобы ничего не
сломать. Если меняешь код — сначала прочитай разделы **Пайплайн запуска**,
**Wayland-композитор** и **Правила/инварианты**.

---

## 1. Что это за проект

Нативный Android-лаунчер Space Station 14 (Kotlin + Jetpack Compose), который
**не просто** открывает браузер/стрим, а запускает настоящий десктопный клиент
SS14 внутри телефона:

1. Скачивает `proot` и rootfs Ubuntu 24.04 (aarch64).
2. Доустанавливает пакеты (apt), SDL3, .NET runtime.
3. Скачивает сборку движка RobustToolbox `linux-arm64` под версию сервера и
   контент сервера (zip или manifest-протокол).
4. Запускает `Robust.Client.dll` через `proot` в rootfs.
5. Показывает окно клиента через собственный in-process Wayland-композитор
   (`wl/`): клиент рисует в `wl_shm`, композитор блитит пиксели в `SurfaceView`.
6. Сверху — сенсорное управление (виртуальный стик, кнопки, чат).

UI-часть (сервер-браузер, новости, аккаунт, настройки) — обычный Compose,
работает с официальными эндпоинтами Space Wizards.

---

## 2. Карта модулей

```
app/src/main/java/dev/spacestation14/launcher/
├── Config.kt                 # URL-ы официальных эндпоинтов, preferredPlatforms
├── MainActivity.kt           # точка входа + autolaunch по intent
├── SS14Application.kt        # создаёт AppContainer
├── di/AppContainer.kt        # ручной DI: api, repo, engine, linux, wl, controller
│
├── data/
│   ├── api/                  # HubApi, AuthApi, RobustApi, NewsApi (OkHttp)
│   ├── model/Models.kt       # DTO + ResolvedBuild, хелперы ServerStatus
│   ├── local/                # SettingsStore (DataStore), AuthStore
│   └── repo/                 # ServerRepository, AccountRepository
│
├── engine/EngineManager.kt   # resolve/скачивание/распаковка движка, SHA-256
│
├── linux/
│   ├── Distro.kt             # описание rootfs (Ubuntu 24.04, URL)
│   ├── GpuDetector.kt        # Mali / Adreno / Software
│   └── LinuxEnvironment.kt   # ★ proot, rootfs, apt, GPU, контент, launch
│
├── launch/LaunchController.kt# ★ оркестратор пайплайна + состояние UI
│
├── wl/                       # ★ собственный Wayland-композитор
│   ├── WaylandServer.kt      # сокет, globals, клиенты, output, кадры
│   ├── Wire.kt               # маршалинг протокола (Args/Event)
│   ├── Client.kt             # соединение, диспетчеризация, очередь событий
│   ├── Compositor.kt         # wl_surface/wl_shm/wl_subsurface, PixelStore
│   ├── Dmabuf.kt             # zwp_linux_dmabuf_v1, линейные plane -> GuestBuffer (CPU mmap или GPU-импорт)
│   ├── Gpu.kt                # флаг GPU-композиции (пропуск CPU-копии импортируемых dma-buf)
│   ├── XdgShell.kt           # xdg_wm_base/toplevel/popup, decorations
│   ├── Seat.kt               # wl_seat/pointer/keyboard/touch/output
│   ├── Input.kt              # фокус, клавиши, указатель, тач, text-input
│   ├── TextInput.kt, Clipboard.kt, Keymap.kt, Keys.kt
│   ├── WindowRenderer.kt     # сборка слоёв и блит в Android Surface
│   ├── BufferDamage.kt       # учёт «какой Android-буфер что не видел»
│   ├── WlWindowView.kt       # SurfaceView-хост одного toplevel
│   ├── WlServer.kt           # обёртка: один сервер + один активный toplevel
│   └── WaylandOutput.kt      # внутреннее разрешение из настройки WxH
│
├── audio/AudioBridge.kt      # PulseAudio pipe-sink -> Android AudioTrack
├── i18n/Strings.kt           # EN/RU строки + выбор языка (LocalStrings/I18n)
│
└── ui/
    ├── LauncherApp.kt        # nav + bottom bar + открытие GameActivity
    ├── screens/              # Servers, ServerDetail, Home, News, Account, Settings, Linux
    ├── game/                 # GameActivity, TouchControls, WlInput, GameInput
    └── components/           # Common, LaunchOverlay, Ss14Controls
```

```
app/src/main/cpp/             # нативный мост Wayland -> Android
├── CMakeLists.txt
├── wlbridge.c                # AF_UNIX, SCM_RIGHTS, mmap, CPU-блит (RGBA), ANativeWindow
└── wlgl.c                    # EGL/GLES: импорт dma-buf (EGL_EXT_image_dma_buf_import) и вывод
```

Корень: `build.gradle.kts`, `app/build.gradle.kts` (minSdk 26, targetSdk 28,
только `arm64-v8a`, CMake `-DANDROID_STL=none`).

---

## 3. Пайплайн запуска (LaunchController)

`LaunchController.start(address, title)` → `runPipeline(address)`.
Стадии видны в оверлее (`LaunchOverlay`) и в `UiState.stages`:

| # | Стадия | Что делает |
|---|--------|-----------|
| 0 | Информация о сервере | `ServerRepository.serverInfo`, берёт build/auth |
| 1 | proot | `LinuxEnvironment.installProot` (ассеты `linux/proot`) |
| 2 | rootfs | `installDistro(UBUNTU_2404)` — tar.gz + конфиг |
| 3 | Пакеты | `installPackages` → `apt-get` (маркер `.packages-installed`) |
| 4 | GPU | `GpuDetector.detect()`, `configureGpu`, при Wayland+GPU — `ensureGpuStack` |
| 5 | Движок | `EngineManager.resolve/install` (`linux-arm64`) |
| 6 | Контент | `prepareClient` → `syncClient`, manifest/zip, SDL3, .NET |
| 7 | Запуск | `wlServer.start()`, keymap, аудио, `LinuxEnvironment.launch` |

Ключевые детали:

- Команда клиента собирается строкой и **сохраняется** в `SettingsStore.launchCommand`
  через `setLaunchCommand` (используется для отладки/повторов).
- `{connect}` подставляется в `launch()` как `shQuote(connectUri)`.
- После старта процесса ждём `delay(2500)` и только потом `_gameStarted` → UI
  открывает `GameActivity` (единственный display-бэкенд — Wayland).
- Когда процесс клиента завершается: `gameActive=false`, закрывается GameActivity,
  возвращается лаунчер, при необходимости стартует следующий сервер.
- Смена сервера на лету: `killGame()` → в `finally` пайплайна берётся
  `pendingAddress` и запускается заново.

### Где что хранится

`context.filesDir`:

```
files/engines/<version>/<platform>/        # движок (.complete — маркер)
files/linux/proot/                         # бинарь proot + libtalloc, libandroid-shmem
files/linux/rootfs/                        # Ubuntu
files/linux/rootfs/root/ss14/              # движок+контент клиента
files/linux/rootfs/root/.ss14-blobs/       # кэш блобов контента
files/linux/tmp/                           # монтируется как /tmp (XDG, аудио)
files/linux/tmp/xdg/wayland-0              # unix-сокет Wayland (bind в /tmp)
files/linux/tmp/ss14-audio.fifo            # PCM FIFO для AudioBridge
```

Маркеры/идентификаторы: `.distro`, `.distro-installed`, `.packages-installed`,
`.content-hash`, `engines/.../.complete`, `profileInstalled`.

---

## 4. Linux-слой (proot) — `LinuxEnvironment`

Всё исполняется через `proot`, rootfs — Ubuntu. Команда строится в
`buildProotCommand(inner, extraEnv, fakeRoot)`:

```
proot --link2symlink [-0] -r <rootfs> \
  -b /dev -b /proc -b /sys -b /dev/urandom:/dev/random -b <tmp>:/tmp \
  -w /root /usr/bin/env -i HOME=/root PATH=... TERM=... LANG=C.UTF-8 \
  [extraEnv...] <inner...>
```

- `-0` (fake root) включён для установки/подготовки, **выключен для запуска игры**
  для запуска игры (`fakeRoot = false`).
- Переменные proot на хосте: `LD_LIBRARY_PATH=prootDir`, `PROOT_TMP_DIR`,
  `PROOT_NO_SECCOMP=1`, `PROOT_LOADER=libproot-loader.so`, `TMPDIR`.
- `exec()` читает stdout+stderr процесса и отдаёт построчно в лог оверлея и
  `Log.i("SS14Linux", ...)`.

### Окружение запуска (`launch`)

Базовые: `DOTNET_ROLL_FORWARD=LatestMajor`, `SDL_AUDIODRIVER=dummy`,
`ALSOFT_DRIVERS=pulse|null`.

Wayland:
```
XDG_RUNTIME_DIR=/tmp/xdg
WAYLAND_DISPLAY=wayland-0
SDL_VIDEODRIVER=wayland
```

GPU-ускорение (`wayland && gpuAcceleration && PANVK_ZINK`, и `ensureGpuStack`):
```
LIBGL_ALWAYS_SOFTWARE=0
GALLIUM_DRIVER=zink
MESA_LOADER_DRIVER_OVERRIDE=zink
MESA_VK_WSI_DEBUG=sw                 # Vulkan WSI -> wl_shm, без dmabuf
LIBGL_DRIVERS_PATH=/usr/local/omalauncher-mesa/lib/dri
__EGL_VENDOR_LIBRARY_FILENAMES=/usr/local/share/glvnd/egl_vendor.d/50_mesa.json
VK_ICD_FILENAMES=/usr/local/share/vulkan/icd.d/panfrost_icd.aarch64.json
VK_DRIVER_FILES=тот же ICD
LD_LIBRARY_PATH=/usr/local/omalauncher-mesa/lib:/usr/local/lib64
```

Софтверный рендер: `LIBGL_ALWAYS_SOFTWARE=1`, `GALLIUM_DRIVER=llvmpipe`,
`MESA_GL_VERSION_OVERRIDE=4.5`, `MESA_GLSL_VERSION_OVERRIDE=450`.

> **Важно:** окружение также пишется в `/etc/profile.d/ss14-gpu.sh`, но
> фактически клиент получает его напрямую через `env -i ... KEY=VALUE`.
> Не полагайся на profile.d при отладке — смотри реальную строку `exec:` в логе.

### GPU-стек

`ensureGpuStack` ставит:
- `libvulkan_panfrost.so` (PanVK-kbase, glibc) → `/usr/local/lib64`
- `libSPIRV-Tools.so` → `/usr/local/lib64`
- wayland-клиент/egl/cursor → `/usr/local/lib64`
- ICD json → `/usr/local/share/vulkan/icd.d/panfrost_icd.aarch64.json`
- EGL vendor json → `/usr/local/share/glvnd/egl_vendor.d/50_mesa.json`
- распаковывает `mesa/mesa-zink.tar.xz` в `/usr/local/omalauncher-mesa`

`mesa-zink.tar.xz` — **пропатченная Mesa** (как в omalauncher). Патч
`egl-wayland-keep-zink-on-shm` критичен: без него при Wayland без dmabuf Mesa
сбрасывает Zink и shm-буфер остаётся **чёрным**, хотя клиент жив. Не заменяй
этот архив на стоковую Mesa.

---

## 5. Wayland-композитор

### Зачем свой

Клиент SS14 = .NET + SDL3 + OpenGL. На Android нет Wayland-сервера, поэтому
`wl/` реализует минимально достаточный протокол, а `wlbridge.c` превращает
`wl_shm`-буферы в пиксели Android-поверхности.

### Поток данных

```
SDL3 client ──unix socket──> WaylandServer (Kotlin, threads)
   wl_shm buffer (fd, mmap) ──storeCopy──> PixelStore (RGBA, native heap)
   commit ──> WindowRenderer.requestFrame()
   render thread ──> ANativeWindow_lock
                       windowClear (фон)
                       windowBlit (PixelStore -> Surface)
                     ANativeWindow_unlockAndPost
                 ──> SurfaceView на экране
```

### Глобалы (что объявляем клиенту)

`wl_compositor`, `wl_subcompositor`, `wl_shm`, `wl_output`, `wl_seat`,
`wl_data_device_manager`, `xdg_wm_base`, `zxdg_decoration_manager_v1`,
`zwp_text_input_manager_v3`, `org_kde_kwin_server_decoration_manager`.

`zwp_linux_dmabuf_v1` **не** объявляется намеренно: композитор софтверный, весь
путь идёт через `wl_shm`. Именно поэтому в GPU-режиме обязателен
`MESA_VK_WSI_DEBUG=sw`.

### Потоки

- `wl-accept` — accept() новых клиентов.
- `wl-client-<fd>` — чтение/диспетчеризация запросов клиента.
- `wl-writer-<fd>` — очередь исходящих событий (клиенты под proot «залипают»).
- `wl-input` — input-события (сериализованы с сервером).
- `wl-render` (HandlerThread + Choreographer) — кадры в SurfaceView.
- `OrphanFrames` — frame-callback-ы поверхностей без окна (курсоры и т.п.).

### Пиксели и форматы

- `wl_shm` ARGB8888/XRGB8888 приходит как `0xAARRGGBB` (в памяти B,G,R,A).
- `wlbridge.c` переставляет в `0xAABBGGRR` (в памяти R,G,B,A) = `PixelStore`.
- `ANativeWindow` создаётся как `RGBX_8888` (непрозрачный) или `RGBA_8888`.
- `translucent` у окна — только если клиент реально отдаёт альфу.
- `BufferDamage` помнит по каждому Android-буферу (id адреса + canary), что он
  не видел, и перерисовывает только это. Иначе SurfaceFlinger копирует весь кадр —
  дороже всей отрисовки.
- `wlbridge` использует NEON для swizzle/альфы и 4 потока для больших прямоугольников повреждения.
- `WindowRenderer` **не ограничивает частоту кадров**: frame-callback-ы идут
  с частотой экрана. Искусственный лимит (~40 FPS), бывший в старой версии,
  приводил к `eng: MainLoop: Cannot keep up!` и рывкам в клиенте.

### Один toplevel

`WlServer` держит один активный `XdgToplevel`. `WlWindowView` — `SurfaceView`,
который:
- при появлении окна создаёт `WindowRenderer` и вешает его на `toplevel.renderer`;
- `holder.setFixedSize(internalW, internalH)` — внутреннее разрешение из настройки;
- `surfaceChanged` → `renderer.attach(...)` + `wl.resize(...)`;
- `surfaceDestroyed` → `renderer.detach()`, `onDetachedFromWindow` → `release()`.

`WaylandOutput.sizeOf(resolution)` парсит `WxH` из настроек (по умолчанию
`960x540`; допустимо 160..7680 × 120..4320).

`WindowRenderer.buildScene()`:
- берёт `xdg.effectiveGeometry`, `server.output.scale`;
- `fillScale(...)` — вписать/растянуть контент в Surface с сохранением пропорций;
- центрирует (`offX/offY`), добавляет дерево subsurface-ов и popup-ов.

---

## 6. Input и текст

- `SeatResource` отдаёт pointer/keyboard/touch.
- `Input` хранит фокус (`pointerFocus`, `keyboardFocus`), pressed keys, модификаторы.
- Тач-оверлей (`TouchControls`) шлёт в `WlInputTarget` (evdev-коды) и в
  `Input.pointerButton/pointerMotion`.
- `look(delta)` в Wayland сейчас no-op (нет relative-pointer протокола).
- Текст: сначала `zwp_text_input_v3.commit`, иначе — запасная раскладка `Keymap`
  (позволяет вводить кириллицу).
- `typeText` не работает, если нет `keyboardFocus` — фокус ставится при
  `toplevelCreated` в `GameActivity`.

---

## 7. Аудио

`LinuxEnvironment.startAudio`:
- пишет `pulse.pa`, поднимает PulseAudio в rootfs с `module-pipe-sink`
  → `/tmp/ss14-audio.fifo`;
- `AudioBridge` читает FIFO и пишет в `AudioTrack` (s16le/48k/stereo);
- запускается в отдельной корутине с backoff, чтобы не блокировать старт игры.

---

## 8. Настройки (DataStore)

`AppSettings`: `hubUrl`, `platform`, `gameUrl`, `controlsEnabled`,
`launchCommand`, `favoriteServers`, `resolution`, `gpuAcceleration`,
`language` (`system` | `en` | `ru`), `russianKeyboard`.

Язык: `system` → английский, если локаль телефона не русская; на русской —
русский. Переключатель — Settings → Language. `LocalStrings` для Compose,
`I18n.current` для не-Compose кода (LaunchController, ViewModel).

Ключи: `launcher_settings.preferences_pb`. Токен — отдельно
`launcher_auth.preferences_pb`.

Autolaunch для тестов: intent-extras `autolaunch`, `autotitle` (display-бэкенд
больше не выбирается — только Wayland).

---

## 9. Сборка и отладка

```powershell
# сборка
.\gradlew.bat assembleDebug
# APK: app\build\outputs\apk\debug\app-debug.apk

# установка
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

SDK: `local.properties` → `sdk.dir=D:/android-toolchain/sdk`
(adb: `D:\android-toolchain\sdk\platform-tools\adb.exe`).

### Логи

```
adb logcat -s SS14Run:* SS14Linux:* WlServer:* wl.server:* wl.client:* WlWindowView:* wlbridge:*
```

- `SS14Run` — пайплайн, стадии, окружение, ошибки.
- `SS14Linux` — команды proot, вывод apt/.NET/клиента, MESA/EGL.
- `WlServer` — создание toplevel.
- `wl.client` — протокольные ошибки/дисконнекты.
- `wlbridge` — SIGBUS при чтении клиентского буфера.

### Быстрый запуск сервера

```
adb shell am start -n dev.spacestation14.launcher/.MainActivity \
  --es autolaunch "ss14://HOST:PORT/" --es backend wayland
```

---

## 10. Правила и инварианты (не ломать)

1. **Не добавляй `zwp_linux_dmabuf_v1`**, пока композитор не умеет импорт
   dma-buf. Иначе SDL/Mesa пойдут по GPU-пути и получишь чёрный экран.
2. **GPU-режим обязан** иметь `MESA_VK_WSI_DEBUG=sw`,
   `__EGL_VENDOR_LIBRARY_FILENAMES` на пропатченный `libEGL_mesa.so` и
   `VK_ICD_FILENAMES`/`VK_DRIVER_FILES` на PanVK. Иначе Mesa уйдёт в
   swrast/llvmpipe или Zink сбросится на shm → чёрный кадр.
3. **Не заменяй `mesa-zink.tar.xz`** стоковой Mesa без патча
   `egl-wayland-keep-zink-on-shm`.
4. Любые пиксельные операции с `PixelStore` — под `synchronized(store)`.
   `WindowRenderer` и `Client` сериализуют доступ к серверу через
   `synchronized(server)`.
5. `SurfaceHolder`: после `detach()` ни один кадр не должен использовать
   surface. Не вызывай `windowBegin/Blit` вне `WindowRenderer.lock`.
6. `client.defer { ... }` — ровно одна отложенная задача на запрос.
7. **Индекс в `/download` — это позиция строки в полном манифесте после заголовка,
   включая `.pdb`.** Не фильтруй `.pdb` до нумерации: сдвинешь все индексы, сервер
   отдаст чужие файлы, `Resources/manifest.yml` станет мусором, клиент упадёт с
   `exit 134` — снаружи это выглядит как чёрный экран.
8. Внутреннее разрешение (`WaylandOutput`) и `SurfaceView` должны совпадать с
   тем, что получает `wl.resize`; иначе клиент и композитор разойдутся по размеру.
9. Не трогай `BufferDamage` без понимания тройной буферизации Android — иначе
   вернутся артефакты/старые кадры.
10. `fakeRoot` для запуска игры — `false` (и установка, и запуск идут без
    фейкового root); X11/VNC удалены, единственный бэкенд — Wayland.
11. `gameStarted` — одноразовое событие. После открытия `GameActivity` обязательно
    вызывай `LaunchController.consumeGameStarted()`, иначе при возврате лаунчера
    `LaunchedEffect` сработает снова и откроет **второе такое же окно**.
12. Секреты/токены не логируются (в лог идут только адреса и код).
13. Не добавляй искусственный лимит FPS в `WindowRenderer`: клиент считает тикрейт
    по frame-callback-ам, и потолок в 40 Гц даёт `MainLoop: Cannot keep up!` и рывки.

---

## 11. Как добавить фичу

- **Новый экран UI**: `ui/screens/*`, подключить в `LauncherApp` (NavHost + bottom bar).
- **Новое поле настроек**: `AppSettings` + ключ в `SettingsStore` + UI в `SettingsScreen`.
- **Новый серверный параметр**: DTO в `Models.kt` + использовать в `runPipeline`.
- **Новый Wayland-протокол**: `Global(...)` в `WaylandServer.globals`, реализация
  `Resource` рядом с профильным файлом, обработка opcode в `request`.
- **Исправление рендера**: сначала проверь `buildScene`/`draw`, затем `wlbridge.c`
  (`windowClear/windowBlit/storeCopy`), затем формат буфера клиента.

## 12. Лицензия

Проект распространяется под **AGPL-3.0** (см. `LICENSE`). Часть кода Wayland-
композитора происходит из Omalauncher (MIT) — сохраняй уведомления об авторстве.
Сторонние бинарники (proot, Mesa, PanVK, SDL3, .NET) остаются под своими
лицензиями; см. `THIRD_PARTY.md`.