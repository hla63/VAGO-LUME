package bolt.core

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** Rendez-vous lu dans le téléphone. Journée entière : [end] est le lendemain du dernier jour, à minuit. */
data class Meeting(val title: String, val start: LocalDateTime, val end: LocalDateTime, val allDay: Boolean, val place: String = "")

/** Dates échangées avec Gemini et dites à voix haute. */
object Agenda {
    const val MAX = 15
    private val day get() = DateTimeFormatter.ofPattern(tr("EEEE d MMMM yyyy", "EEEE, MMMM d, yyyy"), appLocale())

    /** « 2026-12-28 » ou « 2026-12-28T14:30 » ; un fuseau éventuel est ignoré, l'heure dite est toujours locale. */
    fun parse(s: String?): Pair<LocalDateTime, Boolean>? {
        val t = s?.trim()?.replace(' ', 'T') ?: return null
        return try {
            if ('T' !in t) LocalDate.parse(t).atStartOfDay() to false
            else LocalDateTime.parse(t.replace(Regex("(Z|[+-]\\d\\d:?\\d\\d)$"), "")) to true
        } catch (_: DateTimeParseException) { null }
    }

    /**
     * Dates des prochains jours, écrites en toutes lettres pour Gemini : le 31 décembre, « demain » change aussi d'année,
     * et une année fausse ferait refuser le rendez-vous comme déjà passé.
     */
    fun calendarHint(now: LocalDateTime): String {
        val d = now.toLocalDate()
        fun one(n: Long) = d.plusDays(n).let { "${day.format(it)} ($it)" }
        return tr("Aujourd'hui : ${one(0)} ; demain : ${one(1)} ; après-demain : ${one(2)} ; ensuite : ", "Today: ${one(0)}; tomorrow: ${one(1)}; the day after tomorrow: ${one(2)}; then: ") +
            (3L..7L).joinToString(tr(", ", "; ")) { one(it) } + tr(". Utilise ces dates, année comprise, dans les fonctions.", ". Use these dates, including the year, in the functions.")
    }

    /** Date passée d'environ un an : l'année n'a pas suivi (« demain » dit le 31 décembre). Rend la date corrigée si elle tombe dans les 60 jours, sinon null. */
    fun nextYear(t: LocalDateTime, now: LocalDateTime): LocalDateTime? =
        t.plusYears(1).takeIf { it >= now && it <= now.plusDays(60) }

    /** Période demandée ; sans date, les 30 prochains jours. null si elle est illisible, à l'envers ou de plus de 3 mois. */
    fun period(from: String?, to: String?, now: LocalDateTime): Pair<LocalDateTime, LocalDateTime>? {
        val a = if (from == null) now to true else parse(from) ?: return null
        val b = if (to == null) (if (from == null) now.plusDays(30) else a.first.toLocalDate().plusDays(1).atStartOfDay())
            else parse(to)?.let { (d, hour) -> if (hour) d else d.plusDays(1) } ?: return null
        return if (b <= a.first || Duration.between(a.first, b).toDays() > 93) null else a.first to b
    }

    fun within(l: List<Meeting>, from: LocalDateTime, to: LocalDateTime) = l.filter {
        if (it.allDay) it.end > from.toLocalDate().atStartOfDay() && it.start < to
        else it.start < to && (it.end > from || it.start == from)
    }.sortedWith(compareBy({ it.start }, { !it.allDay }))

    fun answer(l: List<Meeting>, from: LocalDateTime, to: LocalDateTime): Map<String, Any?> {
        val r = LinkedHashMap<String, Any?>()
        r["period"] = tr("du ${day.format(from)} ${clock(from.toLocalTime())} au ${day.format(to)} ${clock(to.toLocalTime())}", "from ${day.format(from)} ${clock(from.toLocalTime())} to ${day.format(to)} ${clock(to.toLocalTime())}")
        r["appointments"] = l.take(MAX).map { m ->
            LinkedHashMap<String, Any?>().also {
                it["title"] = m.title.ifEmpty { tr("sans titre", "untitled") }.take(120)
                it["when"] = if (m.allDay) whenDays(m) else "${day.format(m.start)} ${clock(m.start.toLocalTime())}" + tr(", fin ", ", until ") +
                    (if (m.end.toLocalDate() == m.start.toLocalDate()) "" else day.format(m.end) + " ") + clock(m.end.toLocalTime())
                if (m.place.isNotEmpty()) it["place"] = m.place.take(120)
            }
        }
        if (l.isEmpty()) r["note"] = tr("aucun rendez-vous sur cette période", "no appointments in this period")
        if (l.size > MAX) r["note"] = tr("liste coupée : ${l.size - MAX} autres rendez-vous plus tard dans la période", "list cut short: ${l.size - MAX} more appointments later in the period")
        return r
    }

