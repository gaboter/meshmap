package app.meshmap.atlas

import okio.Path

internal actual fun freeSpace(folder: Path): Long = folder.toFile().usableSpace
