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

import io.zenoh.Session
import io.zenoh.annotations.Unstable
import io.zenoh.bytes.Encoding
import io.zenoh.bytes.IntoZBytes
import io.zenoh.bytes.ZBytes
import io.zenoh.bytes.jniHandle
import io.zenoh.bytes.jniId
import io.zenoh.bytes.jniSchema
import io.zenoh.bytes.jniSel
import io.zenoh.exceptions.ZError
import io.zenoh.exceptions.throwZError
import io.zenoh.exceptions.throwZError0
import io.zenoh.handlers.MatchingCallback
import io.zenoh.handlers.MatchingHandler
import io.zenoh.jni.VoidCallback
import io.zenoh.jni.pubsub.AdvancedPublisher as JniAdvancedPublisher
import io.zenoh.jni.pubsub.MatchingListener as JniMatchingListener
import io.zenoh.keyexpr.KeyExpr
import io.zenoh.qos.QoS
import io.zenoh.session.SessionDeclaration
import java.util.Optional
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingDeque

/**
 * A publisher with optional caching, sample miss detection and discovery.
 * Use [Session.declareAdvancedPublisher] to create one. Keep a reference while
 * publishing and use try-with-resources to close it and its matching listeners.
 */
@Unstable
class AdvancedPublisher internal constructor(
    val keyExpr: KeyExpr,
    val qos: QoS,
    val encoding: Encoding,
    private val publisher: JniAdvancedPublisher
) : SessionDeclaration, AutoCloseable {
    private val declaration = AdvancedDeclaration(publisher)

    fun congestionControl() = qos.congestionControl
    fun priority() = qos.priority

    /** Publish bytes with an optional encoding override and attachment. */
    @JvmOverloads
    @Throws(ZError::class)
    fun put(payload: IntoZBytes, options: PutOptions? = null) {
        val encodingOverride = options?.encoding
        publisher.put(
            payload.into().bytes,
            encodingOverride.jniSel, encodingOverride.jniId, encodingOverride.jniSchema, encodingOverride.jniHandle,
            options?.attachment?.into()?.bytes,
            throwZError0, throwZError
        )
    }

    /** Publish a UTF-8 string using the publisher's encoding unless overridden. */
    @JvmOverloads
    @Throws(ZError::class)
    fun put(payload: String, options: PutOptions? = null) = put(ZBytes.from(payload), options)

    /** Publish a deletion, optionally carrying an attachment. */
    @JvmOverloads
    @Throws(ZError::class)
    fun delete(options: DeleteOptions = DeleteOptions()) {
        publisher.delete(options.attachment?.into()?.bytes, throwZError0, throwZError)
    }

    /** Whether at least one subscriber currently matches this publisher. */
    @Throws(ZError::class)
    fun getMatchingStatus(): Boolean = publisher.matchingStatus(throwZError0, throwZError)

    /** Queue matching changes, followed by an empty Optional when the listener closes. */
    @Throws(ZError::class)
    fun declareMatchingListener(): HandlerMatchingListener<BlockingQueue<Optional<Boolean>>> {
        val queue = LinkedBlockingDeque<Optional<Boolean>>()
        val listener = listen({ queue.add(Optional.of(it)) }, { queue.add(Optional.empty()) })
        return HandlerMatchingListener(listener, queue)
    }

    /** Invoke [callback] when the matching status changes. */
    @Throws(ZError::class)
    fun declareMatchingListener(callback: MatchingCallback): CallbackMatchingListener =
        CallbackMatchingListener(listen(callback))

    /** Send matching changes to [handler] and notify it when the listener closes. */
    @Throws(ZError::class)
    fun <R> declareMatchingListener(handler: MatchingHandler<R>): HandlerMatchingListener<R> {
        val receiver = handler.receiver()
        return HandlerMatchingListener(listen(handler::handle, handler::onClose), receiver)
    }

    private fun listen(callback: MatchingCallback, onClose: VoidCallback = VoidCallback {}): JniMatchingListener {
        val listener = publisher.declareMatchingListener(callback::run, onClose, throwZError0, throwZError)
        return declaration.track(listener)
    }

    /** Receive matching changes until this publisher closes. */
    @Throws(ZError::class)
    fun declareBackgroundMatchingListener(callback: MatchingCallback) {
        publisher.declareBackgroundMatchingListener(callback::run, {}, throwZError0, throwZError)
    }

    /** Receive matching changes until this publisher closes, then call [MatchingHandler.onClose]. */
    @Throws(ZError::class)
    fun <R> declareBackgroundMatchingListener(handler: MatchingHandler<R>) {
        publisher.declareBackgroundMatchingListener(handler::handle, handler::onClose, throwZError0, throwZError)
    }

    fun isValid(): Boolean = !publisher.isClosed()
    override fun undeclare() = declaration.undeclare()
    override fun close() = undeclare()
}
