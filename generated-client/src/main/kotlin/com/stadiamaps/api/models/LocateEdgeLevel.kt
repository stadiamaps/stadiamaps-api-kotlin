package com.stadiamaps.api.models

import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter

/** An individual floor level or an inclusive range associated with an edge. */
sealed interface LocateEdgeLevel {
    data class Single(val level: Double) : LocateEdgeLevel
    data class Range(val first: Double, val last: Double) : LocateEdgeLevel
}

internal object LocateEdgeLevelAdapter : JsonAdapter<LocateEdgeLevel>() {
    override fun fromJson(reader: JsonReader): LocateEdgeLevel = when (reader.peek()) {
        JsonReader.Token.NUMBER -> LocateEdgeLevel.Single(reader.nextDouble())
        JsonReader.Token.BEGIN_ARRAY -> {
            reader.beginArray()
            val range = LocateEdgeLevel.Range(reader.nextDouble(), reader.nextDouble())
            reader.endArray()
            range
        }
        else -> throw JsonDataException("Expected a floor level or range at ${reader.path}")
    }

    override fun toJson(writer: JsonWriter, value: LocateEdgeLevel?) {
        when (val level = requireNotNull(value)) {
            is LocateEdgeLevel.Single -> writer.value(level.level)
            is LocateEdgeLevel.Range -> writer.beginArray().value(level.first).value(level.last).endArray()
        }
    }
}
