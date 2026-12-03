package app.picacgmd.feature.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.picacgmd.core.data.settings.ReaderMode
import app.picacgmd.di.LocalAppContainer
import app.picacgmd.reader.ReaderDataSaverFixture
import app.picacgmd.testing.ComposeHostRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadingModeOptionsTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ComposeHostRule()).around(composeRule)

    @Test
    fun dialogShowsExactlyTheFourReaderModesInReaderOrder() {
        ReaderDataSaverFixture().use { fixture ->
            showReadingSettings(fixture)
            composeRule.onNodeWithText("阅读模式").performClick()

            composeRule.onAllNodes(isSelectable()).assertCountEquals(4)
            var previousTop = Float.NEGATIVE_INFINITY
            listOf("条漫", "翻页", "双页", "自由").forEach { label ->
                val node = composeRule.onNode(isSelectable() and hasText(label)).assertIsDisplayed()
                val top = node.fetchSemanticsNode().boundsInRoot.top
                assertTrue(top > previousTop, label)
                previousTop = top
            }
        }
    }

    @Test
    fun legacyZoomModeShowsStripOnTheRowAndSelectsStripInTheDialog() {
        ReaderDataSaverFixture().use { fixture ->
            runBlocking { fixture.settings.setReaderMode(ReaderMode.WEBTOON_ZOOM) }
            showReadingSettings(fixture)

            composeRule.onNodeWithText("条漫").assertIsDisplayed()
            composeRule.onNodeWithText("阅读模式").performClick()
            composeRule.onNode(isSelectable() and hasText("条漫")).assertIsSelected()
        }
    }

    @Test
    fun choosingPagedModeSavesGalleryAndClosesTheDialog() {
        ReaderDataSaverFixture().use { fixture ->
            showReadingSettings(fixture)
            composeRule.onNodeWithText("阅读模式").performClick()
            composeRule.onNode(isSelectable() and hasText("翻页")).performClick()

            composeRule.waitUntil(5_000) {
                runBlocking { fixture.settings.settings.first().readerMode == ReaderMode.GALLERY }
            }
            composeRule.onNodeWithText("翻页").assertIsDisplayed()
            composeRule.onAllNodes(isSelectable()).assertCountEquals(0)
        }
    }

    private fun showReadingSettings(fixture: ReaderDataSaverFixture) {
        composeRule.setContent {
            CompositionLocalProvider(LocalAppContainer provides fixture.container) {
                MaterialTheme { ReadingSettingsPage(onBack = {}) }
            }
        }
        composeRule.waitForIdle()
    }
}
