package com.collection.tracker.core

import com.collection.tracker.core.notify.ReminderPolicy
import com.collection.tracker.core.notify.ReminderState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

class ReminderPolicyTest {
    private val saigon = ZoneId.of("Asia/Ho_Chi_Minh")

    private fun at(localIso: String): Long = OffsetDateTime.parse(localIso).toInstant().toEpochMilli()

    @Test
    fun nextNoonBeforeAndAfterNoonAndExactlyAtNoon() {
        val before = at("2026-12-22T09:00:00+07:00")
        assertEquals(at("2026-12-22T12:00:00+07:00"), ReminderPolicy.nextNoon(before, saigon))
        val after = at("2026-12-22T13:00:00+07:00")
        assertEquals(at("2026-12-23T12:00:00+07:00"), ReminderPolicy.nextNoon(after, saigon))
        val atNoon = at("2026-12-22T12:00:00+07:00")
        assertEquals(at("2026-12-23T12:00:00+07:00"), ReminderPolicy.nextNoon(atNoon, saigon))
        assertEquals(at("2026-12-22T12:00:00+07:00"), ReminderPolicy.nextNoon(at("2026-12-22T09:59:59+07:00"), saigon))
    }

    @Test
    fun timezoneChangeRecomputesNoonForSameInstant() {
        val instant = at("2026-12-22T04:30:00+00:00") // 11:30 tại Sài Gòn, 04:30 UTC
        assertEquals(at("2026-12-22T05:00:00+00:00"), ReminderPolicy.nextNoon(instant, saigon))
        assertEquals(at("2026-12-22T12:00:00+00:00"), ReminderPolicy.nextNoon(instant, ZoneId.of("UTC")))
        assertNotEquals(
            ReminderPolicy.nextNoon(instant, saigon),
            ReminderPolicy.nextNoon(instant, ZoneId.of("UTC"))
        )
    }

    @Test
    fun customCheckTimeIsUsedAfterSettingsChangeAndDefaultsToNoon() {
        val now = at("2026-12-22T09:00:00+07:00")
        assertEquals(at("2026-12-22T12:00:00+07:00"), ReminderPolicy.nextNoon(now, saigon))
        assertEquals(at("2026-12-22T09:30:00+07:00"), ReminderPolicy.nextCheck(now, saigon, 9, 30))
        assertEquals(at("2026-12-23T08:15:00+07:00"), ReminderPolicy.nextCheck(now, saigon, 8, 15))
    }

    @Test
    fun failureRemindsAtMostOncePerLocalDayAndDoesNotScheduleShortRetry() {
        val now = at("2026-12-22T12:05:00+07:00")
        val first = ReminderPolicy.afterCheck(ReminderState(), succeeded = false, now = now, zone = saigon)
        assertTrue(first.shouldNotify)
        assertEquals("2026-12-22", first.state.lastReminderDay)
        val second = ReminderPolicy.afterCheck(first.state, succeeded = false, now = now + 60_000, zone = saigon)
        assertFalse(second.shouldNotify)
        assertFalse(second.shouldCancel)
        val nextDay = ReminderPolicy.afterCheck(first.state, succeeded = false, now = at("2026-12-23T12:05:00+07:00"), zone = saigon)
        assertTrue(nextDay.shouldNotify)
        assertEquals("2026-12-23", nextDay.state.lastReminderDay)
        val next = ReminderPolicy.nextNoon(now, saigon)
        assertEquals(at("2026-12-23T12:00:00+07:00"), next)
        assertTrue(next - now > 23L * 60L * 60L * 1000L)
    }

    @Test
    fun successfulCheckCancelsReminderButKeepsDailyLimit() {
        val now = at("2026-12-22T12:05:00+07:00")
        val reminded = ReminderPolicy.afterCheck(ReminderState(), false, now, saigon)
        val success = ReminderPolicy.afterCheck(reminded.state, true, now + 60_000, saigon)
        assertTrue(success.shouldCancel)
        assertFalse(success.shouldNotify)
        val failAgainSameDay = ReminderPolicy.afterCheck(success.state, false, now + 120_000, saigon)
        assertFalse(failAgainSameDay.shouldNotify)
    }

    @Test
    fun reminderMessagesMatchWarpAndLoginCases() {
        val network = ReminderPolicy.messageFor(networkFailure = true, loginExpired = false)
        assertEquals("Chưa kiểm tra được chương mới", network.title)
        assertEquals("Bật WARP rồi bấm Kiểm tra", network.text)
        val login = ReminderPolicy.messageFor(networkFailure = false, loginExpired = true)
        assertEquals("Cần đăng nhập lại NetTruyen", login.title)
        assertTrue(login.text.contains("đăng nhập lại"))
    }

    @Test
    fun openAppChecksOnlyWhenPreviousCheckIsAtLeastThirtyMinutesOld() {
        val now = at("2026-12-22T12:00:00+07:00")
        assertTrue(ReminderPolicy.shouldCheckOnOpen(null, now))
        assertFalse(ReminderPolicy.shouldCheckOnOpen(now - 29L * 60L * 1000L, now))
        assertTrue(ReminderPolicy.shouldCheckOnOpen(now - 30L * 60L * 1000L, now))
    }
}
