package app.pictureshow.core

/** More zeros than this at the end of a file are room the server hasn't written to yet. */
private const val ZEROS_AT_END = 16

/**
 * APP-11: whether [bytes] are a picture from its first byte to its last. Jellyfin scales a picture the first time a size
 * of it is asked for, and answers whoever asks for the same one meanwhile with the file it is still writing: empty, cut
 * short, or its full length with nothing in the rest. Most decoders draw such a file with its lower part gray. A kind of
 * file this doesn't know is taken as whole unless it is empty or ends in zeros.
 */
fun isWholePicture(bytes: ByteArray): Boolean {
    fun at(index: Int) = bytes[index].toInt() and 0xFF
    fun says(index: Int, text: String) =
        index >= 0 && index + text.length <= bytes.size && text.indices.all { at(index + it) == text[it].code }
    val size = bytes.size
    if (size == 0 || size >= ZEROS_AT_END && (size - ZEROS_AT_END until size).all { bytes[it] == 0.toByte() }) return false
    return when {
        size >= 2 && at(0) == 0xFF && at(1) == 0xD8 -> size >= 4 && at(size - 2) == 0xFF && at(size - 1) == 0xD9
        says(1, "PNG") -> says(size - 8, "IEND")
        says(0, "RIFF") -> says(8, "WEBP") && (3 downTo 0).fold(0L) { sum, i -> sum * 256 + at(4 + i) } + 8 == size.toLong()
        else -> true
    }
}
