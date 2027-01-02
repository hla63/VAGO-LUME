package bolt.app

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import bolt.core.Agenda
import bolt.core.Meeting
import bolt.core.ToolResult
import bolt.core.tr
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Agenda du téléphone : lecture, et ajout après relecture et accord ([Accord]). Rien n'est modifié ni supprimé.
 * Aucun titre, date ni lieu dans le journal ; notes et invités ne sont jamais lus.
 */
object CalendarActions {
    /** Agenda choisi pour les ajouts ; vide = automatique. */
    val target = MutableStateFlow("")

    data class Cal(val id: String, val name: String, val main: Boolean)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("actions", Context.MODE_PRIVATE)
    fun init(ctx: Context) { target.value = prefs(ctx).getString("calendar", "")!! }
    fun setTarget(ctx: Context, id: String) { target.value = id; prefs(ctx).edit().putString("calendar", id).apply() }

    private fun has(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun allowed(ctx: Context) = has(ctx, Manifest.permission.READ_CALENDAR) && has(ctx, Manifest.permission.WRITE_CALENDAR)
    private val nothing get() = tr("Rien n'est ajouté.", "Nothing has been added.")

    /** Bloque le temps de la lecture : à appeler hors du fil principal. */
    fun read(ctx: Context, from: String?, to: String?): Map<String, Any?> {
        if (!allowed(ctx)) return ToolResult.error(PhoneActions.denied).response
        val (a, b) = Agenda.period(from, to, LocalDateTime.now()) ?: return ToolResult.error(tr("période illisible ou de plus de 3 mois", "period unreadable or longer than 3 months")).response
        // Un jour de marge : les journées entières sont enregistrées en temps universel. Le tri fin se fait ensuite
        val uri = Instances.CONTENT_URI.buildUpon().let {
            ContentUris.appendId(it, millis(a.minusDays(1))); ContentUris.appendId(it, millis(b.plusDays(1))); it.build() }
        val l = ArrayList<Meeting>()
        ctx.contentResolver.query(uri, arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY, Instances.EVENT_LOCATION),
            "${Instances.VISIBLE} = 1 AND (${Instances.SELF_ATTENDEE_STATUS} IS NULL OR ${Instances.SELF_ATTENDEE_STATUS} != 2) AND (${Instances.STATUS} IS NULL OR ${Instances.STATUS} != 2)",
            null, Instances.BEGIN)?.use { c ->
            while (c.moveToNext()) {
                val all = c.getInt(3) != 0
                val zone: ZoneId = if (all) ZoneOffset.UTC else ZoneId.systemDefault()
                fun t(i: Int) = LocalDateTime.ofInstant(Instant.ofEpochMilli(c.getLong(i)), zone)
                l += Meeting(c.getString(0).orEmpty().trim(), t(1), t(2), all, c.getString(4).orEmpty().trim())
            }
        } ?: return ToolResult.error(tr("agenda du téléphone illisible", "the phone's calendar can't be read")).response
        val found = Agenda.within(l, a, b)
        BoltEngine.log(tr("AGENDA : ${found.size} rendez-vous trouvé(s)", "CALENDAR: ${found.size} appointment(s) found"))
        return Agenda.answer(found, a, b)
    }

    private fun millis(t: LocalDateTime) = t.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Agendas où l'on peut écrire, le principal en premier. */
    fun calendars(ctx: Context): List<Cal> {
        if (!allowed(ctx)) return emptyList()
        val l = ArrayList<Cal>()
        ctx.contentResolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.IS_PRIMARY, Calendars.OWNER_ACCOUNT, Calendars.ACCOUNT_NAME),
            "${Calendars.VISIBLE} = 1 AND ${Calendars.CALENDAR_ACCESS_LEVEL} >= ${Calendars.CAL_ACCESS_CONTRIBUTOR}", null, null)?.use { c ->
            while (c.moveToNext()) l += Cal(c.getString(0), c.getString(1).orEmpty(), c.getInt(2) != 0 || c.getString(3) != null && c.getString(3) == c.getString(4))
        }
        return l.sortedByDescending { it.main }
    }

    fun add(ctx: Context, title: String?, from: String?, to: String?, place: String?): ToolResult {
        if (!allowed(ctx)) return ToolResult.error(PhoneActions.denied)
        val now = LocalDateTime.now()
        val (m, why) = Agenda.create(title, from, to, place, now)
        if (m == null) return ToolResult.error(why)
        val all = calendars(ctx)
        val cal = all.firstOrNull { it.id == target.value } ?: all.firstOrNull() ?: return ToolResult.error(tr("aucun agenda modifiable sur le téléphone", "no editable calendar on the phone"))
        // Le nom d'un agenda Google est souvent une adresse mail : inutile de la dire
        val where = if (all.size > 1 && '@' !in cal.name && cal.name.isNotBlank()) tr("Dans l'agenda ${cal.name}. ", "In the ${cal.name} calendar. ") else ""
        return Accord.propose(Accord.Item(tr("AGENDA", "CALENDAR"), listOf(tr("Nouveau rendez-vous : ${m.title}.", "New appointment: ${m.title}."), Agenda.spoken(m, now) + ".",
            (if (m.place.isEmpty()) "" else tr("Lieu : ${m.place}. ", "Place: ${m.place}. ")) + where + tr("Je l'ajoute ?", "Shall I add it?")), nothing, setOf("ajoute", "ajouter", "ajoutes", "note", "noter", "add", "add it")) { insert(ctx, m, cal) })
    }

    private fun insert(ctx: Context, m: Meeting, cal: Cal) {
        val zone: ZoneId = if (m.allDay) ZoneOffset.UTC else ZoneId.systemDefault()
        fun t(x: LocalDateTime) = x.atZone(zone).toInstant().toEpochMilli()
        val v = ContentValues().apply {
            put(Events.CALENDAR_ID, cal.id.toLong()); put(Events.TITLE, m.title)
            put(Events.DTSTART, t(m.start)); put(Events.DTEND, t(m.end))
            put(Events.ALL_DAY, if (m.allDay) 1 else 0); put(Events.EVENT_TIMEZONE, if (m.allDay) "UTC" else zone.id)
            if (m.place.isNotEmpty()) put(Events.EVENT_LOCATION, m.place)
        }
        val ok = try { ctx.contentResolver.insert(Events.CONTENT_URI, v) != null } catch (e: RuntimeException) { BoltEngine.log(tr("ERR AGENDA : ${e.javaClass.simpleName}", "ERR CALENDAR: ${e.javaClass.simpleName}")); false }
        BoltEngine.log(if (ok) tr("AGENDA : rendez-vous ajouté", "CALENDAR: appointment added") else tr("ERR AGENDA : ajout refusé", "ERR CALENDAR: adding refused"))
        Speaker.say(if (ok) tr("C'est ajouté.", "It's been added.") else tr("Le téléphone a refusé l'ajout. ", "The phone refused to add it. ") + nothing)
    }
}
