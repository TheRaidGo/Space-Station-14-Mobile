package dev.spacestation14.launcher

object Config {
    const val AUTH_URL = "https://auth.spacestation14.com/"
    const val AUTH_FALLBACK_URL = "https://auth.fallback.spacestation14.com/"

    const val HUB_URL = "https://hub.spacestation14.com/"
    const val HUB_FALLBACK_URL = "https://hub.fallback.spacestation14.com/"

    const val ROBUST_MANIFEST_URL = "https://robust-builds.cdn.spacestation14.com/manifest.json"
    const val ROBUST_MODULES_URL = "https://robust-builds.cdn.spacestation14.com/modules.json"

    const val NEWS_FEED_URL = "https://spacestation14.com/post/index.xml"

    const val WEBSITE_URL = "https://spacestation14.com"
    const val DISCORD_URL = "https://discord.gg/vaC55g8NRx"
    const val BOOSTY_URL = "https://boosty.to/openport"
    const val REGISTER_URL = "https://account.spacestation14.com/Identity/Account/Register"
    const val ACCOUNT_MANAGE_URL = "https://account.spacestation14.com/Identity/Account/Manage"
    const val FORGOT_PASSWORD_URL = "https://account.spacestation14.com/Identity/Account/ForgotPassword"

    val preferredPlatforms: List<String> = listOf(
        "android-arm64",
        "android-x64",
        "linux-arm64",
        "linux-x64",
        "win-x64",
        "osx-x64"
    )
}