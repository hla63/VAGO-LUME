package bolt.core

import java.io.File
import java.io.RandomAccessFile

/** Écriture WAV PCM 16 bits mono. */
object Wav {
    fun header(dataBytes: Int, sampleRate: Int, channels: Int = 1): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + dataBytes).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort())
        b.putInt(sampleRate).putInt(sampleRate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        b.put("data".toByteArray()).putInt(dataBytes)
        return b.array()
    }

    fun encode(samples: ShortArray, sampleRate: Int): ByteArray {
        val data = java.nio.ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (s in samples) data.putShort(s)
        return concat(header(samples.size * 2, sampleRate), data.array())
    }
}

/** Fichier WAV écrit au fil de l'eau ; l'en-tête est corrigé à la fermeture (et à chaque [flushHeader]). */
class StreamingWav(file: File, private val sampleRate: Int) : AutoCloseable {
    private val raf = RandomAccessFile(file, "rw")
    private var dataBytes = 0L
    private var closed = false

    init {
        try { raf.setLength(0); raf.write(Wav.header(0, sampleRate)) }
        catch (e: java.io.IOException) { raf.close(); throw e }      // mémoire pleine : ne pas garder le fichier ouvert
    }

    val samplesWritten: Long get() = dataBytes / 2

    @Synchronized fun write(samples: ShortArray) {
        if (closed) return
        val bb = java.nio.ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (s in samples) bb.putShort(s)
        raf.write(bb.array())
        dataBytes += samples.size * 2
    }

    @Synchronized fun flushHeader() {
        if (closed) return
        val pos = raf.filePointer
        raf.seek(0); raf.write(Wav.header(dataBytes.toInt(), sampleRate)); raf.seek(pos)
    }

    @Synchronized override fun close() {
        if (closed) return
        flushHeader(); closed = true; raf.close()
    }
}
