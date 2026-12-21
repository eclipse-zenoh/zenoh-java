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

package io.zenoh.pubsub

import io.zenoh.annotations.Unstable
import io.zenoh.bytes.Encoding
import io.zenoh.ext.CacheConfig
import io.zenoh.ext.MissDetectionConfig
import io.zenoh.qos.CongestionControl
import io.zenoh.qos.Priority
import io.zenoh.qos.QoS
import io.zenoh.qos.Reliability

/**
 * Delivery settings for an [AdvancedPublisher], with the same defaults as [PublisherOptions].
 *
 * @property cacheConfig Cache publications for history and retransmission.
 * @property sampleMissDetection Enable sequence numbers and optional heartbeats.
 * @property publisherDetection Advertise this publisher to advanced subscribers.
 */
@Unstable
data class AdvancedPublisherOptions(
    var reliability: Reliability = Reliability.RELIABLE,
    var encoding: Encoding = Encoding.defaultEncoding(),
    var express: Boolean = QoS.defaultPush.express,
    var congestionControl: CongestionControl = QoS.defaultPush.congestionControl,
    var priority: Priority = QoS.defaultPush.priority,
    var cacheConfig: CacheConfig? = null,
    var sampleMissDetection: MissDetectionConfig? = null,
    var publisherDetection: Boolean = false
)
