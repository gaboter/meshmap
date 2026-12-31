package app.meshmap.atlas

import platform.Foundation.NSLock

/** Пускает к [value] по одному потоку. */
internal class Locked<V>(private val value: V) {
    private val lock = NSLock()

    fun <T> use(action: (V) -> T): T {
        lock.lock()
        try {
            return action(value)
        } finally {
            lock.unlock()
        }
    }
}
