package app.meshmap.atlas

import platform.Foundation.NSData

/** Через него ходит в интернет сама карта: у него могут быть сохранённые плитки. */
public interface MapRequests {
    /**
     * Загружает [url] и один раз зовёт [onDone] в любом потоке. Код 0: ответа нет.
     * Возвращает функцию, которая отменяет запрос; после неё [onDone] уже не нужен.
     */
    public fun load(url: String, onDone: (code: Int, data: NSData?) -> Unit): () -> Unit
}
