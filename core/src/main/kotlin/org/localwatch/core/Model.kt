package org.localwatch.core

/** One metric reading. Timestamps are local wall-clock time: `YYYY-MM-DDTHH:MM:SS`. */
data class MetricSample(
    val source: String,
    val metric: String,
    val ts: String,
    val value: Double,
    val unit: String,
)

enum class SleepStage(val wire: String) {
    AWAKE("awake"),
    REM("rem"),
    LIGHT("light"),
    DEEP("deep"),
    UNKNOWN("unknown"),
    ;

    companion object {
        fun fromWire(value: String): SleepStage =
            entries.firstOrNull { it.wire == value }
                ?: throw IllegalArgumentException("unknown sleep stage: '$value'")
    }
}

data class SleepSession(
    val source: String,
    val startTs: String,
    val endTs: String,
    val stage: SleepStage,
)

data class Workout(
    val source: String,
    val externalId: String? = null,
    val sport: String,
    val startTs: String,
    val endTs: String,
    val durationS: Long? = null,
    val distanceM: Double? = null,
    val caloriesKcal: Double? = null,
    val avgHr: Double? = null,
    val maxHr: Double? = null,
    val steps: Int? = null,
)

/** Outcome of one import run. */
class ImportResult(
    val adapter: String,
    val source: String,
    var metrics: Int = 0,
    var sleepSessions: Int = 0,
    var workouts: Int = 0,
    var skipped: Int = 0,
    val warnings: MutableList<String> = mutableListOf(),
) {
    /** Record a warning, capping the list so huge files cannot flood the output. */
    fun warn(message: String) {
        when {
            warnings.size < MAX_WARNINGS -> warnings.add(message)
            warnings.size == MAX_WARNINGS -> warnings.add("... further warnings suppressed")
        }
    }

    fun summaryLine(): String {
        val parts = listOf(
            "$metrics metric sample(s)",
            "$sleepSessions sleep stage(s)",
            "$workouts workout(s)",
        )
        val base = "Imported with '$adapter' into source '$source': " + parts.joinToString(", ")
        return if (skipped > 0) "$base ($skipped skipped)" else base
    }

    companion object {
        const val MAX_WARNINGS = 20
    }
}
