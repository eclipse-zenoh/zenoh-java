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
import io.zenoh.ext.HistoryConfig
import io.zenoh.ext.RecoveryConfig
import java.time.Duration

/**
 * Options for an [AdvancedSubscriber]. Each feature is independently opt-in.
 *
 * @property historyConfig Request history from publisher caches.
 * @property recoveryConfig Request retransmission of missed samples.
 * @property subscriberDetection Advertise this subscriber to advanced publishers.
 * @property queryTimeout Timeout for history and retransmission queries, in millisecond precision.
 */
@Unstable
data class AdvancedSubscriberOptions(
    var historyConfig: HistoryConfig? = null,
    var recoveryConfig: RecoveryConfig? = null,
    var subscriberDetection: Boolean = false,
    var queryTimeout: Duration? = null
)
