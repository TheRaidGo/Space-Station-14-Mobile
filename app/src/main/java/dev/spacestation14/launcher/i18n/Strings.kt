package dev.spacestation14.launcher.i18n

import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

/** Every user-visible launcher string. Logs from the guest client are not included. */
enum class Key {
    // Common
    APP_NAME, LOGIN, ACCOUNT, CONFIRM_TITLE, CONFIRM_MESSAGE, YES, CANCEL, CLOSE,
    COPY_LOG, STARTING, LOADING, RETRY, REFRESH, SAVE, CLEAR, RESET_DEFAULT, MORE,

    // Tabs
    TAB_HOME, TAB_SERVERS, TAB_NEWS, TAB_LINUX, TAB_SETTINGS,

    // Home
    HOME_TAGLINE, HOME_PLAY, HOME_STAT_SERVERS_N, HOME_STAT_NEWS_N, HOME_LINUX,
    HOME_READY, HOME_NOT_READY, HOME_FAVORITES, HOME_JOIN, HOME_LATEST_NEWS,
    HOME_NO_NEWS, HOME_ACCOUNT_BUTTON,

    // Servers
    SERVERS_TITLE, SERVERS_ONLINE, SERVERS_REFRESH, SERVERS_SEARCH, SERVERS_LOADING,
    SERVERS_ERROR_TITLE, SERVERS_EMPTY_TITLE, SERVERS_EMPTY_HUB, SERVERS_EMPTY_QUERY,
    SERVERS_COL_SERVER, SERVERS_COL_PLAYERS, SERVERS_FAV_ADD, SERVERS_FAV_REMOVE,
    SERVERS_JOIN,

    // Settings
    SETTINGS_TITLE, SETTINGS_LANGUAGE, SETTINGS_LANGUAGE_SYSTEM,
    SETTINGS_LANGUAGE_SYSTEM_DESC, SETTINGS_SERVER_HUB, SETTINGS_SERVER_HUB_DESC,
    SETTINGS_HUB_URL, SETTINGS_DOWNLOAD_PLATFORM, SETTINGS_DOWNLOAD_PLATFORM_DESC,
    SETTINGS_AUTO, SETTINGS_RESOLUTION, SETTINGS_RESOLUTION_DESC, SETTINGS_GPU_TITLE, SETTINGS_GPU_DESC,
    SETTINGS_GPU_COMP_TITLE, SETTINGS_GPU_COMP_DESC,
    SETTINGS_GAME_SURFACE, SETTINGS_GAME_SURFACE_DESC, SETTINGS_GAME_URL,
    SETTINGS_TOUCH_TITLE, SETTINGS_TOUCH_DESC, SETTINGS_RUSSIAN_KEYBOARD, SETTINGS_RUSSIAN_KEYBOARD_DESC,
    SETTINGS_PERF_TITLE, SETTINGS_PERF_DESC,
    KB_TITLE, KB_SIZE, KB_KEY_ALPHA, KB_BG_ALPHA, KB_PALETTE, KB_ONE_HANDED,
    KB_FULL, KB_LEFT, KB_RIGHT, KB_LANGUAGES, KB_VOICE, KB_VOICE_DESC, KB_DONE,
    SETTINGS_INSTALLED_BUILDS,
    SETTINGS_NO_BUILDS, SETTINGS_CLEAR_CLIENT, SETTINGS_CLEAR_ENGINES,
    SETTINGS_CLEAR_HINT, SETTINGS_LINKS, SETTINGS_WEBSITE, SETTINGS_MANAGE_ACCOUNT, SETTINGS_ABOUT,
    SETTINGS_ABOUT_DESC, SETTINGS_VERSION,

