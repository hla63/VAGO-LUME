package bolt.core

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Étapes du test guidé, dans l'ordre. */
enum class TestStep(private val fr: String, private val en: String, /** Impossible sans liaison avec le Bolt. */ val needsBolt: Boolean = true) {
    PERMISSIONS("Autorisations", "Permissions", false),
    CONNECTION("Connexion au Bolt", "Connection to the Bolt", false),
    PROFILES("Musique et appels par le Bolt", "Music and calls through the Bolt"),
    MIC("Micro", "Microphone"),
    HOTWORD("« OK Google »", "“OK Google”"),
    SHORT("Bouton : un appui", "Button: one press"),
    DOUBLE("Bouton : deux appuis", "Button: two presses"),
    LONG("Bouton : maintenir", "Button: hold"),
    PHONE_SOUND("Son du téléphone", "Phone sound"),
    BOLT_SOUND("Sons du Bolt", "Bolt sounds"),
    LEDS("Voyants", "Lights"),
    GEMINI("Question à Gemini", "Question to Gemini");

    val title get() = tr(fr, en)
}

enum class Verdict(val mark: String, private val fr: String, private val en: String) {
    OK("✓", "réussi", "passed"), WARN("!", "à regarder", "to review"), FAIL("✗", "échec", "failed"), SKIPPED("–", "passé", "skipped");

    val label get() = tr(fr, en)
}

data class TestResult(val verdict: Verdict, val detail: String = "")

/** Mesure la voix reçue du Bolt et la garde en mémoire, le temps de la réécouter. Rien n'est écrit ni envoyé. */
class VoiceMeter(private val maxSeconds: Int = 10) : VoiceSink {
    data class Level(val seconds: Double, val peak: Int, val clippedPercent: Double, val voiceDb: Double, val noiseDb: Double) {
        /** Écart entre les moments forts et les moments calmes. */
        val contrastDb: Double get() = voiceDb - noiseDb
    }

    private var rate = 16_000
    private var pcm = ShortArray(0)
    private var n = 0
    @Volatile var started = false
        private set
    /** Niveau du dernier morceau reçu, de 0 à 1, pour l'affichage. */
    @Volatile var live = 0f
        private set

    @Synchronized fun reset() { pcm = ShortArray(0); n = 0; started = false; live = 0f }

    @Synchronized override fun onVoiceStart(params: VoiceParams) {
        rate = params.sampleRate; pcm = ShortArray(rate * maxSeconds); n = 0; started = true
    }

    @Synchronized override fun onPcm(samples: ShortArray) {
        val k = minOf(samples.size, pcm.size - n)
        samples.copyInto(pcm, n, 0, k); n += k
        live = ((db(samples, 0, samples.size) + 60) / 50).toFloat().coerceIn(0f, 1f)
    }

    @Synchronized override fun onVoiceEnd() { live = 0f }

    @Synchronized fun recording(): Pair<ShortArray, Int> = pcm.copyOf(n) to rate

    /** Null si aucun son n'est arrivé. */
    @Synchronized fun level(): Level? {
        if (n == 0) return null
        var peak = 0; var clipped = 0
        for (i in 0 until n) { val a = abs(pcm[i].toInt()); peak = max(peak, a); if (a >= 32_700) clipped++ }
        val w = rate / 10
        val parts = (0..n - w step w).map { db(pcm, it, w) }.sorted().ifEmpty { listOf(db(pcm, 0, n)) }
        return Level(n.toDouble() / rate, peak, clipped * 100.0 / n, parts[(parts.size - 1) * 9 / 10], parts[(parts.size - 1) / 10])
    }

    private fun db(s: ShortArray, off: Int, len: Int): Double {
        if (len == 0) return -96.0
        var e = 0.0
        for (i in off until off + len) e += s[i].toDouble() * s[i]
        return max(-96.0, 20 * log10(sqrt(e / len) / 32768 + 1e-9))
    }

    companion object {
        /** Seuils choisis sans mesure sur le vrai Bolt : le bilan donne aussi les chiffres, pour les ajuster. */
        fun judge(l: Level?): TestResult {
            if (l == null) return TestResult(Verdict.FAIL, tr("le micro s'ouvre mais aucun son n'arrive", "the microphone opens but no sound arrives"))
            val d = tr("%.1f s, crête %d %%, voix %.0f dB, bruit %.0f dB", "%.1f s, peak %d%%, voice %.0f dB, noise %.0f dB").format(appLocale(), l.seconds, l.peak * 100 / 32768, l.voiceDb, l.noiseDb)
            return when {
                l.peak < 100 -> TestResult(Verdict.FAIL, tr("silence complet ($d)", "complete silence ($d)"))
                l.clippedPercent > 1 -> TestResult(Verdict.WARN, tr("son saturé ($d)", "clipped sound ($d)"))
                l.contrastDb < 4 -> TestResult(Verdict.WARN, tr("voix peu distincte du bruit ($d)", "voice barely louder than the noise ($d)"))
                else -> TestResult(Verdict.OK, d)
            }
        }
    }
}

object TestReport {
    /** « 9 réussis, 1 échec, 2 passés » ; n'énumère que ce qui existe. */
    fun summary(r: Map<TestStep, TestResult>): String {
        fun n(v: Verdict) = r.values.count { it.verdict == v }
        fun s(k: Int, one: String, many: String) = if (k == 0) null else "$k ${if (k == 1) one else many}"
        return listOfNotNull(s(n(Verdict.OK), tr("réussi", "passed"), tr("réussis", "passed")), s(n(Verdict.WARN), tr("à regarder", "to review"), tr("à regarder", "to review")),
            s(n(Verdict.FAIL), tr("échec", "failed"), tr("échecs", "failed")), s(n(Verdict.SKIPPED), tr("passé", "skipped"), tr("passés", "skipped"))).joinToString(", ").ifEmpty { tr("rien de testé", "nothing tested") }
    }

    fun line(s: TestStep, r: TestResult?) = if (r == null) tr("– ${s.title} : pas fait", "– ${s.title}: not done") else
        tr("${r.verdict.mark} ${s.title} : ", "${r.verdict.mark} ${s.title}: ") + listOf(r.verdict.label, r.detail).filter { it.isNotEmpty() }.joinToString(", ")

    /** Texte à envoyer. [log] : lignes du journal écrites pendant le test. */
    fun text(date: String, device: String, r: Map<TestStep, TestResult>, log: List<String>): String = buildString {
        appendLine(tr("BILAN DU TEST GUIDÉ DU BOLT, $date", "BOLT GUIDED TEST REPORT, $date"))
        appendLine(device)
        appendLine(summary(r))
        appendLine()
        TestStep.entries.forEach { appendLine(line(it, r[it])) }
        if (log.isNotEmpty()) {
            appendLine(); appendLine(tr("JOURNAL DU TEST", "TEST LOG"))
            log.forEach { appendLine(it) }
        }
    }
}
