package org.localwatch.core

/**
 * Storage contract used by importers, analytics and backup code.
 *
 * The Android app provides a Room/SQLCipher-backed implementation; tests and
 * pure-JVM tools use [InMemoryHealthStore]. Upserts are idempotent:
 *
 * * metric sample key: (source, metric, ts)
 * * sleep session key: (source, startTs, endTs, stage)
 * * workout key: (source, sport, startTs)
 */
interface HealthStore {
    fun upsertMetric(sample: MetricSample)

    fun upsertSleep(session: SleepSession)

    fun upsertWorkout(workout: Workout)

    fun metricSamples(): List<MetricSample>

    fun sleepSessions(): List<SleepSession>

    fun workouts(): List<Workout>
}

class InMemoryHealthStore : HealthStore {
    private data class MetricKey(val source: String, val metric: String, val ts: String)

    private data class SleepKey(val source: String, val startTs: String, val endTs: String, val stage: SleepStage)

    private data class WorkoutKey(val source: String, val sport: String, val startTs: String)

    private val metrics = LinkedHashMap<MetricKey, MetricSample>()
    private val sleeps = LinkedHashMap<SleepKey, SleepSession>()
    private val workouts = LinkedHashMap<WorkoutKey, Workout>()

    override fun upsertMetric(sample: MetricSample) {
        val spec = Metrics.requireImported(sample.metric)
        require(sample.unit == spec.unit) {
            "unit mismatch for ${sample.metric}: got '${sample.unit}', expected '${spec.unit}'"
        }
        require(sample.value.isFinite()) { "value for ${sample.metric} must be finite" }
        metrics[MetricKey(sample.source, sample.metric, sample.ts)] = sample
    }

    override fun upsertSleep(session: SleepSession) {
        sleeps[SleepKey(session.source, session.startTs, session.endTs, session.stage)] = session
    }

    override fun upsertWorkout(workout: Workout) {
        workouts[WorkoutKey(workout.source, workout.sport, workout.startTs)] = workout
    }

    override fun metricSamples(): List<MetricSample> = metrics.values.toList()

    override fun sleepSessions(): List<SleepSession> = sleeps.values.toList()

    override fun workouts(): List<Workout> = workouts.values.toList()
}
