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

package io.zenoh;

import io.zenoh.bytes.Encoding;
import io.zenoh.bytes.ZBytes;
import io.zenoh.exceptions.ZError;
import io.zenoh.ext.CacheConfig;
import io.zenoh.ext.HeartbeatMode;
import io.zenoh.ext.HistoryConfig;
import io.zenoh.ext.MissDetectionConfig;
import io.zenoh.ext.RecoveryConfig;
import io.zenoh.ext.RecoveryMode;
import io.zenoh.handlers.Handler;
import io.zenoh.keyexpr.KeyExpr;
import io.zenoh.liveliness.LivelinessSubscriberOptions;
import io.zenoh.pubsub.AdvancedPublisherOptions;
import io.zenoh.pubsub.AdvancedSubscriberOptions;
import io.zenoh.pubsub.CallbackAdvancedSubscriber;
import io.zenoh.pubsub.CallbackMatchingListener;
import io.zenoh.pubsub.CallbackSampleMissListener;
import io.zenoh.pubsub.HandlerAdvancedSubscriber;
import io.zenoh.pubsub.HandlerMatchingListener;
import io.zenoh.pubsub.HandlerSampleMissListener;
import io.zenoh.pubsub.MatchingStatus;
import io.zenoh.pubsub.Miss;
import io.zenoh.pubsub.PublisherDeleteOptions;
import io.zenoh.pubsub.PublisherPutOptions;
import io.zenoh.qos.CongestionControl;
import io.zenoh.qos.Priority;
import io.zenoh.sample.Sample;
import io.zenoh.sample.SampleKind;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class AdvancedPubSubTest {
    private Session session;
    private KeyExpr key;

    @Before
    public void setUp() throws ZError {
        session = Zenoh.open(Config.fromJson5(
                "{scouting: {multicast: {enabled: false}}, timestamping: {enabled: false}}"));
        key = KeyExpr.tryFrom("test/advanced/java");
    }

    @After
    public void tearDown() {
        if (session != null) {
            session.close();
        }
    }

    private static <T> T next(BlockingQueue<T> queue) throws InterruptedException {
        T value = queue.poll(5, TimeUnit.SECONDS);
        assertNotNull("Timed out waiting for a Zenoh event", value);
        return value;
    }

    @Test
    public void advancedPublisherServesOrdinarySubscriberAndReusesDeclaredKey() throws Exception {
        var options = new AdvancedPublisherOptions();
        options.setEncoding(Encoding.from("text/plain;utf-8"));
        options.setCongestionControl(CongestionControl.BLOCK);
        options.setPriority(Priority.DATA_HIGH);
        options.setExpress(true);
        var declared = session.declareKeyExpr(key.toString());
        try (var subscriber = session.declareSubscriber(key);
             var publisher = session.declareAdvancedPublisher(declared, options)) {
            assertSame(declared, publisher.getKeyExpr());
            assertEquals(options.getEncoding(), publisher.getEncoding());
            assertTrue(publisher.getMatchingStatus().getMatching());
            publisher.put("first");
            var first = next(subscriber.getReceiver()).orElseThrow();
            assertEquals(ZBytes.from("first"), first.getPayload());
            assertEquals(options.getEncoding(), first.getEncoding());
            assertEquals(Priority.DATA_HIGH, first.getPriority());
            assertEquals(CongestionControl.BLOCK, first.getCongestionControl());
            assertTrue(first.getExpress());

            var put = new PublisherPutOptions();
            put.setEncoding(Encoding.TEXT_JSON);
            put.setAttachment("metadata");
            publisher.put(ZBytes.from("{}"), put);
            var second = next(subscriber.getReceiver()).orElseThrow();
            assertEquals(Encoding.TEXT_JSON, second.getEncoding());
            assertEquals(ZBytes.from("metadata"), second.getAttachment());
            assertEquals(Priority.DATA_HIGH, second.getPriority());
            assertEquals(CongestionControl.BLOCK, second.getCongestionControl());
            assertTrue(second.getExpress());

            publisher.put("third", new PublisherPutOptions().setAttachment("only"));
            var third = next(subscriber.getReceiver()).orElseThrow();
            assertEquals(options.getEncoding(), third.getEncoding());
            assertEquals(ZBytes.from("only"), third.getAttachment());

            var delete = new PublisherDeleteOptions();
            delete.setAttachment("removed");
            publisher.delete(delete);
            var removed = next(subscriber.getReceiver()).orElseThrow();
            assertEquals(SampleKind.DELETE, removed.getKind());
            assertEquals(ZBytes.from("removed"), removed.getAttachment());
        }

        var samples = new LinkedBlockingQueue<Sample>();
        try (var subscriber = session.declareAdvancedSubscriber(declared, samples::add);
             var publisher = session.declarePublisher(declared)) {
            assertSame(declared, subscriber.getKeyExpr());
            publisher.put("ordinary");
            assertEquals(ZBytes.from("ordinary"), next(samples).getPayload());
        }
        session.undeclare(declared);
    }

    @Test
    public void advancedPublisherRejectsNullOptions() throws ZError {
        try (var publisher = session.declareAdvancedPublisher(key)) {
            assertThrows(NullPointerException.class, () -> publisher.put("data", null));
            assertThrows(NullPointerException.class, () -> publisher.put(ZBytes.from("data"), null));
            assertThrows(NullPointerException.class, () -> publisher.delete(null));
        }
    }

    @Test
    public void failedCacheDeclarationPreservesTheDeclaredKeyForRetry() throws Exception {
        var declared = session.declareKeyExpr(key.toString());
        var options = new AdvancedPublisherOptions();
        options.setCacheConfig(new CacheConfig());
        // Without session timestamping the native cache needs sequence numbers.
        assertThrows(ZError.class, () -> session.declareAdvancedPublisher(declared, options));
        options.setSampleMissDetection(new MissDetectionConfig());
        try (var publisher = session.declareAdvancedPublisher(declared, options);
             var subscriber = session.declareAdvancedSubscriber(declared)) {
            publisher.put("retry");
            assertEquals(ZBytes.from("retry"), next(subscriber.getReceiver()).orElseThrow().getPayload());
        }
        session.undeclare(declared);
    }

    @Test
    public void historyReplaysTheRequestedTailBeforeLiveSamples() throws Exception {
        var pubOptions = new AdvancedPublisherOptions();
        pubOptions.setCacheConfig(new CacheConfig(3));
        pubOptions.setSampleMissDetection(new MissDetectionConfig(
                new HeartbeatMode.PeriodicHeartbeat(Duration.ofMillis(100))));
        pubOptions.setPublisherDetection(true);
        var subOptions = new AdvancedSubscriberOptions();
        subOptions.setHistoryConfig(new HistoryConfig(true, 2L, 60.5));
        subOptions.setRecoveryConfig(new RecoveryConfig(new RecoveryMode.Heartbeat(), Duration.ofMinutes(1)));
        subOptions.setQueryTimeout(Duration.ofSeconds(2));
        subOptions.setSubscriberDetection(true);

        try (var publisher = session.declareAdvancedPublisher(key, pubOptions)) {
            publisher.put("one");
            publisher.put("two");
            publisher.put("three");
            try (var subscriber = session.declareAdvancedSubscriber(key, subOptions)) {
                var samples = subscriber.getReceiver();
                assertEquals(ZBytes.from("two"), next(samples).orElseThrow().getPayload());
                assertEquals(ZBytes.from("three"), next(samples).orElseThrow().getPayload());
                publisher.put("live");
                assertEquals(ZBytes.from("live"), next(samples).orElseThrow().getPayload());
                publisher.delete();
                assertEquals(SampleKind.DELETE, next(samples).orElseThrow().getKind());
            }
        }
    }

    @Test
    public void matchingAndDiscoveryFollowTheirOwners() throws Exception {
        var options = new AdvancedPublisherOptions();
        options.setPublisherDetection(true);
        options.setSampleMissDetection(new MissDetectionConfig(
                new HeartbeatMode.SporadicHeartbeat(Duration.ofMillis(250))));
        var publisher = session.declareAdvancedPublisher(key, options);
        assertFalse(publisher.getMatchingStatus().getMatching());
        var matching = publisher.declareMatchingListener();
        var changes = new LinkedBlockingQueue<MatchingStatus>();
        publisher.declareBackgroundMatchingListener(changes::add);
        var subscriber = session.declareAdvancedSubscriber(key);
        assertTrue(next(matching.getReceiver()).orElseThrow().getMatching());
        assertTrue(next(changes).getMatching());
        assertTrue(publisher.getMatchingStatus().getMatching());

        var discovery = new LivelinessSubscriberOptions(true);
        var detector = subscriber.declareDetectPublishersSubscriber(discovery);
        assertEquals(SampleKind.PUT, next(detector.getReceiver()).orElseThrow().getKind());
        var background = new RecordingHandler<Sample>();
        subscriber.declareBackgroundDetectPublishersSubscriber(background, discovery);
        assertEquals(SampleKind.PUT, next(background.receiver()).orElseThrow().getKind());

        matching.undeclare();
        assertFalse(matching.isValid());
        assertEquals(Optional.empty(), next(matching.getReceiver()));
        subscriber.close();
        assertFalse(detector.isValid());
        assertEquals(Optional.empty(), next(detector.getReceiver()));
        assertEquals(Optional.empty(), next(background.receiver()));
        assertFalse(next(changes).getMatching());
        assertFalse(publisher.getMatchingStatus().getMatching());
        publisher.close();
    }

    @Test
    public void discoveryOnlyReportsExistingPublishersWhenHistoryIsEnabled() throws Exception {
        var options = new AdvancedPublisherOptions();
        options.setPublisherDetection(true);
        var history = new LivelinessSubscriberOptions(true);
        var events = new LinkedBlockingQueue<Sample>();
        var background = new LinkedBlockingQueue<Sample>();
        var handler = new RecordingHandler<Sample>();
        try (var publisher = session.declareAdvancedPublisher(key, options);
             var subscriber = session.declareAdvancedSubscriber(key);
             var live = subscriber.declareDetectPublishersSubscriber();
             var callback = subscriber.declareDetectPublishersSubscriber(events::add, history);
             var handled = subscriber.declareDetectPublishersSubscriber(handler, history)) {
            subscriber.declareBackgroundDetectPublishersSubscriber(background::add, history);
            assertEquals(SampleKind.PUT, next(events).getKind());
            assertEquals(SampleKind.PUT, next(handled.getReceiver()).orElseThrow().getKind());
            assertEquals(SampleKind.PUT, next(background).getKind());

            publisher.close();
            // Without history the first event is the departure, with no preceding PUT.
            assertEquals(SampleKind.DELETE, next(live.getReceiver()).orElseThrow().getKind());
            assertEquals(SampleKind.DELETE, next(events).getKind());
        }
    }

    @Test
    public void discoveryCallbackReportsArrivalAndDepartureOfTheSamePublisher() throws Exception {
        var options = new AdvancedPublisherOptions();
        options.setPublisherDetection(true);
        var events = new LinkedBlockingQueue<Sample>();
        try (var subscriber = session.declareAdvancedSubscriber(key);
             var detector = subscriber.declareDetectPublishersSubscriber(events::add)) {
            Sample arrival;
            try (var publisher = session.declareAdvancedPublisher(key, options)) {
                arrival = next(events);
                assertEquals(SampleKind.PUT, arrival.getKind());
            }
            var departure = next(events);
            assertEquals(SampleKind.DELETE, departure.getKind());
            assertEquals(arrival.getKeyExpr(), departure.getKeyExpr());
            assertTrue(detector.isValid());
        }
    }

    @Test
    public void callbackDeclarationsHaveNoReceiver() throws Exception {
        var samples = new LinkedBlockingQueue<Sample>();
        var changes = new LinkedBlockingQueue<MatchingStatus>();
        try (var publisher = session.declareAdvancedPublisher(key);
             CallbackMatchingListener matching = publisher.declareMatchingListener(changes::add);
             CallbackAdvancedSubscriber subscriber = session.declareAdvancedSubscriber(key, samples::add);
             CallbackSampleMissListener misses = subscriber.declareSampleMissListener(miss -> {})) {
            assertThrows(NoSuchMethodException.class, () -> subscriber.getClass().getMethod("getReceiver"));
            assertThrows(NoSuchMethodException.class, () -> matching.getClass().getMethod("getReceiver"));
            assertThrows(NoSuchMethodException.class, () -> misses.getClass().getMethod("getReceiver"));
            assertTrue(next(changes).getMatching());
            publisher.put("callback");
            assertEquals(ZBytes.from("callback"), next(samples).getPayload());
            subscriber.close();
            assertFalse(misses.isValid());
            assertFalse(next(changes).getMatching());
        }
    }

    @Test
    public void sessionClosesHandlersAndListenersExactlyOnce() throws Exception {
        var handler = new RecordingHandler<Sample>();
        HandlerAdvancedSubscriber<BlockingQueue<Optional<Sample>>> subscriber =
                session.declareAdvancedSubscriber(key, handler);
        assertSame(handler.receiver(), subscriber.getReceiver());
        var misses = subscriber.declareSampleMissListener();
        var background = new RecordingHandler<Miss>();
        subscriber.declareBackgroundSampleMissListener(background);
        var publisher = session.declareAdvancedPublisher(key);
        var matching = publisher.declareMatchingListener();
        assertTrue(next(matching.getReceiver()).orElseThrow().getMatching());
        publisher.put(ZBytes.from("test"));
        assertEquals(ZBytes.from("test"), next(handler.receiver()).orElseThrow().getPayload());

        session.close();
        subscriber.close();
        publisher.undeclare();
        misses.close();
        assertFalse(publisher.isValid());
        assertFalse(subscriber.isValid());
        assertFalse(matching.isValid());
        assertFalse(misses.isValid());
        assertEquals(Optional.empty(), next(handler.receiver()));
        assertEquals(Optional.empty(), next(misses.getReceiver()));
        // The last subscriber can disappear before the matching listener closes.
        var event = next(matching.getReceiver());
        if (event.isPresent()) {
            assertFalse(event.get().getMatching());
            event = next(matching.getReceiver());
        }
        assertEquals(Optional.empty(), event);
        assertEquals(Optional.empty(), next(background.receiver()));
        assertTrue(handler.receiver().isEmpty());
        assertTrue(misses.getReceiver().isEmpty());
        assertTrue(matching.getReceiver().isEmpty());
        assertTrue(background.receiver().isEmpty());
        assertThrows(ZError.class, () -> publisher.put("closed"));
        assertThrows(ZError.class, publisher::delete);
        assertThrows(ZError.class, publisher::getMatchingStatus);
        assertThrows(ZError.class, publisher::declareMatchingListener);
        assertThrows(ZError.class, subscriber::declareSampleMissListener);
        assertThrows(ZError.class, subscriber::declareDetectPublishersSubscriber);
        assertThrows(ZError.class, () -> session.declareAdvancedPublisher(key));
        assertThrows(ZError.class, () -> session.declareAdvancedSubscriber(key));
    }

    @Test
    public void matchingHandlerReceivesChangesAndClosesWithPublisher() throws Exception {
        var handler = new RecordingHandler<MatchingStatus>();
        var background = new RecordingHandler<MatchingStatus>();
        try (var subscriber = session.declareSubscriber(key);
             var publisher = session.declareAdvancedPublisher(key)) {
            HandlerMatchingListener<BlockingQueue<Optional<MatchingStatus>>> listener =
                    publisher.declareMatchingListener(handler);
            publisher.declareBackgroundMatchingListener(background);
            assertSame(handler.receiver(), listener.getReceiver());
            var status = publisher.getMatchingStatus();
            assertTrue(status.getMatching());
            assertEquals(status, next(listener.getReceiver()).orElseThrow());
            assertEquals(status, next(background.receiver()).orElseThrow());
            publisher.close();
            assertFalse(listener.isValid());
            assertEquals(Optional.empty(), next(handler.receiver()));
            assertEquals(Optional.empty(), next(background.receiver()));
            listener.close();
            assertTrue(handler.receiver().isEmpty());
            assertTrue(background.receiver().isEmpty());
        }
    }

    @Test
    public void closingSessionRejectsDeclarationsFromOnClose() throws Exception {
        var closed = new LinkedBlockingQueue<Boolean>();
        session.declareAdvancedSubscriber(key, new RecordingHandler<Sample>() {
            @Override
            public void onClose() {
                try (var publisher = session.declareAdvancedPublisher(key)) {
                    closed.add(false);
                } catch (ZError e) {
                    closed.add(session.isClosed());
                }
            }
        });
        session.close();
        assertTrue(next(closed));
    }

    @Test
    public void disconnectedSubscribersReportOrRecoverTheGap() throws Exception {
        // Force both clients through the same local router. Dropping the router
        // interrupts delivery without destroying either endpoint's sequence state.
        String endpoint;
        try (var socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            endpoint = "tcp/127.0.0.1:" + socket.getLocalPort();
        }
        String scouting = "scouting: {multicast: {enabled: false}}";
        var routerConfig = Config.fromJson5("{mode: 'router', " + scouting +
                ", listen: {endpoints: ['" + endpoint + "']}}");
        var clientConfig = Config.fromJson5("{mode: 'client', " + scouting +
                ", connect: {endpoints: ['" + endpoint + "'], retry: {period_init_ms: 100, period_max_ms: 250}}}");
        var pubOptions = new AdvancedPublisherOptions();
        pubOptions.setCacheConfig(new CacheConfig(2));
        var period = Duration.ofMillis(100);
        pubOptions.setSampleMissDetection(new MissDetectionConfig(new HeartbeatMode.PeriodicHeartbeat(period)));
        var recovery = new AdvancedSubscriberOptions();
        recovery.setRecoveryConfig(new RecoveryConfig(new RecoveryMode.PeriodicQuery(period)));
        var heartbeat = new AdvancedSubscriberOptions();
        heartbeat.setRecoveryConfig(new RecoveryConfig(new RecoveryMode.Heartbeat()));
        var missHandler = new RecordingHandler<Miss>();

        try (var router = Zenoh.open(routerConfig);
             var sender = Zenoh.open(clientConfig);
             var receiver = Zenoh.open(clientConfig);
             var publisher = sender.declareAdvancedPublisher(key, pubOptions);
             var matches = publisher.declareMatchingListener();
             var reporting = receiver.declareAdvancedSubscriber(key);
             var misses = reporting.declareSampleMissListener();
             HandlerSampleMissListener<BlockingQueue<Optional<Miss>>> handledMisses =
                     reporting.declareSampleMissListener(missHandler);
             var recovering = receiver.declareAdvancedSubscriber(key, recovery);
             var listening = receiver.declareAdvancedSubscriber(key, heartbeat)) {
            assertSame(missHandler.receiver(), handledMisses.getReceiver());
            var reported = new LinkedBlockingQueue<Miss>();
            reporting.declareBackgroundSampleMissListener(reported::add);
            assertTrue(next(matches.getReceiver()).orElseThrow().getMatching());
            publisher.put("before");
            assertEquals(ZBytes.from("before"), next(reporting.getReceiver()).orElseThrow().getPayload());
            assertEquals(ZBytes.from("before"), next(recovering.getReceiver()).orElseThrow().getPayload());
            assertEquals(ZBytes.from("before"), next(listening.getReceiver()).orElseThrow().getPayload());

            router.close();
            assertFalse(next(matches.getReceiver()).orElseThrow().getMatching());
            publisher.put("missed");

            try (var reconnected = Zenoh.open(routerConfig)) {
                assertTrue(next(matches.getReceiver()).orElseThrow().getMatching());
                assertEquals(ZBytes.from("missed"), next(recovering.getReceiver()).orElseThrow().getPayload());
                assertEquals(ZBytes.from("missed"), next(listening.getReceiver()).orElseThrow().getPayload());
                publisher.put("after");
                var miss = next(misses.getReceiver()).orElseThrow();
                assertEquals(miss, next(handledMisses.getReceiver()).orElseThrow());
                assertEquals(miss, next(reported));
                assertEquals(1L, miss.getNb());
                assertEquals(sender.info().zid(), miss.getSource().getZid());
                assertEquals(ZBytes.from("after"), next(reporting.getReceiver()).orElseThrow().getPayload());
                assertEquals(ZBytes.from("after"), next(recovering.getReceiver()).orElseThrow().getPayload());
                assertEquals(ZBytes.from("after"), next(listening.getReceiver()).orElseThrow().getPayload());
            }
        }
    }

    @Test
    public void heartbeatAndRecoveryRejectPeriodsOutsideTheMillisecondRange() {
        var pub = new AdvancedPublisherOptions();
        var sub = new AdvancedSubscriberOptions();
        for (var period : new Duration[] {
                Duration.ofMillis(-1), Duration.ZERO, Duration.ofNanos(999_999), Duration.ofSeconds(Long.MAX_VALUE)
        }) {
            pub.setSampleMissDetection(new MissDetectionConfig(new HeartbeatMode.PeriodicHeartbeat(period)));
            assertThrows(ZError.class, () -> session.declareAdvancedPublisher(key, pub));
            pub.setSampleMissDetection(new MissDetectionConfig(new HeartbeatMode.SporadicHeartbeat(period)));
            assertThrows(ZError.class, () -> session.declareAdvancedPublisher(key, pub));
            sub.setRecoveryConfig(new RecoveryConfig(new RecoveryMode.PeriodicQuery(period)));
            assertThrows(ZError.class, () -> session.declareAdvancedSubscriber(key, sub));
        }
    }

    @Test
    public void invalidOptionsFailBeforeUnsignedConversion() throws Exception {
        var pub = new AdvancedPublisherOptions();
        pub.setCacheConfig(new CacheConfig(-1));
        assertThrows(ZError.class, () -> session.declareAdvancedPublisher(key, pub));

        var sub = new AdvancedSubscriberOptions();
        sub.setHistoryConfig(new HistoryConfig(false, -1L));
        assertThrows(ZError.class, () -> session.declareAdvancedSubscriber(key, sub));
        sub.setHistoryConfig(new HistoryConfig(false, null, Double.NaN));
        assertThrows(ZError.class, () -> session.declareAdvancedSubscriber(key, sub));
        sub.setHistoryConfig(null);
        sub.setRecoveryConfig(new RecoveryConfig(null, Duration.ofMillis(-1)));
        assertThrows(ZError.class, () -> session.declareAdvancedSubscriber(key, sub));
        sub.setRecoveryConfig(null);
        sub.setQueryTimeout(Duration.ofSeconds(Long.MAX_VALUE));
        assertThrows(ZError.class, () -> session.declareAdvancedSubscriber(key, sub));
    }

    private static class RecordingHandler<T extends ZenohType> implements Handler<T, BlockingQueue<Optional<T>>> {
        private final BlockingQueue<Optional<T>> events = new LinkedBlockingQueue<>();

        @Override
        public void handle(T value) {
            events.add(Optional.of(value));
        }

        @Override
        public BlockingQueue<Optional<T>> receiver() {
            return events;
        }

        @Override
        public void onClose() {
            events.add(Optional.empty());
        }
    }
}
