//
// Copyright (c) 2026 ZettaScale Technology
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License 2.0 which is available at
// http://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
// which is available at https://www.apache.org/licenses/LICENSE-2.0.
//
// SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
//
// Contributors:
//   ZettaScale Zenoh Team, <zenoh@zettascale.tech>
//

package io.zenoh.ext

import io.zenoh.annotations.Unstable
import io.zenoh.exceptions.ZError
import io.zenoh.jni.pubsub.CacheConfig as JniCacheConfig
import io.zenoh.jni.pubsub.HistoryConfig as JniHistoryConfig
import io.zenoh.jni.pubsub.MissDetectionConfig as JniMissDetectionConfig
import io.zenoh.jni.pubsub.RecoveryConfig as JniRecoveryConfig
import io.zenoh.jni.pubsub.RecoveryMode as JniRecoveryMode
import io.zenoh.jni.pubsub.RepliesConfig as JniRepliesConfig
import io.zenoh.qos.QoS
import java.time.Duration

/**
 * Keep the last [maxSamples] publications per resource for history and retransmission.
 * [repliesQoS] controls delivery of the cached replies. Enable sample miss detection
 * on the publisher or enable timestamping in the session configuration.
 */
@Unstable
data class CacheConfig @JvmOverloads constructor(
    var maxSamples: Long = 1,
    var repliesQoS: QoS = QoS.defaultResponse.copy()
) {
    internal fun toJni(): JniCacheConfig = JniCacheConfig(
        maxSamples.positive("Cache maxSamples"),
        JniRepliesConfig(repliesQoS.priority.jni, repliesQoS.congestionControl.jni, repliesQoS.express)
    )
}

/**
 * How often an advanced publisher announces its last sequence number.
 * The [period] must be at least one millisecond. The native binding uses whole milliseconds.
 */
@Unstable
sealed class HeartbeatMode(val period: Duration) {
    /** Send a heartbeat every [period] after the first publication. */
    class PeriodicHeartbeat(period: Duration) : HeartbeatMode(period)

    /** Send a heartbeat only if the sequence number changed during the last [period]. */
    class SporadicHeartbeat(period: Duration) : HeartbeatMode(period)
}

/**
 * Number publications so subscribers can detect gaps. An optional [heartbeat]
 * also lets them detect the loss of the last publication in a burst.
 */
@Unstable
data class MissDetectionConfig(var heartbeat: HeartbeatMode? = null) {
    internal fun toJni(): JniMissDetectionConfig {
        val mode = heartbeat
        return JniMissDetectionConfig(
            mode?.period?.positiveMillis("Heartbeat interval"),
            mode is HeartbeatMode.SporadicHeartbeat
        )
    }
}

/**
 * Request cached samples when subscribing. Enable [detectLatePublishers] to request
 * history from publishers advertising themselves after subscription as well.
 * [maxAgeSeconds] accepts fractional seconds. Omit [maxSamples] or [maxAgeSeconds]
 * to leave that limit unbounded.
 */
@Unstable
data class HistoryConfig @JvmOverloads constructor(
    var detectLatePublishers: Boolean = false,
    var maxSamples: Long? = null,
    var maxAgeSeconds: Double? = null
) {
    internal fun toJni(): JniHistoryConfig {
        val age = maxAgeSeconds
        if (age != null && (!age.isFinite() || age <= 0.0)) {
            throw ZError("History maxAgeSeconds must be finite and positive.")
        }
        return JniHistoryConfig(detectLatePublishers, maxSamples?.positive("History maxSamples"), age)
    }
}

/** Additional ways to detect the loss of the last sample from a publisher. */
@Unstable
sealed class RecoveryMode {
    /**
     * Query the publisher's cache every [period]. The period must be at least
     * one millisecond. The native binding uses whole milliseconds.
     */
    class PeriodicQuery(val period: Duration) : RecoveryMode()

    /** Listen for the publisher's periodic or sporadic heartbeats. */
    class Heartbeat : RecoveryMode()
}

/**
 * Request retransmission of missing samples from publishers with a cache and
 * sample miss detection. Without a [mode], gaps are detected on the next sample.
 * [retentionPeriod] controls how long to remember each publisher's last sample.
 */
@Unstable
data class RecoveryConfig @JvmOverloads constructor(
    var mode: RecoveryMode? = null,
    var retentionPeriod: Duration? = null
) {
    internal fun toJni(): JniRecoveryConfig {
        val recovery = when (val selected = mode) {
            is RecoveryMode.PeriodicQuery -> JniRecoveryMode.PeriodicQueries(
                selected.period.positiveMillis("Recovery query interval")
            )
            is RecoveryMode.Heartbeat -> JniRecoveryMode.Heartbeat
            null -> null
        }
        return JniRecoveryConfig(recovery, retentionPeriod?.positiveMillis("Retention period"))
    }
}

// JNI represents sample counts and time intervals as unsigned values.
private fun Long.positive(name: String): ULong {
    if (this <= 0) throw ZError("$name must be positive.")
    return toULong()
}

internal fun Duration.positiveMillis(name: String): ULong = try {
    toMillis().positive("$name in milliseconds")
} catch (e: ArithmeticException) {
    throw ZError("$name exceeds the supported range in milliseconds.")
}
