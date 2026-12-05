package com.jarvis.assistant.ui.chat.pptx

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/** Small DOM helpers. Elements are matched by local name, so namespace prefixes do not matter. */
internal fun Element.kids(): List<Element> {
    val out = ArrayList<Element>()
    var n: Node? = firstChild
    while (n != null) {
        if (n is Element) out += n
        n = n.nextSibling
    }
    return out
}

internal val Element.tag: String get() = localName ?: nodeName.substringAfter(':')
internal fun Element.child(name: String): Element? = kids().firstOrNull { it.tag == name }
internal fun Element.children(name: String): List<Element> = kids().filter { it.tag == name }
internal fun Element.path(vararg names: String): Element? {
    var e: Element? = this
    for (n in names) e = e?.child(n)
    return e
}

internal fun Element.deep(name: String, out: MutableList<Element> = ArrayList()): List<Element> {
    for (k in kids()) {
        if (k.tag == name) out += k
        k.deep(name, out)
    }
    return out
}

internal fun Element.first(name: String): Element? {
    for (k in kids()) {
        if (k.tag == name) return k
        k.first(name)?.let { return it }
    }
    return null
}

/** An attribute by qualified name; null when absent. */
internal fun Element.at(name: String): String? = if (hasAttribute(name)) getAttribute(name) else null
internal fun Element.num(name: String): Long? = at(name)?.toLongOrNull()
internal fun Element.flag(name: String): Boolean? = at(name)?.let { it == "1" || it == "true" }

/** The relationship id in an attribute such as r:id or r:embed. */
internal fun Element.rel(local: String): String? {
    val all = attributes
    for (i in 0 until all.length) {
        val a = all.item(i)
        val name = a.nodeName
        if (name.endsWith(":$local") && name.substringBefore(':') != "xmlns") return a.nodeValue
    }
    return null
}

internal class Relationship(val type: String, val target: String)

/** The parts of an OOXML package, read on demand. */
internal class PptxPackage(private val zip: ZipFile) {
    private val cache = HashMap<String, Element?>()

    fun has(path: String): Boolean = zip.getEntry(path) != null

    fun bytes(path: String, limit: Long = MAX_PART_BYTES): ByteArray? {
        val entry = zip.getEntry(path) ?: return null
        if (entry.size > limit) return null
        return zip.getInputStream(entry).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > limit) return null
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }

    fun xml(path: String): Element? = cache.getOrPut(path) {
        val data = bytes(path) ?: return@getOrPut null
        // Office parts never carry a DTD; refusing one closes off entity expansion.
        if (String(data, 0, minOf(data.size, 600), Charsets.ISO_8859_1).contains("<!DOCTYPE")) return@getOrPut null
        runCatching {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.newDocumentBuilder().parse(ByteArrayInputStream(data)).documentElement
        }.getOrNull()
    }

    fun rels(part: String): Map<String, Relationship> {
        val dir = part.substringBeforeLast('/', "")
        val root = xml((if (dir.isEmpty()) "" else "$dir/") + "_rels/" + part.substringAfterLast('/') + ".rels") ?: return emptyMap()
        return root.children("Relationship").associate { r ->
            val target = r.getAttribute("Target")
            val full = if (r.getAttribute("TargetMode") == "External") "" else resolve(dir, target)
            r.getAttribute("Id") to Relationship(r.getAttribute("Type").substringAfterLast('/'), full)
        }
    }

    private fun resolve(dir: String, target: String): String {
        val segments = ArrayList<String>()
        val joined = if (target.startsWith("/")) target else "$dir/$target"
        for (s in joined.split('/')) {
            when (s) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments += s
            }
        }
        return segments.joinToString("/")
    }

    private companion object {
        const val MAX_PART_BYTES = 24L * 1024 * 1024
    }
}