    // Linux screen
    LINUX_STATE, LINUX_DISTRIBUTION, LINUX_DISTRIBUTION_LINE, LINUX_GPU_DETECTING,
    LINUX_INSTALL_ALL, LINUX_REINSTALL, LINUX_LAUNCH_TITLE, LINUX_SERVER_LINE,
    LINUX_COMMAND, LINUX_LAUNCH, LINUX_LOG, LINUX_EMPTY_LOG, LINUX_INSTALLED,
    LINUX_NOT_INSTALLED, LINUX_PHASE_PROOT, LINUX_PHASE_DISTRO, LINUX_PHASE_PACKAGES,
    LINUX_PHASE_GPU, LINUX_PHASE_ENGINE_SEARCH, LINUX_PHASE_ENGINE_DOWNLOAD,
    LINUX_PHASE_CLIENT, LINUX_PHASE_GAME, LINUX_PHASE_DONE, LINUX_PHASE_CHECK_PACKAGES,
    LINUX_PHASE_CHECK_CONTENT, LINUX_ENGINE_CACHED, LINUX_ENV_ALREADY,
    LINUX_ENV_READY, LINUX_EXIT_CODE, LINUX_ERROR_LAUNCH, LINUX_ERROR_INSTALL,
    LINUX_SPECIFY_COMMAND, LINUX_STATUS_LINE, LINUX_PENDING_SERVER,

    // Launch pipeline
    STAGE_SERVER_INFO, STAGE_PROOT, STAGE_ROOTFS, STAGE_PACKAGES, STAGE_GPU,
    STAGE_ENGINE, STAGE_CONTENT, STAGE_LAUNCH,
    LOG_SERVER_LINE, LOG_ENGINE_LINE, LOG_PROOT_INSTALLED, LOG_ROOTFS_INSTALLED,
    LOG_PACKAGES_SKIPPED, LOG_ENGINE_CACHED, LOG_OUTPUT_MODE, LOG_GPU_ON, LOG_GPU_OFF,
    LOG_GAME_EXITED, LOG_GAME_ERROR, LOG_CANCELLED, LOG_ERROR_PREFIX,
    TITLE_CANCELLED, TITLE_GAME_STARTED, TITLE_CLIENT_EXITED, TITLE_GAME,
    ERR_NO_SERVER_INFO, ERR_NO_ENGINE_VERSION, ERR_NO_LINUX_ARM64,
    ERR_CLIENT_EXITED, ERR_CONTENT_BROKEN,

    // Overlay
    OVERLAY_STARTING, OVERLAY_CANCEL, OVERLAY_CLOSE, OVERLAY_RUNNING, OVERLAY_SKIP,

    // Game activity
    GAME_STUCK_TITLE, GAME_CLOSE,

    // Touch controls
    TOUCH_JUMP, TOUCH_CROUCH, TOUCH_LOOK, TOUCH_SPACE,
}

class Strings internal constructor(
    private val values: Map<Key, String>,
    private val fallback: Map<Key, String>? = null,
) {
    operator fun get(key: Key): String = values[key] ?: fallback?.get(key) ?: key.name
}

