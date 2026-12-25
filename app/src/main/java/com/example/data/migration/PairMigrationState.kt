package com.example.data.migration

/**
 * Persistent state of moving one local couple space into another local couple space.
 * Stored in `couple_spaces` (Room v8) so it survives backup/restore together with the data
 * and is never mixed with the value of another device.
 *
 * - [NEW]: the space was created in Room v8 and has never been a merge target.
 * - [UNKNOWN]: the space was restored from an older backup or a legacy journal state, so it is
 *   impossible to prove that legacy hugs were not already merged. Automatic migration is blocked.
 * - [MERGE_COMMITTED]: records and hug counters were merged and the source marker was written
 *   in the same transaction; a rerun skips the merge and continues the remaining stages.
 * - [COMPLETED]: the migration journal reached COMMITTED; the migration is not repeated.
 */
object PairMigrationState {
    const val NEW = "NEW"
    const val UNKNOWN = "UNKNOWN"
    const val MERGE_COMMITTED = "MERGE_COMMITTED"
    const val COMPLETED = "COMPLETED"

    private val KNOWN = setOf(NEW, UNKNOWN, MERGE_COMMITTED, COMPLETED)

    /** Any unrecognized value is treated as UNKNOWN so migration never runs blindly. */
    fun normalize(raw: String?): String = if (raw != null && raw in KNOWN) raw else UNKNOWN
}
