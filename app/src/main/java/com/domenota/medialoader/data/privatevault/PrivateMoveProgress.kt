package com.domenota.medialoader.data.privatevault

enum class PrivateMovePhase { WAITING, IDENTITY, COPY, VERIFY, PRIVACY, COMMIT, DELETE }

data class PrivateMoveProgress(
    val run: Long = 0, val total: Int = 0, val processed: Int = 0, val failed: Int = 0,
    val current: Int = 0, val phase: PrivateMovePhase = PrivateMovePhase.WAITING,
    /** True only after the current move returns successfully, including public source cleanup. */
    val currentCompleted: Boolean = false,
    /** Last successfully completed file number; survives conflation and the next file's start. */
    val lastCompletedFile: Int = 0,
)

data class PrivateMoveMetrics(val total: Int, val processed: Int, val failed: Int, val phaseMillis: Map<PrivateMovePhase, Long>)
