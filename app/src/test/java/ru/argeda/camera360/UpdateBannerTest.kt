package ru.argeda.camera360

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpdateBannerTest {
    @get:Rule val rule = createComposeRule()

    private val upd = UpdateChecker.Update(
        "9.9", "https://github.com/x/y/releases/download/v9.9/ARGEDA-Camera360-v9.9.apk", "",
    )

    private fun inBounds(text: String) {
        val root = rule.onRoot().getBoundsInRoot()
        val b = rule.onNodeWithText(text).assertIsDisplayed().getBoundsInRoot()
        assertTrue("$text за краем: $b vs $root", b.right <= root.right + 0.5.dp && b.left >= 0.dp)
    }

    @Test @Config(qualifiers = "w320dp-h640dp", fontScale = 1.6f)
    fun idleThenReadyFitNarrowPhone() {
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        vm.update = upd
        rule.setContent { UpdateBanner(vm, upd) }
        rule.onNodeWithText("Доступно обновление 9.9").assertIsDisplayed()
        inBounds("Скачать"); inBounds("Позже")

        val f = File.createTempFile("upd", ".apk")
        vm.updateState = AppViewModel.UpdateState.Ready(f)
        rule.waitForIdle()
        inBounds("Установить")

        vm.updateState = AppViewModel.UpdateState.Failed("Не удалось скачать: тест")
        rule.waitForIdle()
        inBounds("Повторить"); inBounds("Через браузер")
        f.delete()
    }

    @Test fun downloadingShowsPercent() {
        val vm = AppViewModel(RuntimeEnvironment.getApplication())
        vm.update = upd
        vm.updateState = AppViewModel.UpdateState.Downloading(0.42f)
        rule.setContent { UpdateBanner(vm, upd) }
        rule.onNodeWithText("42%").assertIsDisplayed()
        rule.onNodeWithText("Отмена").assertIsDisplayed()
    }

    @Test fun sha256Hex() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", UpdateInstaller.sha256(ByteArray(0)))
    }
}
