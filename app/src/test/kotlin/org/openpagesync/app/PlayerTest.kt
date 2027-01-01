package org.openpagesync.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val three = Book(
    "b", "Three", Language.EN,
    listOf(BookFile("content://a", "a.mp3", 100_000), BookFile("content://b", "b.mp3", 50_000), BookFile("content://c", "c.mp3", 20_000)),
)

class PlaylistTest {
    @Test fun locateMapsToFileAndOffset() {
        assertEquals(FilePosition(0, 0), Playlist.locate(three, 0))
        assertEquals(FilePosition(0, 99_999), Playlist.locate(three, 99_999))
        assertEquals(FilePosition(1, 0), Playlist.locate(three, 100_000))
        assertEquals(FilePosition(2, 5_000), Playlist.locate(three, 155_000))
    }

    @Test fun locateClamps() {
        assertEquals(FilePosition(0, 0), Playlist.locate(three, -5))
        assertEquals(FilePosition(2, 20_000), Playlist.locate(three, 999_999))
        assertEquals(FilePosition(0, 0), Playlist.locate(three.copy(files = emptyList()), 10))
    }

    @Test fun bookMsRoundTrips() {
        for (t in listOf(0L, 1L, 99_999L, 100_000L, 149_999L, 170_000L)) {
            val p = Playlist.locate(three, t)
            assertEquals(t, Playlist.bookMs(three, p.fileIndex, p.positionMs))
        }
        assertEquals(170_000L, Playlist.bookMs(three, 9, 99_999_999))
        assertEquals(0L, Playlist.bookMs(three, -1, -1))
    }

    @Test fun skipCrossesFileBoundaries() {
        assertEquals(FilePosition(1, 10_000), Playlist.skipForward(three, 80_000))
        assertEquals(FilePosition(0, 90_000), Playlist.skipBack(three, 120_000))
        assertEquals(FilePosition(0, 0), Playlist.skipBack(three, 10_000))
        assertEquals(FilePosition(2, 20_000), Playlist.skipForward(three, 165_000))
    }

    @Test fun elapsedAndRemaining() {
        assertEquals(30_000, Playlist.elapsed(three, 30_000))
        assertEquals(140_000, Playlist.remaining(three, 30_000))
        assertEquals(0, Playlist.remaining(three, 999_999))
        assertEquals("-0:02:20", Playlist.remainingLabel(three, 30_000))
    }

    @Test fun speeds() {
        assertEquals(listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f), Playlist.SPEEDS)
        assertEquals(2.0f, Playlist.nearestSpeed(3f))
        assertEquals(1.25f, Playlist.nearestSpeed(1.3f))
        assertEquals("1.25x", Playlist.speedLabel(1.25f))
        assertEquals("1.0x", Playlist.speedLabel(1f))
        assertEquals("1.5x", Playlist.speedLabel(1.5f))
    }
}

class ResumeTest {
    @Test fun jsonRoundTripKeepsResumeAndSpeed() {
        val b = three.copy(resumePositionMs = 123_456, playbackSpeed = 1.5f)
        val back = LibraryJson.read(LibraryJson.write(listOf(b))).single()
        assertEquals(123_456, back.resumePositionMs)
        assertEquals(1.5f, back.playbackSpeed)
    }

    @Test fun oldLibraryWithoutFieldsDefaults() {
        val json = """{"version":1,"books":[{"id":"x","title":"T","language":"en","files":[]}]}"""
        val b = LibraryJson.read(json).single()
        assertEquals(0L, b.resumePositionMs)
        assertEquals(1f, b.playbackSpeed)
    }

    @Test fun updatesClamp() {
        assertEquals(170_000, Resume.withPosition(three, 999_999).resumePositionMs)
        assertEquals(0, Resume.withPosition(three, -4).resumePositionMs)
        assertEquals(1.75f, Resume.withSpeed(three, 1.7f).playbackSpeed)
    }

    @Test fun startPosition() {
        assertEquals(FilePosition(1, 5_000), Resume.startPosition(three.copy(resumePositionMs = 105_000)))
        assertEquals(FilePosition(0, 0), Resume.startPosition(three.copy(resumePositionMs = 170_000)))
    }
}

