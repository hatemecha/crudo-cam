package com.crudocam.camera

internal object ThreeAReusePolicy {
    const val MAX_AGE_NS = 650_000_000L

    fun canReuse(
        converged: Boolean,
        receivedAtNs: Long,
        nowNs: Long,
    ): Boolean = converged &&
        receivedAtNs > 0L &&
        nowNs >= receivedAtNs &&
        nowNs - receivedAtNs <= MAX_AGE_NS
}
