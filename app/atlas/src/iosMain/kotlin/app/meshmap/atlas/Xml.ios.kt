package app.meshmap.atlas

import kotlinx.cinterop.ExperimentalForeignApi
import okio.BufferedSource
import okio.IOException
import platform.Foundation.NSData
import platform.Foundation.NSXMLParser
import platform.Foundation.NSXMLParserDelegateProtocol
import platform.Foundation.NSXMLParserResolveExternalEntitiesNever
import platform.darwin.NSObject

internal actual fun parseXml(source: BufferedSource): XmlElement {
    val reader = XmlReader()
    val parser = NSXMLParser(source.readByteArray().toNSData()).apply {
        delegate = reader
        // Имена нужны как в файле, вместе с приставкой.
        shouldProcessNamespaces = false
        shouldResolveExternalEntities = false
        externalEntityResolvingPolicy = NSXMLParserResolveExternalEntitiesNever
    }
    val isGood = parser.parse()
    reader.failure?.let { throw it }
    val code = parser.parserError?.code
    // Приставку без объявления Android прощает, прощаем и здесь.
    if (!isGood && code !in NAMESPACE_ERRORS || !reader.tree.isWhole) throw IOException("XML не читается, код $code")
    return checkNotNull(reader.tree.root)
}

/** Исключение нельзя бросать сквозь систему, поэтому оно ждёт в [failure]. */
private class XmlReader : NSObject(), NSXMLParserDelegateProtocol {
    val tree = XmlTree()
    var failure: IOException? = null

    override fun parser(
        parser: NSXMLParser,
        didStartElement: String,
        namespaceURI: String?,
        qualifiedName: String?,
        attributes: Map<Any?, *>,
    ) {
        if (failure != null) return
        try {
            tree.start(didStartElement, attributes.entries.associate { it.key.toString() to it.value.toString() })
        } catch (error: IOException) {
            stop(parser, error)
        }
    }

    override fun parser(parser: NSXMLParser, didEndElement: String, namespaceURI: String?, qualifiedName: String?) {
        if (failure == null) tree.end()
    }

    override fun parser(parser: NSXMLParser, foundCharacters: String) {
        if (failure == null) tree.text(foundCharacters)
    }

    override fun parser(parser: NSXMLParser, foundCDATA: NSData) {
        if (failure == null) tree.text(foundCDATA.toByteArray().decodeToString())
    }

    /** Вложенными сущностями маленький файл можно раздуть до гигабайтов. В картах они не встречаются. */
    override fun parser(parser: NSXMLParser, foundInternalEntityDeclarationWithName: String, value: String?) {
        stop(parser, IOException("В XML свои сущности"))
    }

    private fun stop(parser: NSXMLParser, error: IOException) {
        failure = error
        parser.abortParsing()
    }
}

/** Коды libxml2: приставка не объявлена и подобное. */
private val NAMESPACE_ERRORS = 200L..205L
