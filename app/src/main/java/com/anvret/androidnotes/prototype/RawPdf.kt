package com.anvret.androidnotes.prototype

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.DeflaterOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Writes a PDF by hand, without any of the libraries being tried: the test files must not depend on
 * what they test. The fonts F1 (Helvetica) and F2 (Helvetica bold) are in every page.
 *
 * @param protection encrypts the file (RC4 128 bits, PDF 1.4)
 */
class RawPdf(private val protection: Protection? = null) {
    /** @param user empty: the file opens without a password, but forbids changes */
    class Protection(val user: String, val owner: String)

    private val objects = ArrayList<(OutputStream, Rc4Key?) -> Unit>()
    private val pages = ArrayList<Int>()

    /** Extra entries of the catalog, such as `/Names`. */
    var catalog = ""

    /** Object 1: the catalog, 2: the pages, 3 and 4: the fonts. */
    init {
        repeat(4) { objects += { _, _ -> } }
    }

    /** Returns the object number of the next object added. */
    val nextNumber: Int
        get() = objects.size + 1

    fun addObject(body: String): Int {
        objects += { out, key -> out.write(encryptStrings(body, key)) }
        return objects.size
    }

    fun addStream(entries: String, data: ByteArray): Int = addStream(entries, true) { data }

    /** @param data asked for when the file is written, so that 100 images are never in memory */
    fun addStream(entries: String, compressed: Boolean, data: () -> ByteArray): Int {
        objects += { out, key ->
            val stored = if (compressed) deflate(data()) else data()
            val written = key?.apply(stored) ?: stored
            val filter = if (compressed) "/Filter /FlateDecode " else ""
            out.ascii("<< $entries $filter/Length ${written.size} >>\nstream\n")
            out.write(written)
            out.ascii("\nendstream")
        }
        return objects.size
    }

    /**
     * @param entries of the page, with its `/MediaBox`
     * @param images the image objects, named Im0, Im1...
     */
    fun addPage(entries: String, content: String, images: List<Int> = emptyList()): Int {
        val contents = addStream("", content.toByteArray(Charsets.ISO_8859_1))
        val xObjects = images.withIndex().joinToString(" ") { "/Im${it.index} ${it.value} 0 R" }
        val number =
            addObject(
                "<< /Type /Page /Parent 2 0 R $entries /Contents $contents 0 R /Resources " +
                    "<< /Font << /F1 3 0 R /F2 4 0 R >> /XObject << $xObjects >> >> >>",
            )
        pages += number
        return number
    }

    fun bytes(): ByteArray = ByteArrayOutputStream().also(::writeTo).toByteArray()

    fun writeTo(output: OutputStream) {
        val out = CountingStream(output)
        val key = protection?.let(::FileKey)
        out.ascii("%PDF-1.6\n%\u00e2\u00e3\u00cf\u00d3\n")
        val font = "<< /Type /Font /Subtype /Type1 /Encoding /WinAnsiEncoding /BaseFont /"
        val fixed =
            mapOf(
                1 to "<< /Type /Catalog /Pages 2 0 R $catalog >>",
                2 to
                    "<< /Type /Pages /Count ${pages.size} /Kids [" +
                        pages.joinToString(" ") { "$it 0 R" } +
                        "] >>",
                3 to "${font}Helvetica >>",
                4 to "${font}Helvetica-Bold >>",
            )
        val offsets = LongArray(objects.size)
        for ((index, write) in objects.withIndex()) {
            offsets[index] = out.count
            out.ascii("${index + 1} 0 obj\n")
            val objectKey = key?.forObject(index + 1)
            val body = fixed[index + 1]
            if (body != null) out.write(encryptStrings(body, objectKey)) else write(out, objectKey)
            out.ascii("\nendobj\n")
        }
        val xref = out.count
        out.ascii("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        for (offset in offsets) out.ascii(String.format(Locale.ROOT, "%010d 00000 n \n", offset))
        val encrypt = key?.trailer.orEmpty()
        out.ascii(
            "trailer\n<< /Size ${objects.size + 1} /Root 1 0 R $encrypt >>\n" +
                "startxref\n$xref\n%%EOF\n",
        )
    }

    /** In an encrypted file, every string is encrypted: those of the links too. */
    private fun encryptStrings(body: String, key: Rc4Key?): ByteArray {
        if (key == null) return body.toByteArray(Charsets.ISO_8859_1)
        val encrypted =
            Regex("\\(([^)]*)\\)").replace(body) {
                "<" + hex(key.apply(it.groupValues[1].toByteArray(Charsets.ISO_8859_1))) + ">"
            }
        return encrypted.toByteArray(Charsets.ISO_8859_1)
    }

    private fun deflate(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }
}

private fun OutputStream.ascii(text: String) = write(text.toByteArray(Charsets.ISO_8859_1))

private class CountingStream(private val out: OutputStream) : OutputStream() {
    var count = 0L
        private set

    override fun write(byte: Int) {
        out.write(byte)
        count++
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        out.write(bytes, offset, length)
        count += length
    }
}

private fun hex(bytes: ByteArray) =
    bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 0xFF) }

private class Rc4Key(private val key: ByteArray) {
    fun apply(data: ByteArray): ByteArray =
        Cipher.getInstance("RC4").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "RC4"))
            doFinal(data)
        }
}

/** The standard security handler, revision 3 (PDF 32000-1, 7.6.3). */
private class FileKey(protection: RawPdf.Protection) {
    private val id = md5("AndroidNotes prototype".toByteArray())
    private val key: ByteArray
    val trailer: String

    init {
        // Printing only.
        val permissions = -3904 + 4
        var ownerKey = md5(padded(protection.owner))
        repeat(50) { ownerKey = md5(ownerKey) }
        val owner = manyTimes(ownerKey, padded(protection.user))
        val permissionBytes = ByteArray(4) { (permissions shr (8 * it)).toByte() }
        var fileKey = md5(padded(protection.user) + owner + permissionBytes + id)
        repeat(50) { fileKey = md5(fileKey) }
        key = fileKey
        val user = manyTimes(key, md5(PADDING + id)) + ByteArray(16)
        trailer =
            "/Encrypt << /Filter /Standard /V 2 /R 3 /Length 128 /P $permissions " +
                "/O <${hex(owner)}> /U <${hex(user)}> >> /ID [<${hex(id)}> <${hex(id)}>]"
    }

    fun forObject(number: Int): Rc4Key {
        val suffix =
            byteArrayOf(number.toByte(), (number shr 8).toByte(), (number shr 16).toByte(), 0, 0)
        return Rc4Key(md5(key + suffix))
    }

    private fun manyTimes(key: ByteArray, data: ByteArray): ByteArray {
        var result = data
        for (round in 0..19) {
            val roundKey = ByteArray(key.size) { (key[it].toInt() xor round).toByte() }
            result = Rc4Key(roundKey).apply(result)
        }
        return result
    }

    private fun padded(password: String) =
        (password.toByteArray(Charsets.ISO_8859_1) + PADDING).copyOf(32)

    private fun md5(bytes: ByteArray) = MessageDigest.getInstance("MD5").digest(bytes)

    private companion object {
        val PADDING =
            ("28BF4E5E4E758A4164004E56FFFA01082E2E00B6D0683E802F0CA9FE6453697A")
                .chunked(2) { it.toString().toInt(16).toByte() }
                .toByteArray()
    }
}