    private fun whenDays(m: Meeting) = m.end.toLocalDate().minusDays(1).let { last ->
        if (last <= m.start.toLocalDate()) tr("${day.format(m.start)}, toute la journée", "${day.format(m.start)}, all day") else tr("du ${day.format(m.start)} au ${day.format(last)}, journées entières", "from ${day.format(m.start)} to ${day.format(last)}, full days") }

    private fun clock(t: LocalTime) = "%02d:%02d".format(t.hour, t.minute)

    /** Rendez-vous à ajouter, ou explication du refus. Sans fin précisée : une heure, ou la journée si aucune heure n'est dite. */
    fun create(title: String?, from: String?, to: String?, place: String?, now: LocalDateTime): Pair<Meeting?, String> {
        val name = title?.replace(Regex("[\\p{Cntrl}\\s]+"), " ")?.trim().orEmpty()
        if (name.isEmpty()) return null to tr("titre manquant : demande-le", "title missing: ask for it")
        var (start, hour) = parse(from) ?: return null to tr("date de début manquante ou illisible, format attendu ${now.toLocalDate().plusDays(1)}T14:30", "start date missing or unreadable, expected format ${now.toLocalDate().plusDays(1)}T14:30")
        var end = if (to == null) (if (hour) start.plusHours(1) else start.plusDays(1))
            else parse(to)?.let { (d, h) -> if (hour != h) null else if (h) d else d.plusDays(1) } ?: return null to tr("date de fin illisible", "unreadable end date")
        if (end <= start) return null to tr("la fin est avant le début", "the end is before the start")
        // Sans risque : la date complète est relue à voix haute et attend un « oui »
        if (if (hour) start < now else end <= now) {
            val s = nextYear(start, now) ?: return null to tr("cette date est déjà passée, nous sommes le ${now.toLocalDate()} : vérifie-la avec la personne", "this date has already passed, today is ${now.toLocalDate()}: check it with the person")
            end = s.plus(Duration.between(start, end)); start = s
        }
        if (start > now.plusYears(5) || Duration.between(start, end).toDays() > 60) return null to tr("date trop lointaine ou durée trop longue", "date too far away or duration too long")
        return Meeting(name.take(200), start, end, !hour, place?.trim().orEmpty().take(200)) to ""
    }

    fun dayName(x: LocalDateTime, now: LocalDateTime): String = day.format(x).let { if (x.year == now.year) it.removeSuffix(" ${x.year}").removeSuffix(",") else it }.let { if (tr("fr", "en") == "fr") it.replace(" 1 ", " premier ") else it }
    fun hour(x: LocalDateTime) = when { x.minute == 0 && x.hour == 0 -> tr("minuit", "midnight"); x.minute == 0 && x.hour == 12 -> tr("midi", "noon")
        tr("fr", "en") == "en" -> DateTimeFormatter.ofPattern(if (x.minute == 0) "h a" else "h:mm a", Locale.US).format(x)
        else -> "${x.hour} heure${if (x.hour > 1) "s" else ""}" + if (x.minute == 0) "" else " ${x.minute}" }

    /** Relecture à voix haute. L'année n'est dite que si ce n'est pas l'année en cours. */
    fun spoken(m: Meeting, now: LocalDateTime): String {
        fun d(x: LocalDateTime) = dayName(x, now)
        fun h(x: LocalDateTime) = hour(x)
        return if (m.allDay) {
            val last = m.end.minusDays(1)
            if (last <= m.start) tr("${d(m.start)}, toute la journée", "${d(m.start)}, all day") else tr("du ${d(m.start)} au ${d(last)}", "from ${d(m.start)} to ${d(last)}")
        } else if (m.end.toLocalDate() == m.start.toLocalDate()) tr("${d(m.start)}, de ${h(m.start)} à ${h(m.end)}", "${d(m.start)}, from ${h(m.start)} to ${h(m.end)}")
        else tr("du ${d(m.start)} à ${h(m.start)}, au ${d(m.end)} à ${h(m.end)}", "from ${d(m.start)} at ${h(m.start)} to ${d(m.end)} at ${h(m.end)}")
    }
}
