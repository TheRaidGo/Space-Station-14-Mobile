# Third-party material / Сторонние компоненты

Проект распространяется под **GNU AGPL-3.0-or-later** (см. [LICENSE](LICENSE)).
Эта лицензия покрывает собственный код лаунчера и порта. Перечисленные ниже
файлы и компоненты остаются под лицензиями их правообладателей.

## Код, производный от Omalauncher

Мини-композитор Wayland в `app/src/main/java/dev/spacestation14/launcher/wl/`
(файлы `Client.kt`, `Compositor.kt`, `Wire.kt`, `Seat.kt`, `Input.kt`,
`XdgShell.kt`, `WindowRenderer.kt`, `BufferDamage.kt`, `Clipboard.kt`,
`Keymap.kt`, `Keys.kt`, `TextInput.kt`, `WaylandServer.kt`, `Native.kt`,
`WlUtil.kt`) и нативный мост `app/src/main/cpp/wlbridge.c` происходят из
**Omalauncher** (MIT, © 2026 Simon Schubert and contributors) и адаптированы
для SS14. Уведомление MIT сохраняется здесь; распространяемая производная
работа в целом лицензируется под AGPL-3.0 в соответствии с условиями MIT.

## Бинарные файлы в APK

| Файл | Что это | Лицензия / источник |
|---|---|---|
| `app/src/main/assets/linux/proot` | PRoot (userspace chroot) | GPL-2.0, termux/proot |
| `app/src/main/assets/linux/libtalloc.so.2` | talloc | LGPL-3.0 |
| `app/src/main/assets/linux/libandroid-shmem.so` | Termux libandroid-shmem | Apache-2.0 / MIT |
| `app/src/main/jniLibs/arm64-v8a/libproot-loader.so` | PRoot loader | GPL-2.0 |
| `app/src/main/assets/mesa/mesa-zink.tar.xz` | Пропатченная Mesa (Zink на wl_shm) | MIT (Mesa), патчи Omalauncher |
| `app/src/main/assets/mesa/libvulkan_panfrost.so` | PanVK-kbase (Mali), glibc | MIT (Mesa), zenithblue-oss build |
| `app/src/main/assets/mesa/libSPIRV-Tools.so` | SPIRV-Tools | Apache-2.0 |
| `app/src/main/assets/mesa/libwayland-*.so.*` | Wayland client/EGL/cursor | MIT |

В rootfs (скачивается во время установки) дополнительно находятся Ubuntu,
SDL3, .NET runtime, PulseAudio и другие пакеты — они под своими лицензиями и
не входят в репозиторий.

## Шрифты и графика

`app/src/main/res/font/noto_sans_*.ttf` — Noto Sans, SIL Open Font License 1.1.

Space Station 14, RobustToolbox и их логотипы принадлежат Space Wizards
Federation. Проект не аффилирован с Space Wizards Federation.