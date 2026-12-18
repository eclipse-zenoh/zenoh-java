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

package io.zenoh.handlers

import io.zenoh.annotations.Unstable

/** Receives true when a publisher has matching subscribers and false when the last one leaves. */
@Unstable
fun interface MatchingCallback {
    fun run(matching: Boolean)
}

/** A [Handler] for boolean matching changes, with a receiver and an end-of-stream hook. */
@Unstable
interface MatchingHandler<R> {
    fun handle(matching: Boolean)
    fun receiver(): R
    fun onClose()
}
