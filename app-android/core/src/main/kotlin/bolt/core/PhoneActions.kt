package bolt.core

import java.text.Normalizer

/** Actions proposées à Gemini. Les noms de fonctions et leurs valeurs ne dépendent pas de la langue ; les descriptions, si. */
object PhoneTools {
    const val NAVIGATE = "start_navigation"
    const val MUSIC = "music"
    const val CALL = "call_contact"
    const val WHERE = "my_location"
    const val AGENDA = "read_calendar"
    const val AGENDA_ADD = "add_appointment"
    const val CONFIRM = "confirm"
    val MUSIC_ACTIONS = listOf("play", "pause", "next", "previous", "louder", "quieter")
    val NUMBER_TYPES = listOf("mobile", "home", "work")

    private fun text(d: String, values: List<String>? = null): Map<String, Any?> =
        linkedMapOf<String, Any?>("type" to "STRING", "description" to d).also { if (values != null) it["enum"] = values }

    private fun tool(name: String, d: String, props: Map<String, Any?>, required: List<String>) = mapOf(
        "name" to name, "description" to d,
        "parameters" to mapOf("type" to "OBJECT", "properties" to props, "required" to required)).let { if (props.isEmpty()) it - "parameters" else it }

    /** Relu à chaque appel : la langue peut changer. */
    val declarations: List<Map<String, Any?>> get() = listOf(
        tool(NAVIGATE, tr("Lance le guidage GPS en voiture vers une destination.", "Starts GPS driving directions to a destination."), mapOf(
            "destination" to text(tr("Adresse ou lieu, avec la ville si elle est dite. Pour son domicile, mettre exactement « home » ; pour son lieu de travail, « work ».",
                "Address or place, with the city if it was said. For the person's home, use exactly “home”; for their workplace, “work”.")),
            "app" to text(tr("Seulement si la personne nomme l'application.", "Only if the person names the app."), listOf("maps", "waze"))), listOf("destination")),
        tool(MUSIC, tr("Commande la musique du téléphone, ou cherche un artiste, un titre, une playlist.", "Controls the phone's music, or searches for an artist, a song or a playlist."), mapOf(
            "action" to text(tr("« play » pour reprendre la musique ou pour lancer une recherche ; « louder » et « quieter » règlent le volume.", "“play” to resume the music or to start a search; “louder” and “quieter” change the volume."), MUSIC_ACTIONS),
            "search" to text(tr("Artiste, titre ou playlist demandé, sinon absent.", "Requested artist, song or playlist, otherwise omitted.")),
            "app" to text(tr("Seulement si la personne nomme l'application de musique, par exemple Spotify.", "Only if the person names the music app, for example Spotify."))), listOf("action")),
        tool(CALL, tr("Appelle un contact du répertoire du téléphone. Le répertoire n'est pas visible d'ici : le téléphone cherche lui-même.",
            "Calls a contact from the phone's address book. The address book is not visible from here: the phone does the search itself."), mapOf(
            "name" to text(tr("Nom du contact, exactement comme prononcé.", "Contact name, exactly as spoken.")),
            "type" to text(tr("Seulement si la personne précise quel numéro : mobile, maison (« home ») ou travail (« work »).", "Only if the person says which number."), NUMBER_TYPES)), listOf("name")),
        tool(WHERE, tr("Donne la position actuelle du téléphone : coordonnées et adresse approximative. À utiliser seulement si la question dépend de l'endroit où se trouve la personne.",
            "Gives the phone's current location: coordinates and approximate address. Use it only if the question depends on where the person is."), emptyMap(), emptyList()),
        tool(AGENDA, tr("Lit les rendez-vous de l'agenda du téléphone sur une période. Pour « mon prochain rendez-vous », ne donner aucune date.",
            "Reads the appointments in the phone's calendar over a period. For “my next appointment”, give no date."), mapOf(
            "from" to text(tr("Date locale AAAA-MM-JJ, ou date et heure AAAA-MM-JJTHH:MM. Absent : maintenant.", "Local date YYYY-MM-DD, or date and time YYYY-MM-DDTHH:MM. Omitted: now.")),
            "to" to text(tr("Même format ; une date seule est comprise en entier. Absent : fin du jour de début, ou 30 jours si « from » est absent aussi.",
                "Same format; a date alone covers the whole day. Omitted: end of the start day, or 30 days if “from” is omitted too."))), emptyList()),
        tool(AGENDA_ADD, tr("Prépare un nouveau rendez-vous dans l'agenda. N'ajoute rien : le téléphone relit et demande l'accord.",
            "Prepares a new appointment in the calendar. Adds nothing: the phone reads it back and asks for approval."), mapOf(
            "title" to text(tr("Titre court, par exemple « Dentiste ».", "Short title, for example “Dentist”.")),
            "from" to text(tr("Date et heure locales AAAA-MM-JJTHH:MM, ou date seule AAAA-MM-JJ pour une journée entière. Si l'heure n'est pas claire, la demander d'abord.",
                "Local date and time YYYY-MM-DDTHH:MM, or date alone YYYY-MM-DD for a full day. If the time is not clear, ask for it first.")),
            "to" to text(tr("Même format que « from ». Absent si la durée n'est pas dite : une heure par défaut.", "Same format as “from”. Omitted if no duration was said: one hour by default.")),
            "place" to text(tr("Seulement si la personne donne un lieu.", "Only if the person gives a place."))), listOf("title", "from")),
        tool(CONFIRM, tr("Transmet la décision de la personne après la relecture faite par le téléphone.", "Passes on the person's decision after the phone has read the action back."), mapOf(
            "decision" to text(tr("« accept » seulement si la personne vient de donner son accord.", "“accept” only if the person has just agreed."), listOf("accept", "cancel"))), listOf("decision")))
}

