//
// Copyright (c) 2023 ZettaScale Technology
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

import io.zenoh.*
import io.zenoh.bytes.Encoding
import io.zenoh.bytes.jniHandle
import io.zenoh.bytes.jniId
import io.zenoh.bytes.jniSchema
import io.zenoh.bytes.jniSel
import io.zenoh.bytes.IntoZBytes
import io.zenoh.bytes.ZBytes
import io.zenoh.exceptions.ZError
import io.zenoh.exceptions.throwZError
import io.zenoh.exceptions.throwZError0
import io.zenoh.jni.pubsub.Publisher as JniPublisher
import io.zenoh.keyexpr.KeyExpr
import io.zenoh.qos.CongestionControl
import io.zenoh.qos.Priority
import io.zenoh.session.SessionDeclaration
import kotlin.Throws

/**
 * A Zenoh Publisher.
 *
 * A publisher is automatically dropped when using it with the 'try-with-resources' statement (i.e. 'use' in Kotlin).
 * The session keeps only a *weak* reference to it: a publisher whose last reference is dropped is undeclared by the
 * garbage-collection backstop (non-deterministic — call [close] for prompt effect), and closing the session
 * undeclares any publisher still reachable.
 *
 * In order to declare a publisher, [Session.declarePublisher] must be called.
 *
 * Example:
 * ```java
 * try (Session session = Session.open()) {
 *     try (KeyExpr keyExpr = KeyExpr.tryFrom("demo/java/greeting")) {
 *         System.out.println("Declaring publisher on '" + keyExpr + "'...");
 *         try (Publisher publisher = session.declarePublisher(keyExpr)) {
 *             int i = 0;
 *             while (true) {
 *                 publisher.put("Hello for the " + i + "th time!");
 *                 Thread.sleep(1000);
 *                 i++;
 *             }
 *         }
 *     }
 * } catch (ZError | InterruptedException e) {
 *     System.out.println("Error: " + e);
 * }
 * ```
 *
 * The publisher configuration parameters can be later changed using the setter functions.
 *
 * @property keyExpr The key expression the publisher will be associated to.
 * @property encoding The encoding user by the publisher.
 */
class Publisher internal constructor(
    val keyExpr: KeyExpr,
    private var congestionControl: CongestionControl,
    private var priority: Priority,
    val encoding: Encoding,
    private var zPublisher: JniPublisher?,
) : SessionDeclaration, AutoCloseable {

    companion object {
        private val publisherNotValid = ZError("Publisher is not valid.")
    }

    /** Get the congestion control applied when routing the data. */
    fun congestionControl() = congestionControl

    /** Get the priority of the written data. */
    fun priority() = priority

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

    /** Only encoding and attachment apply. QoS and reliability come from the publisher declaration. */
    @Deprecated("Use put(payload, PublisherPutOptions) instead.")
    @Throws(ZError::class)
    fun put(payload: IntoZBytes, options: PutOptions) =
        performPut(payload, options.encoding, options.attachment)

    /** Only encoding and attachment apply. QoS and reliability come from the publisher declaration. */
    @Deprecated("Use put(payload, PublisherPutOptions) instead.")
    @Throws(ZError::class)
    fun put(payload: String, options: PutOptions) =
        performPut(ZBytes.from(payload), options.encoding, options.attachment)

    // Keep the default argument for existing Kotlin binaries that call delete$default.
    /** Only attachment applies. QoS and reliability come from the publisher declaration. */
    @Deprecated("Use delete(PublisherDeleteOptions) instead.")
    @Throws(ZError::class)
    fun delete(options: DeleteOptions = DeleteOptions()) = performDelete(options.attachment)

    private fun performDelete(attachment: IntoZBytes?) {
        val p = zPublisher ?: throw publisherNotValid
        p.delete(attachment?.into()?.bytes, throwZError0, throwZError)
    }

    /**
     * Returns `true` if the publisher is still running.
     */
    fun isValid(): Boolean {
        return zPublisher != null
    }

    override fun close() {
        undeclare()
    }

    override fun undeclare() {
        zPublisher?.close()
        zPublisher = null
    }

    @Throws(ZError::class)
    private fun performPut(payload: IntoZBytes, encoding: Encoding?, attachment: IntoZBytes?) {
        val p = zPublisher ?: throw publisherNotValid
        // `null` encoding = absent: the publisher's default encoding — set
        // NATIVELY at declare time — applies, and no encoding data crosses.
        // A per-put override rides this same call: bare handle, or (id,
        // schema) for a value-only (predefined) encoding.
        p.put(
            payload.into().bytes,
            encoding.jniSel, encoding.jniId, encoding.jniSchema, encoding.jniHandle,
            attachment?.into()?.bytes,
            throwZError0, throwZError,
        )
    }
}
