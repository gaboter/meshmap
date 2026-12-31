package app.meshmap.map

import app.meshmap.atlas.MapRequests
import app.meshmap.engine.Place
import platform.UIKit.UIImage
import platform.UIKit.UIView

/** Делает карты MapLibre. Из Kotlin её не вызвать, поэтому сама карта живёт в Swift. Задать один раз при старте, раньше первой карты. */
public lateinit var mapBoards: MapBoards

public interface MapBoards {
    /** Все запросы карты идут через [requests], и без интернета тоже: у него могут быть сохранённые плитки. Звать до первой карты. */
    public fun setUpNetwork(requests: MapRequests)

    public fun create(events: MapEvents, maxZoom: Double): MapBoard
}

/** Куда смотрит карта. [bearing]: градусы от севера. */
public data class MapSpot(val place: Place, val zoom: Double, val bearing: Double)

/**
 * Карта MapLibre. Умеет только то, что нужно нам, и ничего не решает сама: что рисовать и куда ехать, знает общий код.
 *
 * Звать из главного потока. Слои и источники, которых в стиле нет, молча пропускает.
 */
public interface MapBoard {
    public val view: UIView

    /** Размер в точках экрана. */
    public val width: Double
    public val height: Double

    public val spot: MapSpot

    /** Стиль грузится сразу, [MapEvents.onStyleLoaded] может прийти ещё до возврата отсюда. */
    public fun loadStyle(json: String)

    public fun setGeoJson(source: String, json: String)
    public fun setImage(name: String, image: UIImage)
    public fun removeImage(name: String)
    public fun setVisible(layer: String, on: Boolean)

    /** [opacity] от 0 до 1. */
    public fun setOpacity(layer: String, opacity: Double)

    /** Источник для фигур. Сами фигуры отдаёт [setGeoJson]. */
    public fun addShapes(source: String)

    /** Готовые плитки 256×256. */
    public fun addTiles(source: String, url: String, minZoom: Int, maxZoom: Int)

    /** Картинка на земле. Углы по часовой стрелке от левого верхнего. */
    public fun addPicture(source: String, picture: UIImage, corners: List<Place>)

    // Новый слой встаёт сразу под слой below. Цвета, толщину и подписи берёт из свойств фигур, см. Facts.
    public fun addRaster(layer: String, source: String, below: String, fades: Boolean)
    public fun addFill(layer: String, source: String, below: String)
    public fun addLine(layer: String, source: String, below: String, round: Boolean)
    public fun addDot(layer: String, source: String, below: String)
    public fun addTitle(layer: String, source: String, below: String)

    public fun removeLayer(layer: String)

    /** Сначала надо убрать слои, которые из него рисуют. */
    public fun removeSource(source: String)

    public fun jump(to: MapSpot)

    /** [onEnd] приходит и тогда, когда движение прервали. */
    public fun ease(to: MapSpot, seconds: Double, onEnd: () -> Unit)

    /** То же, но дальний путь карта пролетает: сначала отдаляется, потом приближается. */
    public fun fly(to: MapSpot, seconds: Double, onEnd: () -> Unit)

    /** Карта больше не нужна, событий от неё не будет. */
    public fun close()
}

/** Что случилось с картой. Всё приходит в главном потоке, места на экране в точках. */
public interface MapEvents {
    /** Карта встала на экран или поменяла размер. */
    public fun onResize()
    public fun onStyleLoaded()

    /** Приходит на каждом кадре движения и когда оно кончилось. */
    public fun onMove()

    /** Карту потянули пальцем. */
    public fun onDrag()

    /** Карту повернули пальцами. */
    public fun onTurn()

    /** Масштаб взяли в руки или отпустили. */
    public fun onPinch(on: Boolean)
    public fun onTap(x: Double, y: Double)
    public fun onLongPress(x: Double, y: Double)
}
