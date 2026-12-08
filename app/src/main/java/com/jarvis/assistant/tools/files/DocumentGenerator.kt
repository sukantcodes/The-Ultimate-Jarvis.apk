package com.jarvis.assistant.tools.files

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GenerationException(message: String) : Exception(message)

/** The output of creating a file: the bytes plus what was checked afterwards. */
class GeneratedFile(val name: String, val mime: String, val bytes: ByteArray, val notes: List<String>, val validated: Boolean)

/** Creates real files (not renamed text). Office, OpenDocument and PDF outputs are read back with the extractor to prove they open. */
class DocumentGenerator(private val extractor: DocumentExtractor = DocumentExtractor()) {
    private val textExts = setOf(
        "txt", "md", "csv", "tsv", "json", "xml", "html", "htm", "css", "js", "ts", "tsx", "jsx", "mjs",
        "kt", "java", "py", "sh", "sql", "yaml", "yml", "svg", "c", "cpp", "go", "rs", "php", "rb", "swift",
        "toml", "glsl", "vert", "frag"
    )

    /** [content] is plain text / markdown for documents, CSV text (with optional '=...' formulas) for xlsx/ods, "---" separated slides for pptx/odp. */
    fun create(name: String, rawContent: String, images: Map<String, DocImage> = emptyMap()): GeneratedFile {
        val ext = Mimes.ext(name)
        val content = if (name.isBlank() || name.contains("..") || name.startsWith("/")) rawContent else JarvisMark.apply(ext, rawContent)
        if (name.isBlank() || name.contains("..") || name.startsWith("/")) throw GenerationException("Invalid file name.")
        val notes = ArrayList<String>()
        return when {
            ext in textExts -> validateText(name, ext, content, notes)
            ext == "docx" -> check(name, docx(content, images), notes)
            ext == "xlsx" -> check(name, xlsx(content), notes)
            ext == "pptx" -> check(name, pptx(content, images), notes)
            ext == "odt" -> check(name, OpenDocumentCodec.buildOdt(content), notes)
            ext == "ods" -> check(name, OpenDocumentCodec.buildOds(content), notes)
            ext == "odp" -> check(name, OpenDocumentCodec.buildOdp(content), notes)
            ext == "odg" -> check(name, OpenDocumentCodec.buildOdg(content), notes)
            // Scripts the built-in PDF fonts lack are drawn with the phone's own fonts when running on Android.
            ext == "pdf" && AndroidPdfRenderer.available && PdfDesigner.latin(content).second ->
                GeneratedFile(name, Mimes.guess(name), AndroidPdfRenderer.render(content, images), listOf("Designed PDF drawn with the phone's fonts."), true)
            ext == "pdf" -> { val (b, n) = pdf(content, images); notes += n; check(name, b, notes) }
            else -> throw GenerationException("Can not create .$ext files. Supported: ${(textExts + setOf("docx", "xlsx", "pptx", "pdf", "odt", "ods", "odp", "odg", "zip")).sorted().joinToString()}.")
        }
    }

    private fun validateText(name: String, ext: String, content: String, notes: MutableList<String>): GeneratedFile {
        var ok = true
        when (ext) {
            "json" -> try { com.google.gson.JsonParser.parseString(content) } catch (e: Exception) { throw GenerationException("The JSON is not valid: ${e.message?.take(100)}") }
            "xml", "svg" -> XmlScan.balancedError(content)?.let { throw GenerationException("The XML is not well-formed: $it") }
            else -> ok = true
        }
        return GeneratedFile(name, Mimes.guess(name), content.toByteArray(Charsets.UTF_8), notes, ok)
    }

    private fun check(name: String, bytes: ByteArray, notes: MutableList<String>): GeneratedFile {
        val doc = try { extractor.extract(FileSource(name, null, bytes)) } catch (e: Exception) { throw GenerationException("The generated file did not pass the check: ${e.message}") }
        if (!doc.hasText) throw GenerationException("The generated file has no readable content.")
        notes += "Reopened the file after creating it: ${doc.text.length} characters read back."
        return GeneratedFile(name, Mimes.guess(name), bytes, notes, true)
    }

    /** Files to zip must be plain relative paths; anything that looks like a secret is refused. */
    fun zip(name: String, files: Map<String, ByteArray>): GeneratedFile {
        if (files.isEmpty()) throw GenerationException("Nothing to put in the archive.")
        val bad = Regex("(?i)(^|/)(\\.env(\\..*)?|id_rsa|id_ed25519|.*\\.(pem|p12|jks|keystore)|\\.git/.*|credentials(\\.json)?|secrets?\\..*)$")
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, b) in files) {
                val clean = SafeZip.nameProblem(n); if (clean != null) throw GenerationException("Unsafe name in archive: $n")
                if (bad.containsMatchIn(n)) throw GenerationException("$n looks like a secret or credential file and was not added.")
                z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry()
            }
        }
        val idx = SafeZip.index(out.toByteArray(), ExtractionLimits())
        if (idx.refusal != null) throw GenerationException("The archive failed its check: ${idx.refusal}")
        return GeneratedFile(name, "application/zip", out.toByteArray(), listOf("Archive checked: ${files.size} files."), true)
    }

    // ---------- Office, OpenDocument and PDF ----------
    private fun zipOf(parts: List<Pair<String, String>>, media: Map<String, ByteArray> = emptyMap()): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((n, c) in parts) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            for ((n, b) in media) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return out.toByteArray()
    }

    fun docx(content: String, images: Map<String, DocImage> = emptyMap()): ByteArray = OfficeDesigner.docx(content, images).let { zipOf(it.parts, it.media) }

    fun xlsx(content: String): ByteArray = zipOf(SheetDesigner.xlsx(content))

    /** Slides are separated by a line containing only "---". The first line of a slide is its title. */
    fun pptx(content: String, images: Map<String, DocImage> = emptyMap()): ByteArray = SlideDesigner.pptx(content, images).let { zipOf(it.parts, it.media) }

    fun pdf(content: String, images: Map<String, DocImage> = emptyMap()): Pair<ByteArray, List<String>> {
        val (bytes, lost) = PdfDesigner.render(content, images)
        val notes = if (lost) listOf("Characters the built-in fonts lack (such as Bengali, Hindi or emoji) can not be drawn with the built-in PDF font and were replaced with '?'. Use DOCX or HTML for those scripts.") else emptyList()
        return bytes to notes
    }
}
