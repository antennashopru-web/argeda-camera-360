package ru.argeda.camera360

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Кнопки внизу экрана просмотра должны помещаться на узком телефоне (320dp)
 * даже с максимально крупным системным шрифтом.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutTest {
    @get:Rule val rule = createComposeRule()

    private fun check(qualifiers: String) {
        var deleted = false
        rule.setContent { ViewerActionBar(Modifier, {}, {}, {}, { deleted = true }) }
        val root = rule.onRoot().getBoundsInRoot()
        for (label in listOf("Отправить", "Скачать", "Открыть в…", "Удалить")) {
            val node = rule.onNodeWithContentDescription(label)
            node.assertIsDisplayed()
            val b = node.getBoundsInRoot()
            assertTrue("$label за краем экрана ($qualifiers): $b vs $root", b.right <= root.right + 0.5.dp && b.left >= 0.dp)
        }
        rule.onNodeWithContentDescription("Удалить").performClick()
        assertTrue(deleted)
    }

    @Test @Config(qualifiers = "w320dp-h640dp")
    fun narrowPhone() = check("320dp")

    @Test @Config(qualifiers = "w320dp-h640dp", fontScale = 2.0f)
    fun narrowPhoneHugeFont() = check("320dp, шрифт ×2")

    @Test @Config(qualifiers = "w411dp-h891dp", fontScale = 1.3f)
    fun normalPhoneLargeFont() = check("411dp, шрифт ×1.3")
}
