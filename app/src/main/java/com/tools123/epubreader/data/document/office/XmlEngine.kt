package com.tools123.epubreader.data.document.office

import java.io.ByteArrayInputStream
import java.io.InputStream
import javax.xml.parsers.SAXParser
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * The XML node the Office readers walk.
 *
 * Word, Excel and PowerPoint parts are XML with the namespaces spelled into the names, so a node needs
 * only a name, attributes, text and children. Attributes sit in one flat array and text in one buffer,
 * which leaves a whole document.xml at a fraction of the objects a general purpose parser builds.
 * Names stay exactly as written in the part (`w:t`, `r:embed`) so the readers can compare against the
 * OOXML names directly.
 */
class XmlElem internal constructor(@JvmField internal var qname: String) {

    /** Attribute names and values, flattened to name, value, name, value. */
    @JvmField internal var attrs: Array<String>? = null

    @JvmField internal var parent: XmlElem? = null

    @JvmField internal val childList = ArrayList<XmlElem>(4)

    @JvmField internal var ownText: StringBuilder? = null

    fun tagName(): String = qname

    fun children(): List<XmlElem> = childList

    fun attr(name: String): String = attrOrNull(name) ?: ""

    fun attrOrNull(name: String): String? {
        val held = attrs ?: return null
        var index = 0
        while (index < held.size) {
            if (held[index] == name) return held[index + 1]
            index += 2
        }
        return null
    }

    fun hasAttr(name: String): Boolean = attrOrNull(name) != null

    /** Every node below this one named [tag], in document order. */
    fun getElementsByTag(tag: String): List<XmlElem> {
        val found = ArrayList<XmlElem>()
        traverse { node -> if (node.qname == tag) found += node }
        return found
    }

    /** This node and every node below it, in document order. */
    fun getAllElements(): List<XmlElem> {
        val found = ArrayList<XmlElem>(4)
        found += this
        traverse { node -> found += node }
        return found
    }

    /**
     * Raw text of this node and everything below it.
     *
     * A run of whitespace becomes one space. Word puts its indentation inside `w:t` elements in some
     * documents, and the engine this replaced handed the readers the same normalised text, so the
     * layout sees words rather than line breaks.
     */
    fun wholeText(): String {
        if (ownText == null && childList.isEmpty()) return ""
        val out = StringBuilder()
        appendSubtreeText(this, out)
        return normaliseSpaces(out)
    }

    /** The same text with the outer spaces removed. */
    fun text(): String = wholeText().trim()

    override fun toString(): String = qname

    internal fun appendText(chars: CharArray, start: Int, length: Int) {
        val builder = ownText ?: StringBuilder(length).also { ownText = it }
        // The third argument is the count of characters, not the end index.
        builder.append(chars, start, length)
    }

    internal fun appendText(text: String) {
        if (text.isEmpty()) return
        val builder = ownText ?: StringBuilder(text.length).also { ownText = it }
        builder.append(text)
    }

    private fun appendSubtreeText(node: XmlElem, out: StringBuilder) {
        node.ownText?.let { out.append(it) }
        for (child in node.childList) appendSubtreeText(child, out)
    }

    /** Depth first, children first to last: the order the readers expect. */
    private inline fun traverse(visit: (XmlElem) -> Unit) {
        // An explicit stack keeps a deeply nested Word table off the call stack.
        val pending = ArrayList<XmlElem>(8)
        pushReversed(childList, pending)
        while (pending.isNotEmpty()) {
            val node = pending.removeAt(pending.size - 1)
            visit(node)
            pushReversed(node.childList, pending)
        }
    }

    private fun pushReversed(children: List<XmlElem>, pending: ArrayList<XmlElem>) {
        for (index in children.size - 1 downTo 0) pending += children[index]
    }

    /** Collapses every run of whitespace in [source] to a single space, without trimming. */
    private fun normaliseSpaces(source: StringBuilder): String {
        val length = source.length
        var index = 0
        while (index < length && !source[index].isWhitespace()) index += 1
        if (index == length) return source.toString()
        val out = StringBuilder(length)
        out.append(source, 0, index)
        var pending = true
        while (index < length) {
            val char = source[index]
            if (char.isWhitespace()) {
                pending = true
            } else {
                if (pending) out.append(' ')
                pending = false
                out.append(char)
            }
            index += 1
        }
        if (pending) out.append(' ')
        return out.toString()
    }
}

/**
 * Reads Office parts with the platform streaming reader, which ships inside the Android framework
 * under the Apache licence and adds nothing to the installed app.
 *
 * [parse] answers null when the strict reader refuses the part. The caller then hands the same bytes
 * to [LenientXml], which keeps the partial tree the old engine produced for hand-edited or truncated
 * files.
 */
