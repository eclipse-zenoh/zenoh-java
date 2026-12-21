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
import io.zenoh.handlers.BlockingQueueHandler
import io.zenoh.handlers.Callback
import io.zenoh.handlers.Handler
import io.zenoh.jni.VoidCallback
import io.zenoh.jni.pubsub.AdvancedPublisher as JniAdvancedPublisher
import io.zenoh.jni.pubsub.MatchingListener as JniMatchingListener
import io.zenoh.keyexpr.KeyExpr
import io.zenoh.matchingStatusCallbackOf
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

    /** Publish bytes using the publisher's encoding. */
    @Throws(ZError::class)
    fun put(payload: IntoZBytes) = performPut(payload, null, null)

    /** Publish bytes with an optional encoding override and attachment. */
    @Throws(ZError::class)
    fun put(payload: IntoZBytes, options: PublisherPutOptions) =
        performPut(payload, options.encoding, options.attachment)

    /** Publish a UTF-8 string using the publisher's encoding. */
    @Throws(ZError::class)
    fun put(payload: String) = put(ZBytes.from(payload))

    /** Publish a UTF-8 string with an optional encoding override and attachment. */
    @Throws(ZError::class)
    fun put(payload: String, options: PublisherPutOptions) = put(ZBytes.from(payload), options)

    /** Publish a deletion without an attachment. */
    @Throws(ZError::class)
    fun delete() = performDelete(null)

    /** Publish a deletion with an optional attachment. */
    @Throws(ZError::class)
    fun delete(options: PublisherDeleteOptions) = performDelete(options.attachment)

    private fun performPut(payload: IntoZBytes, encoding: Encoding?, attachment: IntoZBytes?) {
        publisher.put(
            payload.into().bytes,
            encoding.jniSel, encoding.jniId, encoding.jniSchema, encoding.jniHandle,
            attachment?.into()?.bytes,
            throwZError0, throwZError
        )
    }

    private fun performDelete(attachment: IntoZBytes?) {
        publisher.delete(attachment?.into()?.bytes, throwZError0, throwZError)
    }

    /** Whether at least one subscriber currently matches this publisher. */
    @Throws(ZError::class)
    fun getMatchingStatus(): MatchingStatus = MatchingStatus(publisher.matchingStatus(throwZError0, throwZError))

    /** Queue matching changes, followed by an empty Optional when the listener closes. */
    @Throws(ZError::class)
    fun declareMatchingListener(): HandlerMatchingListener<BlockingQueue<Optional<MatchingStatus>>> =
        declareMatchingListener(BlockingQueueHandler(LinkedBlockingDeque()))

    /** Invoke [callback] when the matching status changes. */
    @Throws(ZError::class)
    fun declareMatchingListener(callback: Callback<MatchingStatus>): CallbackMatchingListener =
        CallbackMatchingListener(listen(callback))

    /** Send matching changes to [handler] and notify it when the listener closes. */
    @Throws(ZError::class)
    fun <R> declareMatchingListener(handler: Handler<MatchingStatus, R>): HandlerMatchingListener<R> {
        val receiver = handler.receiver()
        return HandlerMatchingListener(listen(handler::handle, handler::onClose), receiver)
    }

    private fun listen(callback: Callback<MatchingStatus>, onClose: VoidCallback = VoidCallback {}): JniMatchingListener {
        val listener = publisher.declareMatchingListener(
            matchingStatusCallbackOf(callback::run), onClose, throwZError0, throwZError
        )
        return declaration.track(listener)
    }

    /** Receive matching changes until this publisher closes. */
    @Throws(ZError::class)
    fun declareBackgroundMatchingListener(callback: Callback<MatchingStatus>) {
        publisher.declareBackgroundMatchingListener(
            matchingStatusCallbackOf(callback::run), {}, throwZError0, throwZError
        )
    }

    /** Receive matching changes until this publisher closes, then call [Handler.onClose]. */
    @Throws(ZError::class)
    fun <R> declareBackgroundMatchingListener(handler: Handler<MatchingStatus, R>) {
        publisher.declareBackgroundMatchingListener(
            matchingStatusCallbackOf(handler::handle), handler::onClose, throwZError0, throwZError
        )
    }

    fun isValid(): Boolean = !publisher.isClosed()
    override fun undeclare() = declaration.undeclare()
    override fun close() = undeclare()
}
