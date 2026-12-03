package app.picacgmd.feature.games

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.picacgmd.testing.ComposeHostRule
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], qualifiers = "w360dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GamePaginationTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ComposeHostRule()).around(composeRule)

    @Test
    fun pageLabelOpensTheSharedNumericJumpAndChoosingSevenClosesIt() {
        val pages = mutableListOf<Int>()
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    GamePagination(page = 2, pages = 9, loading = false, onPage = pages::add)
                }
            }
        }

        composeRule.onNodeWithText("2 / 9 页").performClick()
        composeRule.onNodeWithText("1 – 9").assertIsDisplayed()
        val field = composeRule.onNode(hasSetTextAction())
        assertEquals("2", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        field.performTextReplacement("a7b")
        assertEquals("7", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        composeRule.onNodeWithText("跳转").performClick()

        composeRule.runOnIdle { assertEquals(listOf(7), pages) }
        composeRule.onNodeWithText("跳转页码").assertDoesNotExist()
        composeRule.onNode(hasSetTextAction()).assertDoesNotExist()
    }
}