internal object XmlParse {

    /** Reused per thread: making a SAXParser costs measurable time and one is not thread safe. */
    private val parsers = ThreadLocal<SAXParser?>()

    /**
     * Set by the debug bench to measure the two engines against the same file: the caller then takes
     * the lenient reader's answer instead of this one's.
     */
    @Volatile
    @JvmField
    var lenientFirst = false

    fun parse(text: String): XmlElem? =
        if (text.isEmpty()) null else parse(ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)))

    fun parse(input: InputStream): XmlElem? {
        if (lenientFirst) return null
        val parser = parser() ?: return null
        val builder = TreeBuilder()
        return try {
            parser.parse(input, builder)
            builder.root.childList.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun parser(): SAXParser? {
        var held = parsers.get()
        if (held == null) {
            held = runCatching {
                SAXParserFactory.newInstance().apply {
                    isNamespaceAware = false
                    isValidating = false
                    // A part must never reach the network or read another file for a DTD.
                    runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                    runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                    runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
                }.newSAXParser()
            }.getOrNull()
            if (held == null) return null
            parsers.set(held)
        }
        runCatching { held.reset() }
        return held
    }

    /** Builds the compact tree from stream events, holding the chain of open nodes. */
    private class TreeBuilder : DefaultHandler() {

        val root = XmlElem("")
        private val open = ArrayList<XmlElem>(32)
        private var current = root

        override fun startElement(uri: String?, localName: String, qName: String, attributes: Attributes) {
            val node = XmlElem(qName)
            node.parent = current
            val count = attributes.length
            if (count > 0) {
                val held = arrayOfNulls<String>(count * 2)
                for (index in 0 until count) {
                    val name = attributes.getQName(index)
                    held[index * 2] = if (name.isNullOrEmpty()) (attributes.getLocalName(index) ?: "") else name
                    held[index * 2 + 1] = attributes.getValue(index) ?: ""
                }
                @Suppress("UNCHECKED_CAST")
                node.attrs = held as Array<String>
            }
            current.childList += node
            open += current
            current = node
        }

        override fun endElement(uri: String?, localName: String, qName: String) {
            current = open.removeAt(open.size - 1)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (length <= 0) return
            // Indentation between tags is dropped once a node has children, so a pretty printed part
            // does not turn into one whitespace node per gap.
            if (current.childList.isNotEmpty() && isBlank(ch, start, length)) return
            current.appendText(ch, start, length)
        }

        override fun ignorableWhitespace(ch: CharArray, start: Int, length: Int) = Unit

        private fun isBlank(ch: CharArray, start: Int, length: Int): Boolean {
            for (offset in start until start + length) {
                if (!ch[offset].isWhitespace()) return false
            }
            return true
        }
    }
}

/**
 * The fallback for parts the strict reader refuses. It reads through the lenient parser the app
 * already carries and bridges the result onto the same node type, so the readers keep seeing the
 * partial tree they saw before this engine was chosen.
 */
internal object LenientXml {

    fun parse(text: String): XmlElem? =
        if (text.isBlank()) null else bridge(org.jsoup.Jsoup.parse(text, "", org.jsoup.parser.Parser.xmlParser()))

    fun parse(bytes: ByteArray): XmlElem? = parse(bytes.toString(Charsets.UTF_8))

    private fun bridge(document: org.jsoup.nodes.Document): XmlElem? {
        val top = document.children().firstOrNull { !it.tagName().startsWith("#") } ?: return null
        // An older Jsoup wrapped an XML part in a synthetic `content` element.
        if (top.tagName().equals("content", true) &&
            top.attributes().isEmpty() &&
            top.children().size == 1
        ) {
            val inner = top.children().first() ?: return null
            return bridge(inner)
        }
        return bridge(top)
    }

    private fun bridge(source: org.jsoup.nodes.Element): XmlElem {
        val node = XmlElem(source.tagName())
        val held = ArrayList<String>(source.attributes().size() * 2)
        for (entry in source.attributes()) {
            held += entry.key
            held += entry.value
        }
        if (held.isNotEmpty()) {
            @Suppress("UNCHECKED_CAST")
            node.attrs = held.toTypedArray() as Array<String>
        }
        for (text in source.textNodes()) {
            node.appendText(text.text())
        }
        for (child in source.children()) {
            val bridged = bridge(child)
            bridged.parent = node
            node.childList += bridged
        }
        return node
    }
}
