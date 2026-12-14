package dev.spacestation14.launcher.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spacestation14.launcher.data.local.AppSettings
import dev.spacestation14.launcher.di.AppContainer
import dev.spacestation14.launcher.i18n.I18n
import dev.spacestation14.launcher.i18n.LocalStrings
import dev.spacestation14.launcher.i18n.resolveLanguage
import dev.spacestation14.launcher.i18n.stringsFor

/**
 * Provides the selected launcher language to Compose and mirrors it into [I18n] for
 * controllers/view models. The default "system" value resolves to English unless the
 * device locale is Russian.
 */
@Composable
fun LocalizedContent(
    container: AppContainer,
    content: @Composable () -> Unit,
) {
    val settings by container.settingsStore.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val language = resolveLanguage(settings.language)
    val strings = remember(language) { stringsFor(language) }
    SideEffect { I18n.setLanguage(language) }
    CompositionLocalProvider(LocalStrings provides strings) {
        content()
    }
}