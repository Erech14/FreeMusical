package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.player.NowPlayingPlugin
import com.example.player.TrackApiConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NowPlayingPluginTest {

  @Test
  fun `plugin file uses the plugin extension`() {
    assertEquals("freemusical_now_playing.plugin", NowPlayingPlugin.FILE_NAME)
    assertTrue(NowPlayingPlugin.FILE_NAME.endsWith(".plugin"))
  }

  @Test
  fun `source is packaged as an asset`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val source = NowPlayingPlugin.source(context)
    assertTrue(source.contains("__id__ = \"freemusical_save_music\""))
    assertTrue(source.contains("class FreeMusicalMusicProfile(BasePlugin)"))
  }

  @Test
  fun `source defaults to loopback host`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertTrue(NowPlayingPlugin.source(context).contains("DEFAULT_HOST = \"127.0.0.1\""))
  }

  @Test
  fun `source uses the configured http port`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    TrackApiConfig.setHttpPort(context, 43210)

    assertEquals(43210, TrackApiConfig.httpPort(context))
    assertTrue(NowPlayingPlugin.source(context).contains("DEFAULT_PORT = 43210"))
  }
}
