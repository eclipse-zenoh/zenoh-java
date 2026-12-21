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

import io.zenoh.ZenohType
import io.zenoh.annotations.Unstable
import io.zenoh.config.EntityGlobalId
import io.zenoh.exceptions.ZError
import io.zenoh.jni.NativeHandle
import io.zenoh.jni.pubsub.MatchingListener as JniMatchingListener
import io.zenoh.jni.pubsub.SampleMissListener as JniSampleMissListener
import io.zenoh.session.SessionDeclaration

/** The [source] publisher and number [nb] of samples missing from its sequence. */
@Unstable
data class Miss(val source: EntityGlobalId, val nb: Long) : ZenohType

/** [matching] is true when at least one subscriber matches the publisher. */
@Unstable
data class MatchingStatus(val matching: Boolean) : ZenohType

/** A listener for changes in an [AdvancedPublisher]'s matching status. */
@Unstable
sealed class MatchingListener(private val listener: JniMatchingListener) : SessionDeclaration, AutoCloseable {
    fun isValid(): Boolean = !listener.isClosed()
    override fun undeclare() = listener.close()
    override fun close() = undeclare()
}

/** Delivers matching changes to a callback. */
@Unstable
class CallbackMatchingListener internal constructor(listener: JniMatchingListener) : MatchingListener(listener)

/** Provides the default queue or the custom matching handler's [receiver]. */
@Unstable
class HandlerMatchingListener<R> internal constructor(
    listener: JniMatchingListener, val receiver: R
) : MatchingListener(listener)

/** A listener for [Miss] events from publishers that enabled sample miss detection. */
@Unstable
sealed class SampleMissListener(private val listener: JniSampleMissListener) : SessionDeclaration, AutoCloseable {
    fun isValid(): Boolean = !listener.isClosed()
    override fun undeclare() = listener.close()
    override fun close() = undeclare()
}

/** Delivers [Miss] events to a callback. */
@Unstable
class CallbackSampleMissListener internal constructor(listener: JniSampleMissListener) : SampleMissListener(listener)

/** Provides the default queue or the custom sample miss handler's [receiver]. */
@Unstable
class HandlerSampleMissListener<R> internal constructor(
    listener: JniSampleMissListener, val receiver: R
) : SampleMissListener(listener)

// A listener can be closed independently or by its owner. The session can keep
// the native declaration alive without retaining a closed receiver's queue.
internal class AdvancedDeclaration(private val owner: NativeHandle) : SessionDeclaration {
    private val handles = mutableListOf<NativeHandle>()

    fun <T : NativeHandle> track(handle: T): T {
        synchronized(handles) {
            if (!owner.isClosed()) {
                handles.removeAll { it.isClosed() }
                handles.add(handle)
                return handle
            }
        }
        // The owner closed between the native declaration and registration.
        handle.close()
        throw ZError("The listener's owner is closed.")
    }

    override fun undeclare() {
        owner.close()
        // Closing a handle can run arbitrary user callbacks. Release the lock first.
        val pending = synchronized(handles) {
            handles.toList().also { handles.clear() }
        }
        pending.forEach { it.close() }
    }
}
