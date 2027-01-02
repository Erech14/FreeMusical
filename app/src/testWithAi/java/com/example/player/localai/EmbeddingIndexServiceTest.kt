package com.example.player.localai

import android.app.Notification
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class EmbeddingIndexServiceTest {
    @Test
    fun servicePostsNotificationBeforeAnalysisAndReleasesPriorityOnStop() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = Intent(context, EmbeddingIndexService::class.java)
        val controller = Robolectric.buildService(EmbeddingIndexService::class.java, intent).create()
        try {
            controller.startCommand(0, 1)
            val service = shadowOf(controller.get())
            assertTrue(IndexAnalysis.foregroundActive)
            assertEquals("music_indexing", service.lastForegroundNotification.channelId)
            assertTrue(service.lastForegroundNotification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        } finally {
            controller.destroy()
        }
        assertFalse(IndexAnalysis.foregroundActive)
    }
}
