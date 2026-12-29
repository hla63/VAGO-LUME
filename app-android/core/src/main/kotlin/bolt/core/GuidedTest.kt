package bolt.core

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Étapes du test guidé, dans l'ordre. */
enum class TestStep(val title: String, /** Impossible sans liaison avec le Bolt. */ val needsBolt: Boolean = true) {
    PERMISSIONS("Autorisations", false),
    CONNECTION("Connexion au Bolt", false),
    PROFILES("Musique et appels par le Bolt"),
    MIC("Micro"),
    HOTWORD("« OK Google »"),
    SHORT("Bouton : un appui"),
    DOUBLE("Bouton : deux appuis"),
    LONG("Bouton : maintenir"),
    PHONE_SOUND("Son du téléphone"),
    BOLT_SOUND("Sons du Bolt"),
    LEDS("Voyants"),
    GEMINI("Question à Gemini")
}

enum class Verdict(val mark: String, val label: String) {
    OK("✓", "réussi"), WARN("!", "à regarder"), FAIL("✗", "échec"), SKIPPED("–", "passé")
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
            if (l == null) return TestResult(Verdict.FAIL, "le micro s'ouvre mais aucun son n'arrive")
            val d = "%.1f s, crête %d %%, voix %.0f dB, bruit %.0f dB".format(java.util.Locale.FRANCE, l.seconds, l.peak * 100 / 32768, l.voiceDb, l.noiseDb)
            return when {
                l.peak < 100 -> TestResult(Verdict.FAIL, "silence complet ($d)")
                l.clippedPercent > 1 -> TestResult(Verdict.WARN, "son saturé ($d)")
                l.contrastDb < 4 -> TestResult(Verdict.WARN, "voix peu distincte du bruit ($d)")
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
        return listOfNotNull(s(n(Verdict.OK), "réussi", "réussis"), s(n(Verdict.WARN), "à regarder", "à regarder"),
            s(n(Verdict.FAIL), "échec", "échecs"), s(n(Verdict.SKIPPED), "passé", "passés")).joinToString(", ").ifEmpty { "rien de testé" }
    }

    fun line(s: TestStep, r: TestResult?) = if (r == null) "– ${s.title} : pas fait" else
        "${r.verdict.mark} ${s.title} : " + listOf(r.verdict.label, r.detail).filter { it.isNotEmpty() }.joinToString(", ")

    /** Texte à envoyer. [log] : lignes du journal écrites pendant le test. */
    fun text(date: String, device: String, r: Map<TestStep, TestResult>, log: List<String>): String = buildString {
        appendLine("BILAN DU TEST GUIDÉ DU BOLT, $date")
        appendLine(device)
        appendLine(summary(r))
        appendLine()
        TestStep.entries.forEach { appendLine(line(it, r[it])) }
        if (log.isNotEmpty()) {
            appendLine(); appendLine("JOURNAL DU TEST")
            log.forEach { appendLine(it) }
        }
    }
}
