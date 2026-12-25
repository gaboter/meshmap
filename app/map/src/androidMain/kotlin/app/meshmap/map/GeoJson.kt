package app.meshmap.map

import app.meshmap.engine.Place
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

internal fun Place.toPoint(): Point = Point.fromLngLat(lon, lat)

internal fun collection(features: List<Feature>): FeatureCollection = FeatureCollection.fromFeatures(features)

/** Цвет 0xAARRGGBB так, как его понимает MapLibre. */
internal fun Int.toRgba(): String =
    "rgba(${this shr 16 and 0xFF},${this shr 8 and 0xFF},${this and 0xFF},${(this ushr 24) / 255.0})"
