package app.meshmap.map

import app.meshmap.engine.Place
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

internal fun Place.toPoint(): Point = Point.fromLngLat(lon, lat)

internal fun collection(features: List<Feature>): FeatureCollection = FeatureCollection.fromFeatures(features)
