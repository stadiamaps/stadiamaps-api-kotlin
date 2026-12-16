package com.stadiamaps.api.models

import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonDataException
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter

sealed interface SpeedLimit {
    data class Limited(val value: Int) : SpeedLimit
    data object Unlimited : SpeedLimit
}

object SpeedLimitAdapter : JsonAdapter<SpeedLimit>() {
    override fun fromJson(reader: JsonReader): SpeedLimit = when (reader.peek()) {
        JsonReader.Token.NUMBER -> SpeedLimit.Limited(reader.nextInt())
        JsonReader.Token.STRING -> {
            val path = reader.path
            if (reader.nextString() != "unlimited") {
                throw JsonDataException("Invalid speed limit at $path")
            }
            SpeedLimit.Unlimited
        }
        else -> throw JsonDataException("Invalid speed limit at ${reader.path}")
    }

    override fun toJson(writer: JsonWriter, value: SpeedLimit?) {
        when (val speed = requireNotNull(value)) {
            is SpeedLimit.Limited -> writer.value(speed.value)
            SpeedLimit.Unlimited -> writer.value("unlimited")
        }
    }
}
