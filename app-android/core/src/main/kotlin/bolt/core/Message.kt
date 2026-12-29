package bolt.core

import java.io.ByteArrayOutputStream

/**
 * Message AudioWear observé sur les canaux RFCOMM :
 * `[groupe 1 octet][commande 1 octet][longueur 16 bits gros-boutiste][charge utile]`.
 */
class BoltMessage(val group: Int, val command: Int, val payload: ByteArray) {
    init {
        require(group in 0..255 && command in 0..255) { tr("groupe/commande hors limites", "group/command out of range") }
        require(payload.size <= 0xFFFF) { tr("charge utile trop longue", "payload too long") }
    }

    fun encode(): ByteArray {
        val out = ByteArray(4 + payload.size)
        out[0] = group.toByte()
        out[1] = command.toByte()
        out[2] = (payload.size ushr 8).toByte()
        out[3] = payload.size.toByte()
        payload.copyInto(out, 4)
        return out
    }

    val tag: String get() = "%02x/%02x".format(group, command)

    override fun toString() = tr("BoltMessage($tag, ${payload.size} o)", "BoltMessage($tag, ${payload.size} B)")
    override fun equals(other: Any?) = other is BoltMessage && group == other.group &&
        command == other.command && payload.contentEquals(other.payload)
    override fun hashCode() = (group * 31 + command) * 31 + payload.contentHashCode()
}

/**
 * Réassemble un flux d'octets RFCOMM en messages. Un réassembleur par canal.
 * Aucune resynchronisation n'est tentée : si le flux est corrompu, les messages suivants seront faux ;
 * [maxPayload] sert de garde-fou (un en-tête absurde vide le tampon et incrémente [resets]).
 */
class MessageReassembler(private val maxPayload: Int = 4096) {
    private var buf = ByteArray(1024)
    private var len = 0

    /** Nombre de fois où le tampon a été vidé car un en-tête annonçait plus de [maxPayload] octets. */
    var resets = 0
        private set

    val pendingBytes: Int get() = len

    fun feed(data: ByteArray, off: Int = 0, n: Int = data.size - off): List<BoltMessage> {
        if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n))
        data.copyInto(buf, len, off, off + n)
        len += n
        val out = ArrayList<BoltMessage>()
        var pos = 0
        while (len - pos >= 4) {
            val plen = ((buf[pos + 2].toInt() and 0xFF) shl 8) or (buf[pos + 3].toInt() and 0xFF)
            if (plen > maxPayload) { resets++; pos = len; break }
            if (len - pos < 4 + plen) break
            out.add(BoltMessage(buf[pos].toInt() and 0xFF, buf[pos + 1].toInt() and 0xFF,
                buf.copyOfRange(pos + 4, pos + 4 + plen)))
            pos += 4 + plen
        }
        if (pos > 0) { buf.copyInto(buf, 0, pos, len); len -= pos }
        return out
    }

    fun clear() { len = 0 }
}

fun concat(vararg parts: ByteArray): ByteArray {
    val o = ByteArrayOutputStream()
    for (p in parts) o.write(p)
    return o.toByteArray()
}
