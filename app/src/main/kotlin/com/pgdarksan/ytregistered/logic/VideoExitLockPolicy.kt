package com.pgdarksan.ytregistered.logic

/**
 * Pure state machine tracking whether a video player session must block leaving
 * until the main video finishes playback (ignoring pre-roll/mid-roll ads).
 */
class VideoExitLockPolicy(
    val isSettingEnabled: Boolean
) {
    var hasObservedAd: Boolean = false
        private set
    var hasObservedMainPlayback: Boolean = false
        private set
    var hasVideoEnded: Boolean = false
        private set
    var emergencyUnlocked: Boolean = false
        private set
    var currentTimeSec: Int = 0
        private set
    var durationSec: Int = 0
        private set

    fun isLocked(): Boolean = isSettingEnabled && !hasVideoEnded && !emergencyUnlocked

    fun remainingSeconds(): Int {
        if (durationSec <= 0) return 0
        return (durationSec - currentTimeSec).coerceAtLeast(0)
    }

    /**
     * Updates state from periodic player telemetry.
     * Returns true once on the transition where the main video finishes.
     */
    fun onPlayerState(
        isAd: Boolean,
        isPlaying: Boolean,
        isEnded: Boolean,
        currentTimeSec: Int,
        durationSec: Int
    ): Boolean {
        if (isAd) {
            hasObservedAd = true
            return false
        }

        if (currentTimeSec >= 0) {
            this.currentTimeSec = currentTimeSec
        }
        if (durationSec > 0) {
            this.durationSec = durationSec
        }

        val effectiveDuration = this.durationSec
        if (effectiveDuration > 0 && ((isPlaying && !isEnded) || (this.currentTimeSec in 1 until effectiveDuration))) {
            hasObservedMainPlayback = true
        }

        if (!hasVideoEnded && hasObservedMainPlayback && effectiveDuration > 0 && isEnded) {
            hasVideoEnded = true
            return true
        }
        return false
    }

    /**
     * Handles the HTML5 video `ended` event.
     * Returns true once on the transition where the main video finishes.
     */
    fun onVideoEndedEvent(isAd: Boolean, durationSec: Int): Boolean {
        if (isAd) {
            hasObservedAd = true
            return false
        }
        if (durationSec > 0) {
            this.durationSec = durationSec
            this.currentTimeSec = durationSec
        }
        if (hasVideoEnded) return false
        if (this.durationSec <= 0) return false
        if (!hasObservedMainPlayback && hasObservedAd) return false

        hasVideoEnded = true
        return true
    }

    fun unlockEmergency() {
        emergencyUnlocked = true
    }
}
