package bolt.core

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.util.Locale

class AgendaTest {
    private val before = Locale.getDefault()
    @Before fun french() = Locale.setDefault(Locale.FRANCE)
    @After fun restore() = Locale.setDefault(before)

    private val now = LocalDateTime.parse("2026-12-27T17:00")
    private fun t(s: String) = LocalDateTime.parse(s)

    @Test fun periods() {
        assertEquals(t("2026-12-28T00:00") to t("2026-12-29T00:00"), Agenda.period("2026-12-28", null, now)); assertEquals(now to now.plusDays(30), Agenda.period(null, null, now))
        assertEquals(t("2026-12-28T00:00") to t("2027-01-01T00:00"), Agenda.period("2026-12-28", "2026-12-31", now)); assertEquals(t("2026-12-28T14:00"), Agenda.period("2026-12-28T14:00:00Z", null, now)!!.first)
        for ((a, b) in listOf("demain" to null, "2026-12-28" to "2026-12-01", "2026-01-01" to "2026-12-31", "2026-02-30" to null)) assertNull(a, Agenda.period(a, b, now))
    }

    @Test fun listing() {
        val l = listOf(Meeting("soir", t("2026-12-28T20:00"), t("2026-12-28T21:00"), false), Meeting("fête", t("2026-12-28T00:00"), t("2026-12-29T00:00"), true),
            Meeting("veille", t("2026-12-27T00:00"), t("2026-12-28T00:00"), true), Meeting("en cours", t("2026-12-27T23:30"), t("2026-12-28T00:30"), false), Meeting("après", t("2026-12-29T00:00"), t("2026-12-29T01:00"), false))
        val (a, b) = Agenda.period("2026-12-28", null, now)!!
        assertEquals(listOf("en cours", "fête", "soir"), Agenda.within(l, a, b).map { it.title })
        val r = Agenda.answer(Agenda.within(l, a, b), a, b)["appointments"] as List<*>
        assertEquals("lundi 28 décembre 2026, toute la journée", (r[1] as Map<*, *>)["when"]); assertEquals("lundi 28 décembre 2026 20:00, fin 21:00", (r[2] as Map<*, *>)["when"])
        val many = List(20) { Meeting("x", now, now.plusHours(1), false) }; assertEquals(15, (Agenda.answer(many, a, b)["appointments"] as List<*>).size); assertTrue("5 autres" in Agenda.answer(many, a, b)["note"].toString())
        assertNotNull(Json.write(Agenda.answer(l, a, b)))
    }

    @Test fun creation() {
        fun c(ti: String?, a: String?, b: String? = null) = Agenda.create(ti, a, b, null, now)
        val m = c("  Dentiste\n", "2026-12-29T14:30").first!!
        assertEquals("Dentiste", m.title); assertEquals(t("2026-12-29T15:30"), m.end); assertEquals("mardi 29 décembre, de 14 heures 30 à 15 heures 30", Agenda.spoken(m, now))
        assertEquals("vendredi premier janvier 2027, toute la journée", Agenda.spoken(c("Congé", "2027-01-01").first!!, now)); assertEquals("du lundi 28 décembre au mercredi 30 décembre", Agenda.spoken(c("Stage", "2026-12-28", "2026-12-30").first!!, now))
        assertEquals("lundi 28 décembre, de midi à 13 heures", Agenda.spoken(c("x", "2026-12-28T12:00").first!!, now)); assertNotNull("aujourd'hui, journée entière", c("x", "2026-12-27").first)
        for (x in listOf(c("", "2026-12-29"), c("x", null), c("x", "mardi"), c("x", "2026-12-27T09:00"), c("x", "2026-12-26"), c("x", "2026-12-29T10:00", "2026-12-29T09:00"), c("x", "2026-12-29T10:00", "2026-12-30"), c("x", "2040-01-01"))) { assertNull(x.first); assertTrue(x.second.isNotEmpty()) }
    }

    @Test fun addIsConsentHereOnly() {
        val w = setOf("ajoute")
        assertEquals(Consent.Answer.YES, Consent.of("oui, ajoute-le", w)); assertEquals(Consent.Answer.YES, Consent.of("Ajoute", w)); assertEquals(Consent.Answer.NO, Consent.of("oui mais ajoute le lieu", w))
        assertEquals(Consent.Answer.NO, Consent.of("ne l'ajoute pas", w)); assertEquals(Consent.Answer.NO, Consent.of("ajoute merci"))
    }

    /** Constaté le 31/12/2026 : « demain » envoyé avec l'année en cours était refusé comme déjà passé. */
    @Test fun newYear() {
        val eve = LocalDateTime.parse("2026-12-31T14:40")
        val h = Agenda.calendarHint(eve); assertTrue(h, "demain : vendredi 1 janvier 2027 (2027-01-01)" in h && "Aujourd'hui : jeudi 31 décembre 2026 (2026-12-31)" in h && "2027-01-07" in h)
        val m = Agenda.create("Dentiste", "2026-01-01T14:30", "2026-01-01T16:00", null, eve).first!!
        assertEquals(t("2027-01-01T14:30"), m.start); assertEquals(t("2027-01-01T16:00"), m.end); assertEquals("vendredi premier janvier 2027, de 14 heures 30 à 16 heures", Agenda.spoken(m, eve))
        assertEquals(t("2027-01-02T00:00"), Agenda.create("Congé", "2026-01-01", null, null, eve).first!!.end)
        assertNull("ce matin", Agenda.create("x", "2026-12-31T09:00", null, null, eve).first); assertNull(Agenda.create("x", "2026-06-01T09:00", null, null, eve).first)
        assertTrue("2026-12-31" in Agenda.create("x", "2026-12-30", null, null, eve).second)
    }

    @Test fun hardPlaceNames() {
        val l = listOf("Plougastel-Daoulas", "Rome")
        for (x in listOf("plougastel daoulas", "Plus Castel Daoulas", "Plougastelle d'Aoulas", "Plougastel-Daoulas, Finistère")) assertEquals("Plougastel-Daoulas", ContactMatch.place(x, l))
        for (x in listOf("Daoulas", "Brest", "Romorantin", "gare", "12 rue de Rome, Lille")) assertEquals(x, ContactMatch.place(x, l))
        assertEquals("Rome", ContactMatch.place("Rume", l)); assertEquals("Paris", ContactMatch.place("Paris", emptyList()))
    }

    @Test fun english() {
        Locale.setDefault(Locale.US)
        fun m(a: String, b: String? = null) = Agenda.create("x", a, b, null, now).first!!
        assertEquals("Tuesday, December 29, from 2:30 PM to 3:30 PM", Agenda.spoken(m("2026-12-29T14:30"), now)); assertEquals("Friday, January 1, 2027, all day", Agenda.spoken(m("2027-01-01"), now))
        assertEquals("Monday, December 28, from noon to 1 PM", Agenda.spoken(m("2026-12-28T12:00"), now)); assertEquals("from Monday, December 28 to Wednesday, December 30", Agenda.spoken(m("2026-12-28", "2026-12-30"), now))
        assertTrue("tomorrow: Monday, December 28, 2026 (2026-12-28)" in Agenda.calendarHint(now))
    }
}