class SleepTimerTest {
    @Test fun startModes() {
        assertEquals(15 * 60_000L, SleepTimer().start(SleepMode.MIN_15).remainingMs)
        assertEquals(30 * 60_000L, SleepTimer().start(SleepMode.MIN_30).remainingMs)
        assertEquals(45 * 60_000L, SleepTimer().start(SleepMode.MIN_45).remainingMs)
        assertEquals(60 * 60_000L, SleepTimer().start(SleepMode.MIN_60).remainingMs)
        assertTrue(SleepTimer().start(SleepMode.END_OF_FILE).active)
        assertFalse(SleepTimer().start(SleepMode.OFF).active)
    }

    @Test fun ticksCountDownAndPauseAtZero() {
        var t = SleepTimer().start(SleepMode.MIN_15)
        var s = t.tick(60_000)
        assertFalse(s.pause)
        assertEquals(14 * 60_000L, s.timer.remainingMs)
        t = s.timer
        s = t.tick(14 * 60_000L)
        assertTrue(s.pause)
        assertFalse(s.timer.active)
    }

    @Test fun pausedTimerIgnoresTicks() {
        val t = SleepTimer().start(SleepMode.MIN_30).pause()
        assertEquals(t, t.tick(10_000).timer)
        assertEquals(30 * 60_000L - 1_000, t.resume().tick(1_000).timer.remainingMs)
    }

    @Test fun cancel() {
        assertEquals(SleepTimer(), SleepTimer().start(SleepMode.MIN_45).cancel())
    }

    @Test fun endOfFile() {
        val t = SleepTimer().start(SleepMode.END_OF_FILE)
        assertFalse(t.tick(10_000_000).pause)
        val s = t.onFileEnded()
        assertTrue(s.pause)
        assertFalse(s.timer.active)
        assertFalse(SleepTimer().start(SleepMode.MIN_15).onFileEnded().pause)
    }

    @Test fun display() {
        assertEquals("", SleepTimer().display)
        assertEquals("End of file", SleepTimer().start(SleepMode.END_OF_FILE).display)
        assertEquals("15:00", SleepTimer().start(SleepMode.MIN_15).display)
        assertEquals("0:01", SleepTimer.formatRemaining(1))
        assertEquals("1:05", SleepTimer.formatRemaining(65_000))
    }
}

class PlayerSourceTest {
    private class FakeAccess(var access: Boolean = false) : PlayerAccess {
        var asked = 0
        override fun hasAccess(): Boolean { asked++; return access }
        override fun activeSessions(): List<PlayerSession> = emptyList()
        override fun seekTo(key: String, positionMs: Long) = false
    }

    private var seeked: Pair<Book, Long>? = null
    private fun builtIn(s: PlaybackSnapshot?) = PlayerSource.BuiltIn({ s }, { b, ms -> seeked = b to ms })

    @Test fun builtInIsDefaultAndNeverTouchesAccess() {
        val access = FakeAccess()
        val src = PlayerSource.select(false, builtIn(null)) { PlayerSource.External(access) { null } }
        assertIs<PlayerSource.BuiltIn>(src)
        assertEquals(PlayerView.BuiltInIdle, src.view(three))
        assertEquals(0, access.asked)
    }

    @Test fun builtInViewWhenBookLoaded() {
        val v = builtIn(PlaybackSnapshot("b", 42_000, false, fileName = "a.mp3")).view(three)
        assertEquals(PlayerView.BuiltIn(42_000, false, "a.mp3"), v)
        assertEquals(42_000L, v.bookMs)
        assertEquals(PlayerView.BuiltInIdle, builtIn(PlaybackSnapshot("other", 1, true)).view(three))
    }

    @Test fun externalOverride() {
        val access = FakeAccess()
        val src = PlayerSource.select(true, builtIn(null)) { PlayerSource.External(access) { null } }
        assertIs<PlayerSource.External>(src)
        assertEquals(PlayerView.NoAccess, src.view(three))
        assertEquals(1, access.asked)
    }

    @Test fun jumpSeeksBuiltInOnlyWhenCalled() {
        val src = builtIn(PlaybackSnapshot("b", 1_000, true))
        src.view(three)
        assertEquals(null, seeked)
        src.jump(three, src.view(three), 500_000)
        assertEquals(three to 170_000L, seeked)
    }
}
