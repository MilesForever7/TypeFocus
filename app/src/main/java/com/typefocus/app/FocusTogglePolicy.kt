package com.typefocus.app

/** Pure policy: never turn an acquisition verification into a release. */
internal object FocusTogglePolicy {
    enum class Observation { CLEAR, EDITOR_FOCUSED, UNKNOWN, WINDOW_CHANGED }
    enum class Decision { VERIFIED, RETRY, UNVERIFIED, CANCELLED }

    fun shouldRelease(enabled: Boolean, waiting: Boolean, clicks: Int, nativeAttempts: Int): Boolean =
        enabled && !waiting && clicks==0 && nativeAttempts==0

    fun verify(observation: Observation, previousClear: Boolean, remaining: Int): Decision = when {
        observation==Observation.WINDOW_CHANGED -> Decision.CANCELLED
        observation==Observation.CLEAR && previousClear -> Decision.VERIFIED
        remaining>0 -> Decision.RETRY
        else -> Decision.UNVERIFIED
    }
}