private val EN: Map<Key, String> = mapOf(
    Key.APP_NAME to "Space Station 14 Mobile",
    Key.LOGIN to "Log in",
    Key.ACCOUNT to "Account",
    Key.CONFIRM_TITLE to "Confirmation",
    Key.CONFIRM_MESSAGE to "Are you sure?",
    Key.YES to "Yes",
    Key.CANCEL to "Cancel",
    Key.CLOSE to "Close",
    Key.COPY_LOG to "Copy log",
    Key.STARTING to "Starting…",
    Key.LOADING to "Loading…",
    Key.RETRY to "Retry",
    Key.REFRESH to "Refresh",
    Key.SAVE to "Save",
    Key.CLEAR to "Clear",
    Key.RESET_DEFAULT to "Reset to default",
    Key.MORE to "More",

    Key.TAB_HOME to "Home",
    Key.TAB_SERVERS to "Servers",
    Key.TAB_NEWS to "News",
    Key.TAB_LINUX to "Linux",
    Key.TAB_SETTINGS to "Settings",

    Key.HOME_TAGLINE to "Multiplayer space station life simulation",
    Key.HOME_PLAY to "PLAY",
    Key.HOME_STAT_SERVERS_N to "Servers",
    Key.HOME_STAT_NEWS_N to "News",
    Key.HOME_LINUX to "Linux",
    Key.HOME_READY to "ready",
    Key.HOME_NOT_READY to "missing",
    Key.HOME_FAVORITES to "Favorites",
    Key.HOME_JOIN to "Join",
    Key.HOME_LATEST_NEWS to "Latest news",
    Key.HOME_NO_NEWS to "No news",
    Key.HOME_ACCOUNT_BUTTON to "Space Station 14 account",

    Key.SERVERS_TITLE to "Servers",
    Key.SERVERS_ONLINE to "%d servers online",
    Key.SERVERS_REFRESH to "Refresh",
    Key.SERVERS_SEARCH to "Search servers",
    Key.SERVERS_LOADING to "Loading server list…",
    Key.SERVERS_ERROR_TITLE to "Could not load servers",
    Key.SERVERS_EMPTY_TITLE to "No servers found",
    Key.SERVERS_EMPTY_HUB to "The hub returned an empty list.",
    Key.SERVERS_EMPTY_QUERY to "No matches for \"%s\".",
    Key.SERVERS_COL_SERVER to "SERVER",
    Key.SERVERS_COL_PLAYERS to "PLAYERS",
    Key.SERVERS_FAV_ADD to "Add to favorites",
    Key.SERVERS_FAV_REMOVE to "Remove from favorites",
    Key.SERVERS_JOIN to "Join",

    Key.SETTINGS_TITLE to "Settings",
    Key.SETTINGS_LANGUAGE to "Language",
    Key.SETTINGS_LANGUAGE_SYSTEM to "System",
    Key.SETTINGS_LANGUAGE_SYSTEM_DESC to "English by default; Russian when the phone is set to Russian.",
    Key.SETTINGS_SERVER_HUB to "Server hub",
    Key.SETTINGS_SERVER_HUB_DESC to "Hub API used to fetch the public server list.",
    Key.SETTINGS_HUB_URL to "Hub URL",
    Key.SETTINGS_DOWNLOAD_PLATFORM to "Download platform",
    Key.SETTINGS_DOWNLOAD_PLATFORM_DESC to "Preferred runtime identifier when installing game builds. Auto picks the best available build.",
    Key.SETTINGS_AUTO to "Auto",
    Key.SETTINGS_RESOLUTION to "Resolution",
    Key.SETTINGS_RESOLUTION_DESC to "The game renders and streams at this resolution. Lower is faster.",
    Key.SETTINGS_GPU_TITLE to "GPU acceleration (Wayland)",
    Key.SETTINGS_GPU_DESC to "Mesa Zink over PanVK-kbase on Mali/Adreno. Much higher FPS. Works only in Wayland mode; falls back to software rendering.",
    Key.SETTINGS_GPU_COMP_TITLE to "GPU composition (dma-buf)",
    Key.SETTINGS_GPU_COMP_DESC to "Compose on the GPU with EGL and import the game's dma-buf frames zero-copy. Experimental; only used when the client presents dma-buf.",
    Key.SETTINGS_GAME_SURFACE to "Game surface",
    Key.SETTINGS_GAME_SURFACE_DESC to "The launcher opens this URL as a playable surface with touch controls. Use {connect} to insert the selected server's ss14:// address.",
    Key.SETTINGS_GAME_URL to "Game URL",
    Key.SETTINGS_TOUCH_TITLE to "Touch controls",
    Key.SETTINGS_TOUCH_DESC to "Show the WASD joystick, look pad and action buttons while playing.",
    Key.SETTINGS_RUSSIAN_KEYBOARD to "Russian keyboard layout",
    Key.SETTINGS_RUSSIAN_KEYBOARD_DESC to "Show the RU/EN switch in the in-game keyboard.",
    Key.SETTINGS_PERF_TITLE to "Performance mode",
    Key.SETTINGS_PERF_DESC to "Drops audio, TTS and heavy effects (shadows, blur, AO, parallax, particles) for higher FPS. Renderer is chosen by the GPU setting.",
    Key.KB_TITLE to "In-game keyboard",
    Key.KB_SIZE to "Key size",
    Key.KB_KEY_ALPHA to "Key opacity",
    Key.KB_BG_ALPHA to "Panel opacity",
    Key.KB_PALETTE to "Theme",
    Key.KB_ONE_HANDED to "One-handed layout",
    Key.KB_FULL to "Full",
    Key.KB_LEFT to "Left",
    Key.KB_RIGHT to "Right",
    Key.KB_LANGUAGES to "Layouts",
    Key.KB_VOICE to "Voice dictation",
    Key.KB_VOICE_DESC to "Microphone key uses Android speech recognition.",
    Key.KB_DONE to "Done",
    Key.SETTINGS_INSTALLED_BUILDS to "Installed engine builds",
    Key.SETTINGS_NO_BUILDS to "No engine builds installed yet.",
    Key.SETTINGS_CLEAR_CLIENT to "Delete client files",
    Key.SETTINGS_CLEAR_ENGINES to "Delete engines",
    Key.SETTINGS_CLEAR_HINT to "Client files are downloaded server content. Engines are downloaded Robust builds.",
    Key.SETTINGS_LINKS to "Links",
    Key.SETTINGS_WEBSITE to "Website",
    Key.SETTINGS_MANAGE_ACCOUNT to "Manage account",
    Key.SETTINGS_ABOUT to "About",
    Key.SETTINGS_ABOUT_DESC to "Native Android launcher for Space Station 14.",
    Key.SETTINGS_VERSION to "Version %s",

    Key.LINUX_STATE to "Status",
    Key.LINUX_DISTRIBUTION to "Distribution",
    Key.LINUX_DISTRIBUTION_LINE to "Distribution: %s",
    Key.LINUX_GPU_DETECTING to "GPU: detecting…",
    Key.LINUX_INSTALL_ALL to "Install everything",
    Key.LINUX_REINSTALL to "Reinstall",
    Key.LINUX_LAUNCH_TITLE to "Launch game",
    Key.LINUX_SERVER_LINE to "Server: %s",
    Key.LINUX_COMMAND to "Command (supports {connect})",
    Key.LINUX_LAUNCH to "Launch",
    Key.LINUX_LOG to "Log",
    Key.LINUX_EMPTY_LOG to "Empty.",
    Key.LINUX_INSTALLED to "installed",
    Key.LINUX_NOT_INSTALLED to "no",
    Key.LINUX_PHASE_PROOT to "Installing proot…",
    Key.LINUX_PHASE_DISTRO to "Downloading distribution %s…",
    Key.LINUX_PHASE_PACKAGES to "Installing packages…",
    Key.LINUX_PHASE_GPU to "Configuring GPU…",
    Key.LINUX_PHASE_ENGINE_SEARCH to "Resolving engine %s…",
    Key.LINUX_PHASE_ENGINE_DOWNLOAD to "Downloading engine (%s)…",
    Key.LINUX_PHASE_CLIENT to "Preparing client…",
    Key.LINUX_PHASE_GAME to "Starting game…",
    Key.LINUX_PHASE_DONE to "Done",
    Key.LINUX_PHASE_CHECK_PACKAGES to "Checking packages…",
    Key.LINUX_PHASE_CHECK_CONTENT to "Checking content…",
    Key.LINUX_ENGINE_CACHED to "Engine already downloaded (%s).",
    Key.LINUX_ENV_ALREADY to "Environment already installed (%s) — download and package install skipped.",
    Key.LINUX_ENV_READY to "Environment is ready to launch.",
    Key.LINUX_EXIT_CODE to "Exit code: %d",
    Key.LINUX_ERROR_LAUNCH to "Launch error",
    Key.LINUX_ERROR_INSTALL to "Install error",
    Key.LINUX_SPECIFY_COMMAND to "Enter the game launch command",
    Key.LINUX_STATUS_LINE to "Status: proot=%s, rootfs=%s, distro=%s",
    Key.LINUX_PENDING_SERVER to "Pending server",

    Key.STAGE_SERVER_INFO to "Server info",
    Key.STAGE_PROOT to "proot",
    Key.STAGE_ROOTFS to "rootfs",
    Key.STAGE_PACKAGES to "Packages",
    Key.STAGE_GPU to "GPU",
    Key.STAGE_ENGINE to "Engine",
    Key.STAGE_CONTENT to "Content",
    Key.STAGE_LAUNCH to "Launch game",
    Key.LOG_SERVER_LINE to "Server: %s",
    Key.LOG_ENGINE_LINE to "Engine: %s, fork=%s",
    Key.LOG_PROOT_INSTALLED to "proot is already installed.",
    Key.LOG_ROOTFS_INSTALLED to "rootfs is already installed.",
    Key.LOG_PACKAGES_SKIPPED to "Packages already installed — skipping apt.",
    Key.LOG_ENGINE_CACHED to "Engine already downloaded (%s).",
    Key.LOG_OUTPUT_MODE to "Output mode: %s",
    Key.LOG_GPU_ON to "GPU acceleration: on (Zink/PanVK)",
    Key.LOG_GPU_OFF to "GPU acceleration: software (llvmpipe)",
    Key.LOG_GAME_EXITED to "Game exited with code %d",
    Key.LOG_GAME_ERROR to "Game error: %s",
    Key.LOG_CANCELLED to "Cancelled by user.",
    Key.LOG_ERROR_PREFIX to "ERROR: %s",
    Key.TITLE_CANCELLED to "Cancelled",
    Key.TITLE_GAME_STARTED to "Game started",
    Key.TITLE_CLIENT_EXITED to "Client exited",
    Key.TITLE_GAME to "Game",
    Key.ERR_NO_SERVER_INFO to "The server returned no information",
    Key.ERR_NO_ENGINE_VERSION to "The server did not report an engine version",
    Key.ERR_NO_LINUX_ARM64 to "No linux-arm64 build for engine %s",
    Key.ERR_CLIENT_EXITED to "Client exited with code %d. See the log above.",
    Key.ERR_CONTENT_BROKEN to "Server content was downloaded incorrectly: Resources/manifest.yml is not a YAML mapping. The server probably updated during the download — try again.",

    Key.OVERLAY_STARTING to "Starting…",
    Key.OVERLAY_CANCEL to "Cancel",
    Key.OVERLAY_CLOSE to "Close",
    Key.OVERLAY_RUNNING to "Starting…",
    Key.OVERLAY_SKIP to "Skip",

    Key.GAME_STUCK_TITLE to "The client did not open a window (stuck loading)",
    Key.GAME_CLOSE to "Close",

    Key.TOUCH_JUMP to "Jump",
    Key.TOUCH_CROUCH to "Crouch",
    Key.TOUCH_LOOK to "Look",
    Key.TOUCH_SPACE to "Space",
)

