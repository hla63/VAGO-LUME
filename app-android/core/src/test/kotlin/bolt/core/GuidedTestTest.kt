package bolt.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class GuidedTestTest {
    private fun tone(ms: Int, amp: Int) = ShortArray(16 * ms) { (amp * sin(2 * PI * 440 * it / 16000)).toInt().toShort() }
    private fun meter(vararg parts: ShortArray) = VoiceMeter().apply { onVoiceStart(VoiceParams()); parts.forEach { p -> p.toList().chunked(128).forEach { onPcm(it.toShortArray()) } }; onVoiceEnd() }

    @Test fun `voix nette sur fond calme`() {
        val m = meter(tone(1000, 60), tone(1000, 8000), tone(1000, 60))
        val r = VoiceMeter.judge(m.level())
        assertEquals(r.detail, Verdict.OK, r.verdict)
        assertEquals(3.0, m.level()!!.seconds, 0.01)
        assertEquals(48_000, m.recording().first.size)
    }

    @Test fun `silence, bruit constant, saturation et absence de son`() {
        assertEquals(Verdict.FAIL, VoiceMeter.judge(meter(ShortArray(32_000)).level()).verdict)
        assertEquals(Verdict.WARN, VoiceMeter.judge(meter(tone(2000, 3000)).level()).verdict)
        assertEquals(Verdict.WARN, VoiceMeter.judge(meter(tone(1000, 60), ShortArray(16_000) { if (it % 40 < 20) 32767 else -32768 }).level()).verdict)
        assertEquals(Verdict.FAIL, VoiceMeter.judge(meter().level()).verdict)
    }

    @Test fun `la mémoire est bornée et un nouvel essai repart de zéro`() {
        val m = VoiceMeter(1).apply { onVoiceStart(VoiceParams()); onPcm(tone(3000, 5000)) }
        assertEquals(16_000, m.recording().first.size)
        m.reset()
        assertNull(m.level()); assertFalse(m.started)
        m.onPcm(tone(10, 5000))         // trame tardive après remise à zéro : ignorée, sans erreur
        assertNull(m.level())
    }

    @Test fun `le bilan cite chaque étape, même non faite`() {
        val r = mapOf(TestStep.MIC to TestResult(Verdict.OK, "3,0 s"), TestStep.LEDS to TestResult(Verdict.FAIL), TestStep.LONG to TestResult(Verdict.SKIPPED))
        assertEquals("1 réussi, 1 échec, 1 passé", TestReport.summary(r))
        val t = TestReport.text("26/12/2026", "Appli 0.2", r, listOf("12:00:00.000  TX"))
        TestStep.entries.forEach { assertTrue(it.title, t.contains(it.title)) }
        assertTrue(t.contains("✓ Micro : réussi, 3,0 s")); assertTrue(t.contains("– Question à Gemini : pas fait")); assertTrue(t.contains("12:00:00.000  TX"))
    }
}
