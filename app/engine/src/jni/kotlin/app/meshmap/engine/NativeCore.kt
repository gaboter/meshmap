package app.meshmap.engine

import java.io.File

/** Ядро из библиотеки `libmeshmap`. */
public fun RustEngine(database: File, steadyTime: () -> Long): RustEngine = RustEngine(database.path, NativeCore, steadyTime)

internal object NativeCore : CoreDoor {
    init {
        System.loadLibrary("meshmap")
    }

    external override fun open(path: String): Long
    external override fun restore(handle: Long, unixMs: Long, steadyMs: Long): String
    external override fun dispatch(handle: Long, unixMs: Long, steadyMs: Long, event: String): String
    external override fun snapshot(handle: Long, unixMs: Long, steadyMs: Long): String
    external override fun answer(handle: Long, unixMs: Long, steadyMs: Long, query: String): String
    external override fun close(handle: Long)
}
