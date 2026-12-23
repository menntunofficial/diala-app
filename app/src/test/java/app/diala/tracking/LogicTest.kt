package app.diala.tracking

import app.diala.data.net.DayHours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class LogicTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private fun ist(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(ist).toInstant().toEpochMilli()

    // ---------------------------------------------------------------- numbers
    @Test fun `numbers normalise to E164 with +91 default`() {
        assertEquals("+919876500011", Logic.normalizeNumber("98765 00011"))
        assertEquals("+919876500011", Logic.normalizeNumber("09876500011"))
        assertEquals("+919876500011", Logic.normalizeNumber("919876500011"))
        assertEquals("+919876500011", Logic.normalizeNumber("+91-98765-00011"))
        assertEquals("+14155550100", Logic.normalizeNumber("+1 415 555 0100"))
        assertEquals("+971501234567", Logic.normalizeNumber("00971501234567"))
        assertNull(Logic.normalizeNumber("Private"))
        assertNull(Logic.normalizeNumber(""))
    }

    @Test fun `same number compares the last ten digits`() {
        assertTrue(Logic.sameNumber("+919876500011", "09876500011"))
        assertFalse(Logic.sameNumber("+919876500011", "+919876500012"))
        assertFalse(Logic.sameNumber(null, "+919876500011"))
    }

    // ---------------------------------------------------------------- call log
    @Test fun `call types map to API directions`() {
        assertEquals("incoming", Logic.direction(1)); assertEquals("outgoing", Logic.direction(2))
        assertEquals("missed", Logic.direction(3)); assertEquals("rejected", Logic.direction(5))
        assertEquals("blocked", Logic.direction(6)); assertNull(Logic.direction(99))
    }

    @Test fun `device call id is stable for the same row`() {
        assertEquals(Logic.deviceCallId(42, 1_766_000_000_123), Logic.deviceCallId(42, 1_766_000_000_999))
        assertTrue(Logic.deviceCallId(42, 1_766_000_000_000) != Logic.deviceCallId(43, 1_766_000_000_000))
    }

    @Test fun `work SIM filter handles OEM account id forms`() {
        val ids = setOf("2", "89911000000012345678", "a1b2c3handle")
        // Pixel / Samsung: subscription id
        assertTrue(Logic.isWorkSim("2", ids, 2, 1, iccIdKnown = true))
        // Xiaomi / Realme: ICCID, sometimes with a trailing F
        assertTrue(Logic.isWorkSim("89911000000012345678", ids, 2, 1, true))
        assertTrue(Logic.isWorkSim("89911000000012345678F", ids, 2, 1, true))
        // TelecomManager handle id
        assertTrue(Logic.isWorkSim("a1b2c3handle", ids, 2, 1, true))
        // personal SIM: never
        assertFalse(Logic.isWorkSim("1", ids, 2, 1, true))
        assertFalse(Logic.isWorkSim("89911000000099999999", ids, 2, 1, true))
        assertFalse(Logic.isWorkSim(null, ids, 2, 1, true))
        assertFalse(Logic.isWorkSim("", ids, 2, 1, true))
    }

    @Test fun `slot-index form only when nothing better is known`() {
        assertTrue(Logic.isWorkSim("1", emptySet(), null, 1, iccIdKnown = false))
        assertFalse(Logic.isWorkSim("0", emptySet(), null, 1, iccIdKnown = false))
        assertFalse(Logic.isWorkSim("1", emptySet(), 3, 1, iccIdKnown = false)) // "1" is another subscription id here
    }

    @Test fun `deleted rows are detected`() {
        val tracked = mapOf("10-1" to 10L, "11-1" to 11L, "12-1" to 12L)
        assertEquals(listOf("11-1"), Logic.deletedIds(tracked, setOf(10L, 12L, 13L)))
        assertTrue(Logic.deletedIds(tracked, setOf(10L, 11L, 12L)).isEmpty())
    }

    // ---------------------------------------------------------------- working hours
    @Test fun `working hours use the tenant time zone`() {
        val hours = mapOf("mon" to DayHours("09:30", "18:30"), "sun" to DayHours(off = true))
        val monMorningIst = ist(2026, 12, 21, 10, 0)            // Monday 10:00 IST
        val monEarlyIst = ist(2026, 12, 21, 9, 0)
        val sunday = ist(2026, 12, 20, 11, 0)
        assertTrue(Logic.inWorkingHours(monMorningIst, hours, "Asia/Kolkata"))
        assertFalse(Logic.inWorkingHours(monEarlyIst, hours, "Asia/Kolkata"))
        assertTrue(Logic.inWorkingHours(monEarlyIst, hours, "Asia/Kolkata", graceMinutes = 30))
        assertFalse(Logic.inWorkingHours(sunday, hours, "Asia/Kolkata"))
        assertTrue(Logic.inWorkingHours(sunday, emptyMap(), "Asia/Kolkata")) // no hours set = always
    }

    // ---------------------------------------------------------------- recording file names
    private val samsungPatterns = listOf(
        ".*?(?P<number>\\+?\\d{6,15}).*?_(?P<ts>\\d{8}[_-]?\\d{6}|\\d{4}-\\d{2}-\\d{2}[ _-]\\d{2}-\\d{2}-\\d{2})\\.(m4a|amr)$",
        ".*_(?P<ts>\\d{8}[_-]?\\d{6}|\\d{4}-\\d{2}-\\d{2}[ _-]\\d{2}-\\d{2}-\\d{2})\\.(m4a|amr)$",
    )

    @Test fun `samsung file name with number and time`() {
        val m = Logic.parseFileName("Call recording +919876500011_261221_101530.m4a", emptyList(), ist)
        assertEquals("+919876500011", m.number)
        assertEquals(ist(2026, 12, 21, 10, 15, 30), m.timestamp)
        val s = Logic.parseFileName("Rahul +919876500011_20261221_101530.m4a", samsungPatterns, ist)
        assertEquals("+919876500011", s.number)
        assertEquals(ist(2026, 12, 21, 10, 15, 30), s.timestamp)
    }

    @Test fun `xiaomi file name`() {
        val m = Logic.parseFileName("9876500011(9876500011)_20261221101530.mp3", emptyList(), ist)
        assertEquals("+919876500011", m.number)
        assertEquals(ist(2026, 12, 21, 10, 15, 30), m.timestamp)
    }

    @Test fun `oppo and vivo file names with dashes`() {
        val o = Logic.parseFileName("Rahul Sharma 2026-12-21 10-15-30.m4a", emptyList(), ist)
        assertNull(o.number)
        assertEquals(ist(2026, 12, 21, 10, 15, 30), o.timestamp)
        val v = Logic.parseFileName("09876500011_20261221-101530.m4a", emptyList(), ist)
        assertEquals("+919876500011", v.number)
        assertEquals(ist(2026, 12, 21, 10, 15, 30), v.timestamp)
        val d = Logic.parseFileName("Rahul 98765-00011 2026-12-21 10-15-30.amr", emptyList(), ist)
        assertEquals("+919876500011", d.number)
    }

    @Test fun `file with neither number nor time`() {
        val m = Logic.parseFileName("Recording 7.m4a", emptyList(), ist)
        assertNull(m.number); assertNull(m.timestamp)
    }

    // ---------------------------------------------------------------- matching
    private val t0 = ist(2026, 12, 21, 10, 0)
    private val calls = listOf(
        Logic.CallRef("a", "+919876500011", t0, 120),
        Logic.CallRef("b", "+919876500022", t0 + 30_000, 45),
        Logic.CallRef("c", "+919876500033", t0 + 60_000, 300),
    )

    @Test fun `three candidates - closest duration wins when no number in file`() {
        val hit = Logic.match(t0 + 70_000, null, 44, calls)
        assertEquals("b", hit?.deviceCallId)
        val hit2 = Logic.match(t0 + 70_000, null, 290, calls)
        assertEquals("c", hit2?.deviceCallId)
    }

    @Test fun `number in file name narrows the match`() {
        assertEquals("a", Logic.match(t0 + 70_000, "09876500011", 44, calls)?.deviceCallId)
    }

    @Test fun `file time at the call's end matches`() {
        val end = t0 + 120_000 + 5_000
        assertEquals("a", Logic.match(end, "+919876500011", 120, calls)?.deviceCallId)
    }

    @Test fun `outside 90 seconds does not match`() {
        assertNull(Logic.match(t0 - 95_000, "+919876500011", 120, listOf(calls[0])))
        assertNull(Logic.match(t0 + 120_000 + 95_000, "+919876500011", 120, listOf(calls[0])))
    }

    @Test fun `missed calls never match a recording`() {
        assertNull(Logic.match(t0, null, 10, listOf(Logic.CallRef("m", "+919876500011", t0, 0))))
    }

    @Test fun `time zone edge - UTC file time still matches an IST call`() {
        val fileUtc = LocalDateTime.of(2026, 12, 21, 4, 30, 40).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals("a", Logic.match(fileUtc, null, 120, listOf(calls[0]))?.deviceCallId)
    }

    @Test fun `personal-SIM recordings are ignored, near-misses reported`() {
        assertFalse(Logic.nearWorkCall(t0 + 3 * 3600_000, calls))
        assertTrue(Logic.nearWorkCall(t0 + 5 * 60_000, calls))
    }

    @Test fun `backend python named groups convert`() {
        assertEquals("12345678", Logic.javaPattern("(?P<number>\\d+)")?.find("x12345678")?.groups?.get("number")?.value)
    }

    @Test fun `recording retry backoff 1-5-15-60 minutes`() {
        assertEquals(60_000, Logic.recordingBackoffMs(0)); assertEquals(5 * 60_000L, Logic.recordingBackoffMs(1))
        assertEquals(15 * 60_000L, Logic.recordingBackoffMs(2)); assertEquals(60 * 60_000L, Logic.recordingBackoffMs(9))
    }

    @Test fun `mime types`() {
        assertEquals("audio/mp4", Logic.mimeFor("a.m4a")); assertEquals("audio/amr", Logic.mimeFor("b.AMR"))
        assertEquals("audio/mpeg", Logic.mimeFor("c.mp3"))
    }
}
