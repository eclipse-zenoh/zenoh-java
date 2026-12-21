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

import io.zenoh.bytes.Encoding
import io.zenoh.bytes.IntoZBytes
import io.zenoh.bytes.ZBytes

/**
 * Options for a single PUT from a [Publisher] or [AdvancedPublisher].
 * Configure QoS and reliability when declaring the publisher.
 *
 * @property encoding Overrides the publisher's encoding for this sample. A null value keeps the declared encoding.
 * @property attachment Optional attachment for this sample.
 */
data class PublisherPutOptions(
    var encoding: Encoding? = null,
    var attachment: IntoZBytes? = null
) {
    fun setAttachment(attachment: String) = apply { this.attachment = ZBytes.from(attachment) }
}
