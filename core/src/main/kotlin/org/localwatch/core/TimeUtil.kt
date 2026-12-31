package org.localwatch.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Timestamp helpers.
 *
 * All timestamps are stored as local wall-clock time in the canonical form
 * `YYYY-MM-DDTHH:MM:SS` (no timezone suffix). Naive inputs are kept as they
 * are; timezone-aware inputs are converted to the system local timezone.
 */
object TimeUtil {
    private val TS_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

    // Epoch values above this threshold are treated as milliseconds.
    // 1e11 seconds is in year 5138 while 1e11 milliseconds is in 1973.
    private const val MILLIS_THRESHOLD = 1e11

    fun format(dateTime: LocalDateTime): String = dateTime.format(TS_FORMAT)

    fun normalizeTs(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) throw IllegalArgumentException("empty timestamp")
        val withDate = when {
            text.length == 10 && text[4] == '-' && text[7] == '-' -> "${text}T00:00:00"
            text.length > 10 && text[10] == ' ' -> text.substring(0, 10) + "T" + text.substring(11)
            else -> text
        }
        val candidate = if (withDate.endsWith("Z") || withDate.endsWith("z")) {
            withDate.dropLast(1) + "+00:00"
        } else {
            withDate
        }
        return try {
            LocalDateTime.parse(candidate).format(TS_FORMAT)
        } catch (first: DateTimeParseException) {
            try {
                OffsetDateTime.parse(candidate)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDateTime()
                    .format(TS_FORMAT)
            } catch (second: DateTimeParseException) {
                throw IllegalArgumentException("invalid timestamp: '$raw'")
            }
        }
    }

    /**
     * Convert an epoch (seconds or milliseconds) to a naive local datetime.
     *
     * When [offsetMinutes] is null the system timezone is used.
     */
    fun epochToDateTime(value: Double, offsetMinutes: Int? = null): LocalDateTime {
        require(!value.isNaN() && !value.isInfinite()) { "invalid epoch timestamp" }
        val seconds = if (abs(value) >= MILLIS_THRESHOLD) value / 1000.0 else value
        val millis = (seconds * 1000.0).roundToLong()
        val zone: ZoneId = offsetMinutes?.let { ZoneOffset.ofTotalSeconds(it * 60) } ?: ZoneId.systemDefault()
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone)
    }

    fun epochToTs(value: Double, offsetMinutes: Int? = null): String =
        format(epochToDateTime(value, offsetMinutes))

    fun parseTs(ts: String): LocalDateTime = LocalDateTime.parse(ts, TS_FORMAT)

    fun minutesBetween(startTs: String, endTs: String): Double {
        val start = parseTs(startTs)
        val end = parseTs(endTs)
        return Duration.between(start, end).seconds / 60.0
    }
}
