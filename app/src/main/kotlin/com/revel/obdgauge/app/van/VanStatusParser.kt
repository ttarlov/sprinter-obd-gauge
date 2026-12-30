package com.revel.obdgauge.app.van

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/** What [VanStatusParser.parse] made of a response body. Never throws. */
sealed interface VanParseResult {
    data class Parsed(
        val status: VanStatus,
    ) : VanParseResult

    /** `v` absent or not [VanStatusParser.SUPPORTED_VERSION]. */
    data class BadVersion(
        val version: Int?,
    ) : VanParseResult

    /** Not JSON, not an object, or a field had the wrong type. */
    data class Malformed(
        val reason: String,
    ) : VanParseResult
}

/**
 * OBD-97: contract-v1 JSON → [VanStatus]. The `@Serializable` types below are the WIRE DTO and stay
 * private to this file; everything past [parse] is domain model. The version gate runs BEFORE the
 * DTO decode so a future `v:2` with reshaped fields reports [VanParseResult.BadVersion] rather than
 * a confusing decode error.
 *
 * Every wire field defaults to `null` (missing key == null == "no reading"), and unknown keys are
 * ignored so an additive server change doesn't break the app. Flags the contract doesn't type
 * precisely (`err`, `power`) are decoded as [JsonElement] and coerced leniently.
 */
object VanStatusParser {
    const val SUPPORTED_VERSION = 1

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String): VanParseResult {
        val root = readRoot(body) ?: return VanParseResult.Malformed("not a JSON object")
        // A quoted "1" is not the integer 1.
        val version = (root["v"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        return if (version != SUPPORTED_VERSION) VanParseResult.BadVersion(version) else decode(root)
    }

    private fun readRoot(body: String): JsonObject? =
        try {
            json.parseToJsonElement(body) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun decode(root: JsonObject): VanParseResult =
        try {
            VanParseResult.Parsed(json.decodeFromJsonElement(WireStatus.serializer(), root).toDomain())
        } catch (e: SerializationException) {
            VanParseResult.Malformed(e.message ?: "unexpected field type")
        } catch (e: IllegalArgumentException) {
            VanParseResult.Malformed(e.message ?: "unexpected field type")
        }

    /** ISO-8601 → [Instant]; an unparseable stamp is "no time" (null), never a crash and never epoch 0. */
    internal fun parseInstant(raw: String?): Instant? =
        raw?.let {
            try {
                OffsetDateTime.parse(it).toInstant()
            } catch (_: DateTimeParseException) {
                null
            }
        }
}

@Serializable
private data class WireStatus(
    val checkedInAt: String? = null,
    val fixAt: String? = null,
    val location: WireLocation? = null,
    val battery: WireBattery? = null,
    val forecast: WireForecast? = null,
    val fridge: WireFridge? = null,
    val cabin: WireCabin? = null,
    val series: List<WireSeriesPoint>? = null,
)

@Serializable
private data class WireLocation(
    val lat: Double? = null,
    val lon: Double? = null,
    val place: String? = null,
    val speedMph: Double? = null,
    val course: Double? = null,
)

@Serializable
private data class WireBattery(
    val soc: Double? = null,
    val volts: Double? = null,
    val amps: Double? = null,
    val starter: Double? = null,
    val consumedAh: Double? = null,
)

@Serializable
private data class WireForecast(
    val noSunDays: Double? = null,
    val parkedDays: Double? = null,
    val sustainable: Boolean? = null,
    val shorePlugged: Boolean? = null,
    val socGuarded: Boolean? = null,
)

@Serializable
private data class WireFridge(
    val tempF: Double? = null,
    val setC: Double? = null,
    val err: JsonElement? = null,
    val power: JsonElement? = null,
)

@Serializable
private data class WireCabin(
    val tempF: Double? = null,
    val rh: Double? = null,
)

@Serializable
private data class WireSeriesPoint(
    val t: String? = null,
    val soc: Double? = null,
    val battA: Double? = null,
    val fridgeF: Double? = null,
    val cabinF: Double? = null,
)

private fun WireStatus.toDomain() =
    VanStatus(
        checkedInAt = VanStatusParser.parseInstant(checkedInAt),
        fixAt = VanStatusParser.parseInstant(fixAt),
        location =
            location?.run { VanLocation(lat, lon, place?.takeIf { it.isNotBlank() }, speedMph, course) }
                ?: VanLocation(),
        battery = battery?.run { VanBattery(soc, volts, amps, starter, consumedAh) } ?: VanBattery(),
        forecast =
            forecast?.run {
                VanForecast(
                    noSunDays,
                    parkedDays,
                    sustainable,
                    shorePlugged,
                    socGuarded,
                )
            } ?: VanForecast(),
        fridge = fridge?.run { VanFridge(tempF, setC, err.asErrText(), power.asFlag()) } ?: VanFridge(),
        cabin = cabin?.run { VanCabin(tempF, rh) } ?: VanCabin(),
        series =
            series.orEmpty().map {
                VanSeriesPoint(VanStatusParser.parseInstant(it.t), it.soc, it.battA, it.fridgeF, it.cabinF)
            },
    )

/** `err` may arrive as a string, a number code, or null/false/0 for "no error". */
private fun JsonElement?.asErrText(): String? {
    val primitive = this as? JsonPrimitive
    return if (primitive == null || primitive is JsonNull || primitive.booleanOrNull == false) {
        null
    } else {
        primitive.content.takeIf { it.isNotBlank() && it != "0" }
    }
}

/** `power` may arrive as a boolean or 0/1. */
private fun JsonElement?.asFlag(): Boolean? {
    val primitive = this as? JsonPrimitive
    return if (primitive == null || primitive is JsonNull) {
        null
    } else {
        primitive.booleanOrNull ?: primitive.doubleOrNull?.let { it != 0.0 }
    }
}
