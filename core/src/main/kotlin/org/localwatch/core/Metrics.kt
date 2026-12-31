package org.localwatch.core

/** How raw samples of a metric are aggregated into a daily value. */
enum class Aggregation { SUM, MEAN }

data class MetricSpec(
    val name: String,
    val unit: String,
    val label: String,
    val aggregation: Aggregation,
)

/**
 * Canonical metric registry.
 *
 * Only metrics listed here (plus the derived ones) are accepted by the store,
 * so typos in importers cannot silently create garbage series.
 */
object Metrics {
    val imported: List<MetricSpec> = listOf(
        MetricSpec("heart_rate", "bpm", "Heart rate", Aggregation.MEAN),
        MetricSpec("resting_heart_rate", "bpm", "Resting heart rate", Aggregation.MEAN),
        MetricSpec("hrv_ms", "ms", "HRV (RMSSD)", Aggregation.MEAN),
        MetricSpec("spo2", "%", "Blood oxygen (SpO2)", Aggregation.MEAN),
        MetricSpec("stress", "score", "Stress score", Aggregation.MEAN),
        MetricSpec("respiratory_rate", "breaths/min", "Respiratory rate", Aggregation.MEAN),
        MetricSpec("steps", "steps", "Steps", Aggregation.SUM),
        MetricSpec("calories", "kcal", "Calories", Aggregation.SUM),
        MetricSpec("distance_m", "m", "Distance", Aggregation.SUM),
        MetricSpec("active_minutes", "min", "Active minutes", Aggregation.SUM),
        MetricSpec("water_ml", "ml", "Water", Aggregation.SUM),
        MetricSpec("sleep_minutes", "min", "Sleep", Aggregation.SUM),
        MetricSpec("weight_kg", "kg", "Weight", Aggregation.MEAN),
        MetricSpec("body_fat_pct", "%", "Body fat", Aggregation.MEAN),
        MetricSpec("vo2max", "mL/kg/min", "VO2 max", Aggregation.MEAN),
        MetricSpec("blood_pressure_systolic", "mmHg", "Systolic blood pressure", Aggregation.MEAN),
        MetricSpec("blood_pressure_diastolic", "mmHg", "Diastolic blood pressure", Aggregation.MEAN),
    )

    /** Values derived locally from sleep sessions and workouts. */
    val derived: List<MetricSpec> = listOf(
        MetricSpec("workout_minutes", "min", "Workout minutes", Aggregation.SUM),
        MetricSpec("workout_count", "count", "Workouts", Aggregation.SUM),
    )

    private val byName: Map<String, MetricSpec> = (imported + derived).associateBy { it.name }
    private val importedByName: Map<String, MetricSpec> = imported.associateBy { it.name }

    fun find(name: String): MetricSpec? = byName[name]

    fun requireImported(name: String): MetricSpec =
        importedByName[name] ?: throw IllegalArgumentException("unknown metric: '$name'")

    fun label(name: String): String =
        byName[name]?.label ?: name.replace('_', ' ').replaceFirstChar { it.uppercase() }

    fun unit(name: String): String = byName[name]?.unit ?: ""
}
