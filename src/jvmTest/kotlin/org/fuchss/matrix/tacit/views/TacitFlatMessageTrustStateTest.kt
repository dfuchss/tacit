package org.fuchss.matrix.tacit.views

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import de.connect2x.trixnity.core.model.UserId
import de.connect2x.trixnity.messenger.MatrixMessengerSettingsHolder
import de.connect2x.trixnity.messenger.MatrixMessengerSettingsHolderImpl
import de.connect2x.trixnity.messenger.compose.view.DI
import de.connect2x.trixnity.messenger.compose.view.i18n.I18nView
import de.connect2x.trixnity.messenger.compose.view.room.timeline.element.MessageTrustIndicatorView
import de.connect2x.trixnity.messenger.compose.view.room.timeline.element.MessageTrustIndicatorViewImpl
import de.connect2x.trixnity.messenger.compose.view.room.timeline.element.ReadMarkerView
import de.connect2x.trixnity.messenger.compose.view.room.timeline.element.ReadMarkerViewImpl
import de.connect2x.trixnity.messenger.compose.view.room.timeline.element.TimelineElementViewSelector
import de.connect2x.trixnity.messenger.compose.view.room.timeline.element.TimelineElementViewSelectorImpl
import de.connect2x.trixnity.messenger.compose.view.theme.IsFocusHighlighting
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import de.connect2x.trixnity.messenger.compose.view.theme.ThemeDarkMessengerColorsImpl
import de.connect2x.trixnity.messenger.compose.view.theme.DefaultMessengerDpConstantValues
import de.connect2x.trixnity.messenger.compose.view.theme.DefaultMessengerIcons
import de.connect2x.trixnity.messenger.compose.view.theme.ExperimentalThemingApi
import de.connect2x.trixnity.messenger.compose.view.theme.ThemeComponentsImpl
import de.connect2x.trixnity.messenger.compose.view.theme.ThemeImpl
import de.connect2x.trixnity.messenger.i18n.DefaultLanguages
import de.connect2x.trixnity.messenger.i18n.GetSystemLang
import de.connect2x.trixnity.messenger.settings.SettingsStorage
import de.connect2x.trixnity.messenger.viewmodel.UserInfoElement
import de.connect2x.trixnity.messenger.viewmodel.room.timeline.elements.TimelineElementHolderViewModel.TrustState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import org.fuchss.matrix.tacit.screenshot.TextMessageViewModelMock
import org.fuchss.matrix.tacit.screenshot.TimelineElementHolderViewModelMock
import org.fuchss.matrix.tacit.views.i18n.TacitI18nView
import org.koin.dsl.koinApplication
import org.koin.dsl.module

@OptIn(ExperimentalTestApi::class, ExperimentalThemingApi::class)
class TacitFlatMessageTrustStateTest {
    private val explanation = "Sender not verified"

    private val koin = koinApplication {
        modules(
            module {
                single {
                    val storage = object : SettingsStorage {
                        override suspend fun read(): String? = null
                        override suspend fun write(settings: String) {}
                    }
                    MatrixMessengerSettingsHolderImpl(storage).also { runBlocking { it.init() } }
                }
                single<MatrixMessengerSettingsHolder> { get<MatrixMessengerSettingsHolderImpl>() }
                single { TacitI18nView(DefaultLanguages, get<MatrixMessengerSettingsHolderImpl>(), GetSystemLang { "en" }, TimeZone.UTC) }
                single<I18nView> { get<TacitI18nView>() }
                single<TimelineElementViewSelector> { TimelineElementViewSelectorImpl(emptyList()) }
                single<ReadMarkerView> { ReadMarkerViewImpl() }
                single<MessageTrustIndicatorView> { MessageTrustIndicatorViewImpl() }
            }
        )
    }.koin

    private fun shownTextCount(showTrustState: Boolean): Int {
        var count = 0
        runComposeUiTest {
            val holder = TimelineElementHolderViewModelMock(
                sender = UserInfoElement(UserId("henry", "server"), "Henry", "H"),
                element = TextMessageViewModelMock("hello"),
                formattedTime = "08:37",
                isByMe = false,
                showSender = true,
                isFirstInUserSequence = true,
                trustState = TrustState.Warning(explanation, emptyList()),
            )
            setContent {
                CompositionLocalProvider(DI provides koin, IsFocusHighlighting provides false) {
                    MaterialTheme {
                      ThemeImpl().create(
                        colorScheme = darkColorScheme(),
                        messengerColors = ThemeDarkMessengerColorsImpl().create(Color(0xFF3DDC84)),
                        messengerDpConstants = DefaultMessengerDpConstantValues,
                        messengerIcons = DefaultMessengerIcons,
                        shapes = MaterialTheme.shapes,
                        typography = MaterialTheme.typography,
                        density = LocalDensity.current,
                        componentStyles = ThemeComponentsImpl(),
                      ) {
                        TacitFlatMessageView().create(
                            holder = holder,
                            needsMaxWidth = true,
                            additionalContextActions = {},
                            isPreview = false,
                            isMentioned = false,
                            index = 0,
                            showTrustState = showTrustState,
                            content = {},
                        )
                      }
                    }
                }
            }
            waitForIdle()
            count = onAllNodesWithText(explanation, substring = true).fetchSemanticsNodes().size
        }
        return count
    }

    @Test
    fun explanationIsShownWhenRequested() {
        assert(shownTextCount(showTrustState = true) > 0)
    }

    @Test
    fun explanationIsHiddenOtherwise() {
        assertEquals(0, shownTextCount(showTrustState = false))
    }
}