data class ContactPhone(val number: String, val type: String?, val isDefault: Boolean)
data class Contact(val name: String, val phones: List<ContactPhone>)

/** Recherche dans le répertoire, sur le téléphone. */
object ContactMatch {
    sealed interface Result
    /** Correspondance sûre avec un seul contact. */
    data class One(val contact: Contact) : Result
    /** Plusieurs contacts portent ce nom. */
    data class Several(val names: List<String>) : Result
    /** Rien d'exact ; noms ressemblants, à confirmer : on n'appelle jamais sur une simple ressemblance. */
    data class Close(val names: List<String>) : Result
    object None : Result

    fun normalize(s: String): String = Normalizer.normalize(s.lowercase().replace("œ", "oe").replace("æ", "ae"), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    fun find(spoken: String, all: List<Contact>): Result {
        val q = normalize(spoken).split(' ').filter { it.isNotEmpty() }
        if (q.isEmpty()) return None
        // Le même contact existe souvent en double (compte Google, SIM, WhatsApp)
        val people = all.filter { it.phones.isNotEmpty() }.groupBy { normalize(it.name) }.filterKeys { it.isNotEmpty() }
            .map { (k, l) -> k.split(' ') to Contact(l[0].name, l.flatMap { it.phones }) }
        val exact = people.filter { it.first.sorted() == q.sorted() }.ifEmpty { people.filter { it.first.containsAll(q) } }
        if (exact.size == 1) return One(exact[0].second)
        if (exact.size > 1) return Several(exact.map { it.second.name }.sorted())
        val near = people.mapNotNull { (words, c) ->
            val d = q.map { a -> words.minOf { w -> gap(a, w) } }
            if (d.any { it == FAR }) null else d.sum() to c.name
        }.sortedWith(compareBy({ it.first }, { it.second })).map { it.second }
        return if (near.isEmpty()) None else Close(near)
    }

    /**
     * Lieu de la liste personnelle qui ressemble à ce que Gemini a compris (« Plus Castel Daoulas » = « Plougastel-Daoulas »), sinon [spoken] tel quel.
     * Un quart des lettres peut différer ; ce qui suit une virgule (département, pays) ne compte pas.
     */
    fun place(spoken: String, places: List<String>): String {
        fun squeeze(s: String) = normalize(s.substringBefore(',')).replace(" ", "")
        val q = squeeze(spoken)
        if (q.length < 4) return spoken
        return places.map { it to squeeze(it) }.filter { it.second.length >= 4 }.map { (p, n) -> Triple(p, distance(q, n), maxOf(q.length, n.length) / 4) }
            .filter { it.second <= it.third }.minByOrNull { it.second }?.first ?: spoken
    }

    /** Application dont le nom correspond : les espaces ne comptent pas (« Plex Amp » = « Plexamp »). */
    fun app(spoken: String, names: List<String>): Result {
        fun squeeze(s: String) = normalize(s).replace(" ", "")
        val q = squeeze(spoken)
        if (q.isEmpty()) return None
        names.firstOrNull { squeeze(it) == q }?.let { return One(Contact(it, emptyList())) }
        val r = find(spoken, names.distinct().map { Contact(it, listOf(ContactPhone("", null, false))) })
        if (r is None && q.length >= 4) names.distinct().filter { squeeze(it).let { n -> n.startsWith(q) || gap(q, n) != FAR } }.let { if (it.isNotEmpty()) return Close(it.sorted()) }
        return r
    }

    private const val FAR = 99

    /** Écart entre deux mots, [FAR] si trop différents. Un début de mot d'au moins 3 lettres compte comme proche. */
    private fun gap(a: String, b: String): Int {
        if (a.length >= 3 && b.startsWith(a)) return 1
        val max = if (minOf(a.length, b.length) < 4) 1 else 2
        val d = distance(a, b)
        return if (d <= max && d < minOf(a.length, b.length)) d else FAR
    }

    /** Nombre de lettres à changer pour passer d'un mot à l'autre. */
    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** Numéro à composer : celui du type demandé, sinon celui par défaut, sinon le mobile, sinon le premier. */
    fun phone(c: Contact, type: String?): ContactPhone? =
        if (type != null) c.phones.filter { it.type == type }.let { l -> l.firstOrNull { it.isDefault } ?: l.firstOrNull() }
        else c.phones.firstOrNull { it.isDefault } ?: c.phones.firstOrNull { it.type == "mobile" } ?: c.phones.firstOrNull()
}
