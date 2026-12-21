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
import io.zenoh.exceptions.ZError
import io.zenoh.exceptions.throwZError
import io.zenoh.exceptions.throwZError0
import io.zenoh.handlers.BlockingQueueHandler
import io.zenoh.handlers.Callback
import io.zenoh.handlers.Handler
import io.zenoh.jni.VoidCallback
import io.zenoh.jni.pubsub.AdvancedSubscriber as JniAdvancedSubscriber
import io.zenoh.jni.pubsub.SampleMissListener as JniSampleMissListener
import io.zenoh.jni.pubsub.Subscriber as JniSubscriber
import io.zenoh.keyexpr.KeyExpr
import io.zenoh.liveliness.LivelinessSubscriberOptions
import io.zenoh.sample.Sample
import io.zenoh.sampleCallbackOf
import io.zenoh.sampleMissCallbackOf
import io.zenoh.session.SessionDeclaration
import java.util.Optional
import java.util.concurrent.BlockingQueue
import java.util.concurrent.LinkedBlockingDeque

/**
 * A subscription with optional history, recovery and discovery. The declaring
 * [Session] keeps it active until either the subscription or the session closes.
 *
 * [CallbackAdvancedSubscriber] delivers samples to a callback.
 * [HandlerAdvancedSubscriber] exposes the receiver of the default or custom handler.
 */
@Unstable
sealed class AdvancedSubscriber(
    val keyExpr: KeyExpr,
    private val subscriber: JniAdvancedSubscriber
) : SessionDeclaration, AutoCloseable {
    @get:JvmSynthetic
    internal val declaration = AdvancedDeclaration(subscriber)

    /** Queue sample misses, followed by an empty Optional when the listener closes. */
    @Throws(ZError::class)
    fun declareSampleMissListener(): HandlerSampleMissListener<BlockingQueue<Optional<Miss>>> =
        declareSampleMissListener(BlockingQueueHandler(LinkedBlockingDeque()))

    /** Report gaps in the sequence from publishers with sample miss detection enabled. */
    @Throws(ZError::class)
    fun declareSampleMissListener(callback: Callback<Miss>): CallbackSampleMissListener =
        CallbackSampleMissListener(listenForMisses(callback))

    /** Send sample misses to [handler] and notify it when the listener closes. */
    @Throws(ZError::class)
    fun <R> declareSampleMissListener(handler: Handler<Miss, R>): HandlerSampleMissListener<R> {
        val receiver = handler.receiver()
        return HandlerSampleMissListener(listenForMisses(handler::handle, handler::onClose), receiver)
    }

    private fun listenForMisses(callback: Callback<Miss>, onClose: VoidCallback = VoidCallback {}): JniSampleMissListener {
        val listener = subscriber.declareSampleMissListener(
            sampleMissCallbackOf(callback::run), onClose, throwZError0, throwZError
        )
        return declaration.track(listener)
    }

    /** Receive sample misses until this subscriber closes. */
    @Throws(ZError::class)
    fun declareBackgroundSampleMissListener(callback: Callback<Miss>) {
        subscriber.declareBackgroundSampleMissListener(
            sampleMissCallbackOf(callback::run), {}, throwZError0, throwZError
        )
    }

    /** Receive sample misses until this subscriber closes, then call [Handler.onClose]. */
    @Throws(ZError::class)
    fun <T> declareBackgroundSampleMissListener(handler: Handler<Miss, T>) {
        subscriber.declareBackgroundSampleMissListener(
            sampleMissCallbackOf(handler::handle), handler::onClose, throwZError0, throwZError
        )
    }

    /**
     * Queue discovery events for publishers advertising themselves. A PUT announces a
     * publisher and a DELETE reports its departure. Enable [LivelinessSubscriberOptions.history]
     * to include publishers already present when discovery starts.
     */
    @JvmOverloads
    @Throws(ZError::class)
    fun declareDetectPublishersSubscriber(
        options: LivelinessSubscriberOptions = LivelinessSubscriberOptions()
    ): HandlerSubscriber<BlockingQueue<Optional<Sample>>> =
        declareDetectPublishersSubscriber(BlockingQueueHandler(LinkedBlockingDeque()), options)

    /** Report publisher arrivals and departures, optionally including existing publishers. */
    @JvmOverloads
    @Throws(ZError::class)
    fun declareDetectPublishersSubscriber(
        callback: Callback<Sample>, options: LivelinessSubscriberOptions = LivelinessSubscriberOptions()
    ): CallbackSubscriber = CallbackSubscriber(keyExpr, detectPublishers(callback, {}, options))

    /** Deliver publisher discovery events to [handler] until either subscription closes. */
    @JvmOverloads
    @Throws(ZError::class)
    fun <T> declareDetectPublishersSubscriber(
        handler: Handler<Sample, T>, options: LivelinessSubscriberOptions = LivelinessSubscriberOptions()
    ): HandlerSubscriber<T> {
        val receiver = handler.receiver()
        val detector = detectPublishers(handler::handle, handler::onClose, options)
        return HandlerSubscriber(keyExpr, detector, receiver)
    }

    /** Detect publishers in the background until this advanced subscriber closes. */
    @JvmOverloads
    @Throws(ZError::class)
    fun declareBackgroundDetectPublishersSubscriber(
        callback: Callback<Sample>, options: LivelinessSubscriberOptions = LivelinessSubscriberOptions()
    ) {
        detectPublishers(callback, {}, options)
    }

    /** Detect publishers until this advanced subscriber closes, then call [Handler.onClose]. */
    @JvmOverloads
    @Throws(ZError::class)
    fun <T> declareBackgroundDetectPublishersSubscriber(
        handler: Handler<Sample, T>, options: LivelinessSubscriberOptions = LivelinessSubscriberOptions()
    ) {
        detectPublishers(handler::handle, handler::onClose, options)
    }

    private fun detectPublishers(
        callback: Callback<Sample>, onClose: VoidCallback, options: LivelinessSubscriberOptions
    ): JniSubscriber {
        // Native discovery creates a separate session-level liveliness subscription.
        // Retain its handle even in background mode so it ends with this subscriber.
        val detector = subscriber.declareDetectPublishersSubscriber(
            sampleCallbackOf(callback::run), onClose, options.history, throwZError0, throwZError
        )
        return declaration.track(detector)
    }

    fun isValid(): Boolean = !subscriber.isClosed()
    override fun undeclare() = declaration.undeclare()
    override fun close() = undeclare()
}

/** Delivers historical, recovered and live samples to a callback. */
@Unstable
class CallbackAdvancedSubscriber internal constructor(
    keyExpr: KeyExpr, subscriber: JniAdvancedSubscriber
) : AdvancedSubscriber(keyExpr, subscriber)

/** Provides the default sample queue or a custom handler's [receiver]. */
@Unstable
class HandlerAdvancedSubscriber<R> internal constructor(
    keyExpr: KeyExpr, subscriber: JniAdvancedSubscriber, val receiver: R
) : AdvancedSubscriber(keyExpr, subscriber)
