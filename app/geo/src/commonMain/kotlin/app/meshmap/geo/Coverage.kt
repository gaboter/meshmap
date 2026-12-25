package app.meshmap.geo

import kotlinx.coroutines.flow.StateFlow

/** Какие плитки карты уже есть у телефона. */
public interface Coverage {
    /** Меняется, когда появляются новые плитки. */
    public val changes: StateFlow<Int>

    public fun has(source: TileSource, tile: TileId): Boolean
}

public enum class TileSource(public val maxZoom: Int) {
    Map(maxZoom = 14),

    /** Подробнее снимков для наших мест у сервера нет. */
    Satellite(maxZoom = 12),
}
