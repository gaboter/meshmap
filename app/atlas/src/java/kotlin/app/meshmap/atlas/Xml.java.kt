package app.meshmap.atlas

import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import okio.BufferedSource
import okio.IOException
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.w3c.dom.Text
import org.xml.sax.InputSource

internal actual fun parseXml(source: BufferedSource): XmlElement {
    val factory = DocumentBuilderFactory.newInstance().apply { isExpandEntityReferences = false }
    val builder = factory.newDocumentBuilder().apply { setEntityResolver { _, _ -> InputSource(StringReader("")) } }
    val tree = XmlTree().apply { add(builder.parse(source.inputStream()).documentElement) }
    return tree.root ?: throw IOException("Пустой XML")
}

private fun XmlTree.add(element: Element) {
    val attributes = element.attributes
    start(element.tagName, (0 until attributes.length).associate { attributes.item(it).nodeName to attributes.item(it).nodeValue })
    generateSequence(element.firstChild, Node::getNextSibling).forEach { node ->
        when (node) {
            is Element -> add(node)
            is Text -> text(node.data)
        }
    }
    end()
}
