package com.stadiamaps.api.models

import com.squareup.moshi.FromJson
import com.squareup.moshi.Json
import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import com.squareup.moshi.ToJson

/** A cost factor applied to the road edges matched by the supplied line. */
sealed interface LinearCostFactor {
    /** [shape] is an encoded polyline with six digits of precision. */
    data class EncodedPolyline(val shape: String, val factor: Float? = null) : LinearCostFactor

    /** A GeoJSON Feature containing a LineString. */
    data class GeoJsonFeature(
        val geometry: LineString,
        val properties: Properties? = null,
        val type: FeatureType = FeatureType.FEATURE,
    ) : LinearCostFactor {
        /** Each coordinate contains longitude followed by latitude, in decimal degrees. */
        data class LineString(
            val coordinates: List<List<Double>>,
            val type: GeometryType = GeometryType.LINE_STRING,
        )

        data class Properties(val factor: Float? = null)

        enum class FeatureType {
            @Json(name = "Feature") FEATURE,
        }

        enum class GeometryType {
            @Json(name = "LineString") LINE_STRING,
        }
    }
}

internal object LinearCostFactorAdapter {
    @FromJson
    fun fromJson(
        reader: JsonReader,
        encodedPolylineAdapter: JsonAdapter<LinearCostFactor.EncodedPolyline>,
        geoJsonFeatureAdapter: JsonAdapter<LinearCostFactor.GeoJsonFeature>,
    ): LinearCostFactor {
        val path = reader.path
        val value = reader.readJsonValue() as? Map<*, *>
            ?: throw JsonDataException("Expected a linear cost factor object at $path")
        val adapter = if ("shape" in value) encodedPolylineAdapter else geoJsonFeatureAdapter
        return adapter.fromJsonValue(value)
            ?: throw JsonDataException("Expected a linear cost factor at $path")
    }

    @ToJson
    fun toJson(
        writer: JsonWriter,
        value: LinearCostFactor,
        encodedPolylineAdapter: JsonAdapter<LinearCostFactor.EncodedPolyline>,
        geoJsonFeatureAdapter: JsonAdapter<LinearCostFactor.GeoJsonFeature>,
    ) {
        when (value) {
            is LinearCostFactor.EncodedPolyline -> encodedPolylineAdapter.toJson(writer, value)
            is LinearCostFactor.GeoJsonFeature -> geoJsonFeatureAdapter.toJson(writer, value)
        }
    }
}
