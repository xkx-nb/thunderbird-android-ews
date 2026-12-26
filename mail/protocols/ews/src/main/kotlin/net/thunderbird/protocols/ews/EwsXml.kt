package net.thunderbird.protocols.ews

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.NodeList
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

internal const val NS_SOAP = "http://schemas.xmlsoap.org/soap/envelope/"
internal const val NS_TYPES = "http://schemas.microsoft.com/exchange/services/2006/types"
internal const val NS_MESSAGES = "http://schemas.microsoft.com/exchange/services/2006/messages"

internal object EwsXml {
    fun escape(value: String): String = buildString(value.length + 16) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun envelope(version: EwsVersion, body: String): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>")
        append("<soap:Envelope xmlns:soap=\"$NS_SOAP\" xmlns:t=\"$NS_TYPES\" xmlns:m=\"$NS_MESSAGES\">")
        append("<soap:Header><t:RequestServerVersion Version=\"${version.headerValue}\"/></soap:Header>")
        append("<soap:Body>")
        append(body)
        append("</soap:Body></soap:Envelope>")
    }

    fun parse(bytes: ByteArray): Element {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            // EWS responses never need DTDs. Disabling them avoids XXE.
            try {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            } catch (_: Exception) {
                // Some Android XML parsers do not expose this feature.
            }
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes)).documentElement
    }

    fun children(element: Element): List<Element> {
        val result = ArrayList<Element>()
        val nodes: NodeList = element.childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element) result.add(node)
        }
        return result
    }

    fun child(element: Element, localName: String): Element? =
        children(element).firstOrNull { it.localName == localName || it.tagName == localName }

    fun childrenByLocalName(element: Element, localName: String): List<Element> =
        children(element).filter { it.localName == localName || it.tagName == localName }

    fun descendants(element: Element, localName: String): List<Element> {
        val result = ArrayList<Element>()
        fun walk(node: Node) {
            val nodes = node.childNodes
            for (i in 0 until nodes.length) {
                val child = nodes.item(i)
                if (child is Element) {
                    if (localName == "*" || child.localName == localName) result.add(child)
                    walk(child)
                }
            }
        }
        walk(element)
        return result
    }

    fun firstDescendant(element: Element, localName: String): Element? {
        val nodes = element.getElementsByTagName("*")
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node is Element && node.localName == localName) return node
        }
        return null
    }

    fun text(element: Element?, localName: String): String? =
        element?.let { child(it, localName)?.textContent?.trim() }

    fun intText(element: Element?, localName: String): Int? =
        text(element, localName)?.toIntOrNull()
}

internal fun Element.attrOrNull(name: String): String? = if (hasAttribute(name)) getAttribute(name) else null
internal fun Element.firstDescendant(localName: String): Element? = EwsXml.firstDescendant(this, localName)

internal fun Element.descendants(localName: String): List<Element> = EwsXml.descendants(this, localName)
