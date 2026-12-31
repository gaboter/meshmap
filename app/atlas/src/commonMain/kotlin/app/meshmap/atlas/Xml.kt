package app.meshmap.atlas

import okio.BufferedSource
import okio.IOException

internal sealed interface XmlNode

internal class XmlText(val value: String) : XmlNode

/** [tag] записан как в файле, вместе с приставкой: `gx:Track`. */
internal class XmlElement(val tag: String, val attributes: Map<String, String>) : XmlNode {
    val nodes: MutableList<XmlNode> = mutableListOf()

    /** Весь текст внутри, вместе с вложенным. */
    val text: String get() = buildString { appendText(this@XmlElement) }

    /** Все вложенные с таким именем на любой глубине, в том порядке, в каком они идут в файле. */
    fun all(tag: String): List<XmlElement> = buildList { addAll(this@XmlElement, tag) }

    fun child(tag: String): XmlElement? = nodes.firstNotNullOfOrNull { node -> (node as? XmlElement)?.takeIf { it.tag == tag } }

    private fun StringBuilder.appendText(element: XmlElement) {
        element.nodes.forEach { node ->
            when (node) {
                is XmlText -> append(node.value)
                is XmlElement -> appendText(node)
            }
        }
    }

    private fun MutableList<XmlElement>.addAll(element: XmlElement, tag: String) {
        element.nodes.forEach { node ->
            if (node is XmlElement) {
                if (node.tag == tag) add(node)
                addAll(node, tag)
            }
        }
    }
}

/** Складывает элементы в дерево по мере чтения файла. */
internal class XmlTree {
    var root: XmlElement? = null
        private set
    private val open = ArrayDeque<XmlElement>()

    /** Корень прочитан до закрывающего тега. */
    val isWhole: Boolean get() = root != null && open.isEmpty()

    fun start(tag: String, attributes: Map<String, String>) {
        // Дерево обходят вложенными вызовами: у нарочно испорченного файла на них не хватило бы стека.
        if (open.size == MAX_DEPTH) throw IOException("Слишком глубокий XML")
        val element = XmlElement(tag, attributes)
        open.lastOrNull()?.nodes?.add(element) ?: run { root = element }
        open += element
    }

    fun text(value: String) {
        open.lastOrNull()?.nodes?.add(XmlText(value))
    }

    fun end() {
        open.removeLast()
    }

    private companion object {
        const val MAX_DEPTH = 500
    }
}

/** Разбирает XML и отдаёт корень. Файл чужой, поэтому сущности из него не раскрываются и по ссылкам никто не ходит. */
internal expect fun parseXml(source: BufferedSource): XmlElement