private val RU: Map<Key, String> = mapOf(
    Key.APP_NAME to "Space Station 14 Mobile",
    Key.LOGIN to "Войти",
    Key.ACCOUNT to "Аккаунт",
    Key.CONFIRM_TITLE to "Подтверждение",
    Key.CONFIRM_MESSAGE to "Вы уверены?",
    Key.YES to "Да",
    Key.CANCEL to "Отмена",
    Key.CLOSE to "Закрыть",
    Key.COPY_LOG to "Копировать лог",
    Key.STARTING to "Запуск…",
    Key.LOADING to "Загрузка…",
    Key.RETRY to "Повторить",
    Key.REFRESH to "Обновить",
    Key.SAVE to "Сохранить",
    Key.CLEAR to "Очистить",
    Key.RESET_DEFAULT to "Сбросить",
    Key.MORE to "Ещё",

    Key.TAB_HOME to "Главная",
    Key.TAB_SERVERS to "Серверы",
    Key.TAB_NEWS to "Новости",
    Key.TAB_LINUX to "Linux",
    Key.TAB_SETTINGS to "Опции",

    Key.HOME_TAGLINE to "Многопользовательская симуляция жизни на космической станции",
    Key.HOME_PLAY to "ИГРАТЬ",
    Key.HOME_STAT_SERVERS_N to "Серверов",
    Key.HOME_STAT_NEWS_N to "Новостей",
    Key.HOME_LINUX to "Linux",
    Key.HOME_READY to "готов",
    Key.HOME_NOT_READY to "нет",
    Key.HOME_FAVORITES to "Избранное",
    Key.HOME_JOIN to "Войти",
    Key.HOME_LATEST_NEWS to "Последние новости",
    Key.HOME_NO_NEWS to "Нет новостей",
    Key.HOME_ACCOUNT_BUTTON to "Аккаунт Space Station 14",

    Key.SERVERS_TITLE to "Серверы",
    Key.SERVERS_ONLINE to "%d серверов онлайн",
    Key.SERVERS_REFRESH to "Обновить",
    Key.SERVERS_SEARCH to "Поиск серверов",
    Key.SERVERS_LOADING to "Загрузка списка серверов…",
    Key.SERVERS_ERROR_TITLE to "Не удалось загрузить серверы",
    Key.SERVERS_EMPTY_TITLE to "Серверы не найдены",
    Key.SERVERS_EMPTY_HUB to "Хаб вернул пустой список.",
    Key.SERVERS_EMPTY_QUERY to "Нет совпадений по «%s».",
    Key.SERVERS_COL_SERVER to "СЕРВЕР",
    Key.SERVERS_COL_PLAYERS to "ИГРОКИ",
    Key.SERVERS_FAV_ADD to "В избранное",
    Key.SERVERS_FAV_REMOVE to "Убрать из избранного",
    Key.SERVERS_JOIN to "Войти",

    Key.SETTINGS_TITLE to "Настройки",
    Key.SETTINGS_LANGUAGE to "Язык",
    Key.SETTINGS_LANGUAGE_SYSTEM to "Системный",
    Key.SETTINGS_LANGUAGE_SYSTEM_DESC to "Английский по умолчанию; русский, если телефон на русском.",
    Key.SETTINGS_SERVER_HUB to "Хаб серверов",
    Key.SETTINGS_SERVER_HUB_DESC to "Hub API для загрузки списка публичных серверов.",
    Key.SETTINGS_HUB_URL to "URL хаба",
    Key.SETTINGS_DOWNLOAD_PLATFORM to "Платформа загрузки",
    Key.SETTINGS_DOWNLOAD_PLATFORM_DESC to "Предпочитаемый идентификатор среды для установки сборок. «Авто» выбирает лучшую доступную.",
    Key.SETTINGS_AUTO to "Авто",
    Key.SETTINGS_RESOLUTION to "Разрешение",
    Key.SETTINGS_RESOLUTION_DESC to "Игра рендерится и стримится в этом разрешении. Ниже — быстрее.",
    Key.SETTINGS_GPU_TITLE to "GPU-ускорение (Wayland)",
    Key.SETTINGS_GPU_DESC to "Mesa Zink через PanVK-kbase на Mali/Adreno. Сильно повышает FPS. Работает только в режиме Wayland; при сбое — программный рендер.",
    Key.SETTINGS_GPU_COMP_TITLE to "GPU-композиция (dma-buf)",
    Key.SETTINGS_GPU_COMP_DESC to "Композиция на GPU через EGL с импортом dma-buf кадров игры без копирования. Экспериментально; работает, только если клиент отдаёт dma-buf.",
    Key.SETTINGS_GAME_SURFACE to "Игровая поверхность",
    Key.SETTINGS_GAME_SURFACE_DESC to "Лаунчер открывает этот URL как играбельную поверхность с тач-управлением. {connect} подставляет ss14:// адрес выбранного сервера.",
    Key.SETTINGS_GAME_URL to "URL игры",
    Key.SETTINGS_TOUCH_TITLE to "Сенсорное управление",
    Key.SETTINGS_TOUCH_DESC to "Показывать WASD-джойстик, панель обзора и кнопки действий во время игры.",
    Key.SETTINGS_RUSSIAN_KEYBOARD to "Русская раскладка",
    Key.SETTINGS_RUSSIAN_KEYBOARD_DESC to "Показывать переключатель RU/EN во внутриигровой клавиатуре.",
    Key.SETTINGS_PERF_TITLE to "Режим производительности",
    Key.SETTINGS_PERF_DESC to "Отключает звук, TTS и тяжёлые эффекты (тени, блюр, AO, параллакс, частицы) ради FPS. Рендерер выбирается настройкой GPU.",
    Key.KB_TITLE to "Внутриигровая клавиатура",
    Key.KB_SIZE to "Размер клавиш",
    Key.KB_KEY_ALPHA to "Прозрачность клавиш",
    Key.KB_BG_ALPHA to "Прозрачность панели",
    Key.KB_PALETTE to "Тема",
    Key.KB_ONE_HANDED to "Одноручная раскладка",
    Key.KB_FULL to "Полная",
    Key.KB_LEFT to "Левая",
    Key.KB_RIGHT to "Правая",
    Key.KB_LANGUAGES to "Раскладки",
    Key.KB_VOICE to "Голосовой ввод",
    Key.KB_VOICE_DESC to "Кнопка микрофона использует распознавание речи Android.",
    Key.KB_DONE to "Готово",
    Key.SETTINGS_INSTALLED_BUILDS to "Установленные сборки движка",
    Key.SETTINGS_NO_BUILDS to "Сборки движка ещё не установлены.",
    Key.SETTINGS_CLEAR_CLIENT to "Удалить файлы клиента",
    Key.SETTINGS_CLEAR_ENGINES to "Удалить движки",
    Key.SETTINGS_CLEAR_HINT to "Файлы клиента — скачанный контент серверов. Движки — скачанные сборки Robust.",
    Key.SETTINGS_LINKS to "Ссылки",
    Key.SETTINGS_WEBSITE to "Сайт",
    Key.SETTINGS_MANAGE_ACCOUNT to "Управление аккаунтом",
    Key.SETTINGS_ABOUT to "О программе",
    Key.SETTINGS_ABOUT_DESC to "Нативный Android-лаунчер для Space Station 14.",
    Key.SETTINGS_VERSION to "Версия %s",

    Key.LINUX_STATE to "Состояние",
    Key.LINUX_DISTRIBUTION to "Дистрибутив",
    Key.LINUX_DISTRIBUTION_LINE to "Дистрибутив: %s",
    Key.LINUX_GPU_DETECTING to "GPU: определение…",
    Key.LINUX_INSTALL_ALL to "Установить всё",
    Key.LINUX_REINSTALL to "Переустановить",
    Key.LINUX_LAUNCH_TITLE to "Запуск игры",
    Key.LINUX_SERVER_LINE to "Сервер: %s",
    Key.LINUX_COMMAND to "Команда (поддерживает {connect})",
    Key.LINUX_LAUNCH to "Запустить",
    Key.LINUX_LOG to "Лог",
    Key.LINUX_EMPTY_LOG to "Пока пусто.",
    Key.LINUX_INSTALLED to "установлен",
    Key.LINUX_NOT_INSTALLED to "нет",
    Key.LINUX_PHASE_PROOT to "Установка proot…",
    Key.LINUX_PHASE_DISTRO to "Скачивание дистрибутива %s…",
    Key.LINUX_PHASE_PACKAGES to "Установка пакетов…",
    Key.LINUX_PHASE_GPU to "Настройка GPU…",
    Key.LINUX_PHASE_ENGINE_SEARCH to "Поиск движка %s…",
    Key.LINUX_PHASE_ENGINE_DOWNLOAD to "Скачивание движка (%s)…",
    Key.LINUX_PHASE_CLIENT to "Подготовка клиента…",
    Key.LINUX_PHASE_GAME to "Запуск игры…",
    Key.LINUX_PHASE_DONE to "Готово",
    Key.LINUX_PHASE_CHECK_PACKAGES to "Проверка пакетов…",
    Key.LINUX_PHASE_CHECK_CONTENT to "Проверка контента…",
    Key.LINUX_ENGINE_CACHED to "Движок уже скачан (%s).",
    Key.LINUX_ENV_ALREADY to "Окружение уже установлено (%s) — загрузка и установка пакетов пропущены.",
    Key.LINUX_ENV_READY to "Окружение готово к запуску.",
    Key.LINUX_EXIT_CODE to "Код выхода: %d",
    Key.LINUX_ERROR_LAUNCH to "Ошибка запуска",
    Key.LINUX_ERROR_INSTALL to "Ошибка установки",
    Key.LINUX_SPECIFY_COMMAND to "Укажи команду запуска игры",
    Key.LINUX_STATUS_LINE to "Статус: proot=%s, rootfs=%s, дистрибутив=%s",
    Key.LINUX_PENDING_SERVER to "Ожидающий сервер",

    Key.STAGE_SERVER_INFO to "Информация о сервере",
    Key.STAGE_PROOT to "proot",
    Key.STAGE_ROOTFS to "rootfs",
    Key.STAGE_PACKAGES to "Пакеты",
    Key.STAGE_GPU to "GPU",
    Key.STAGE_ENGINE to "Движок",
    Key.STAGE_CONTENT to "Контент",
    Key.STAGE_LAUNCH to "Запуск игры",
    Key.LOG_SERVER_LINE to "Сервер: %s",
    Key.LOG_ENGINE_LINE to "Движок: %s, fork=%s",
    Key.LOG_PROOT_INSTALLED to "proot уже установлен.",
    Key.LOG_ROOTFS_INSTALLED to "rootfs уже установлен.",
    Key.LOG_PACKAGES_SKIPPED to "Пакеты уже установлены — пропуск apt.",
    Key.LOG_ENGINE_CACHED to "Движок уже скачан (%s).",
    Key.LOG_OUTPUT_MODE to "Режим вывода: %s",
    Key.LOG_GPU_ON to "GPU-ускорение: включено (Zink/PanVK)",
    Key.LOG_GPU_OFF to "GPU-ускорение: программное (llvmpipe)",
    Key.LOG_GAME_EXITED to "Игра завершилась, код %d",
    Key.LOG_GAME_ERROR to "Ошибка игры: %s",
    Key.LOG_CANCELLED to "Отменено пользователем.",
    Key.LOG_ERROR_PREFIX to "ОШИБКА: %s",
    Key.TITLE_CANCELLED to "Отменено",
    Key.TITLE_GAME_STARTED to "Игра запущена",
    Key.TITLE_CLIENT_EXITED to "Клиент завершился",
    Key.TITLE_GAME to "Игра",
    Key.ERR_NO_SERVER_INFO to "Сервер не вернул информацию",
    Key.ERR_NO_ENGINE_VERSION to "Сервер не сообщил версию движка",
    Key.ERR_NO_LINUX_ARM64 to "Нет сборки linux-arm64 для движка %s",
    Key.ERR_CLIENT_EXITED to "Клиент завершился с кодом %d. Лог — выше.",
    Key.ERR_CONTENT_BROKEN to "Контент сервера загружен некорректно: Resources/manifest.yml не является YAML-объектом. Скорее всего, сервер обновился во время загрузки — запустите ещё раз.",

    Key.OVERLAY_STARTING to "Запуск…",
    Key.OVERLAY_CANCEL to "Отменить",
    Key.OVERLAY_CLOSE to "Закрыть",
    Key.OVERLAY_RUNNING to "Запуск…",
    Key.OVERLAY_SKIP to "Пропуск",

    Key.GAME_STUCK_TITLE to "Клиент не открыл окно (вечная загрузка)",
    Key.GAME_CLOSE to "Закрыть",

    Key.TOUCH_JUMP to "Прыжок",
    Key.TOUCH_CROUCH to "Присесть",
    Key.TOUCH_LOOK to "Осмотреться",
    Key.TOUCH_SPACE to "Пробел",
)

val stringsEn = Strings(EN)
val stringsRu = Strings(RU, EN)

enum class AppLanguage { EN, RU }

fun resolveLanguage(setting: String?): AppLanguage = when (setting?.lowercase(Locale.ROOT)) {
    "en", "english" -> AppLanguage.EN
    "ru", "russian" -> AppLanguage.RU
    else -> if (Locale.getDefault().language == "ru") AppLanguage.RU else AppLanguage.EN
}

fun stringsFor(language: AppLanguage): Strings = when (language) {
    AppLanguage.EN -> stringsEn
    AppLanguage.RU -> stringsRu
}

/** For non-Compose code (controllers, view models). Kept in sync by the Compose root. */
object I18n {
    @Volatile
    var current: Strings = stringsEn
        private set

    @Volatile
    private var language: AppLanguage = AppLanguage.EN

    fun setLanguage(setting: String?): AppLanguage {
        val resolved = resolveLanguage(setting)
        language = resolved
        current = stringsFor(resolved)
        return resolved
    }

    fun setLanguage(language: AppLanguage) {
        this.language = language
        current = stringsFor(language)
    }

    val appLanguage: AppLanguage get() = language
}

val LocalStrings = staticCompositionLocalOf { stringsEn }