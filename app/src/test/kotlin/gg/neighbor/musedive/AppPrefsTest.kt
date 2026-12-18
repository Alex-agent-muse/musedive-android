package gg.neighbor.musedive

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class AppPrefsTest {
    @Test fun voiceChatSurvivesReopeningPreferences() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = AppPrefs(app)
        val chat = checkNotNull(prefs.voiceChat())
        assertEquals(4, chat.version())
        assertEquals(chat, prefs.voiceChat())
        assertEquals(chat, AppPrefs(app).voiceChat())
    }
}
