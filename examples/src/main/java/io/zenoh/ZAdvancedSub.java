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

import io.zenoh.exceptions.ZError;
import io.zenoh.ext.HistoryConfig;
import io.zenoh.ext.RecoveryConfig;
import io.zenoh.ext.RecoveryMode;
import io.zenoh.handlers.Handler;
import io.zenoh.keyexpr.KeyExpr;
import io.zenoh.liveliness.LivelinessSubscriberOptions;
import io.zenoh.pubsub.AdvancedSubscriber;
import io.zenoh.pubsub.AdvancedSubscriberOptions;
import io.zenoh.sample.Sample;
import picocli.CommandLine;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;

import static io.zenoh.ConfigKt.loadConfig;
import static picocli.CommandLine.Option;

@CommandLine.Command(name = "ZAdvancedSub", mixinStandardHelpOptions = true,
        description = "Zenoh Advanced Subscriber example")
public class ZAdvancedSub implements Callable<Integer> {
    private enum Receiver { QUEUE, CALLBACK, HANDLER }

    private final boolean emptyArgs;

    ZAdvancedSub(boolean emptyArgs) {
        this.emptyArgs = emptyArgs;
    }

    @Option(names = {"-k", "--key"}, defaultValue = "demo/example/**",
            description = "The key expression to subscribe to [default: ${DEFAULT-VALUE}].")
    private String key;
    @Option(names = "--detect-publishers", description = "Report existing publishers, arrivals and departures.")
    private boolean detectPublishers;
    @Option(names = "--receiver", defaultValue = "queue",
            description = "Receive samples via queue, callback or handler [default: ${DEFAULT-VALUE}].")
    private Receiver receiver;
    @Option(names = {"-c", "--config"}, description = "Configuration file.")
    private String configFile;
    @Option(names = {"-e", "--connect"}, split = ",", description = "Endpoints to connect to.")
    private List<String> connect;
    @Option(names = {"-l", "--listen"}, split = ",", description = "Endpoints to listen on.")
    private List<String> listen;
    @Option(names = {"-m", "--mode"}, defaultValue = "peer",
            description = "Session mode (peer, client, router) [default: ${DEFAULT-VALUE}].")
    private String mode;
    @Option(names = "--no-multicast-scouting", description = "Disable multicast scouting.")
    private boolean noMulticastScouting;

    @Override
    public Integer call() throws ZError, InterruptedException {
        Zenoh.initLogFromEnvOr("error");
        var config = loadConfig(emptyArgs, configFile, connect, listen, noMulticastScouting, mode);
        var options = new AdvancedSubscriberOptions();
        options.setHistoryConfig(new HistoryConfig(true));
        options.setRecoveryConfig(new RecoveryConfig(new RecoveryMode.Heartbeat()));
        options.setSubscriberDetection(true);

        System.out.println("Opening session...");
        try (var session = Zenoh.open(config); var keyExpr = KeyExpr.tryFrom(key)) {
            System.out.println("Declaring AdvancedSubscriber on '" + keyExpr + "'...");
            switch (receiver) {
                case QUEUE:
                    try (var subscriber = session.declareAdvancedSubscriber(keyExpr, options)) {
                        addListeners(subscriber);
                        var samples = subscriber.getReceiver();
                        while (true) {
                            var received = samples.take();
                            if (received.isEmpty()) {
                                break;
                            }
                            handleSample(received.get());
                        }
                    }
                    break;
                case CALLBACK:
                    try (var subscriber = session.declareAdvancedSubscriber(keyExpr, ZAdvancedSub::handleSample, options)) {
                        addListeners(subscriber);
                        // Keep the session open while Zenoh invokes the callback.
                        new CountDownLatch(1).await();
                    }
                    break;
                case HANDLER:
                    try (var subscriber = session.declareAdvancedSubscriber(keyExpr, new SampleHandler(), options)) {
                        addListeners(subscriber);
                        subscriber.getReceiver().await();
                    }
                    break;
            }
        }
        return 0;
    }

    private void addListeners(AdvancedSubscriber subscriber) throws ZError {
        subscriber.declareBackgroundSampleMissListener(miss ->
                System.out.println(">> [Subscriber] Missed " + miss.getNb() + " samples from "
                        + miss.getSource().getZid() + " !!!"));
        if (detectPublishers) {
            subscriber.declareBackgroundDetectPublishersSubscriber(event ->
                    System.out.println("Publisher " + event.getKind() + " " + event.getKeyExpr()),
                    new LivelinessSubscriberOptions(true));
        }
        System.out.println("Press CTRL-C to quit...");
    }

    private static void handleSample(Sample sample) {
        String attachment = sample.getAttachment() != null ? ", with attachment: " + sample.getAttachment() : "";
        System.out.println(">> [Subscriber] Received " + sample.getKind() +
                " ('" + sample.getKeyExpr() + "': '" + sample.getPayload() + "'" + attachment + ")");
    }

    private static class SampleHandler implements Handler<Sample, CountDownLatch> {
        private final CountDownLatch closed = new CountDownLatch(1);

        @Override
        public void handle(Sample sample) {
            handleSample(sample);
        }

        @Override
        public CountDownLatch receiver() {
            return closed;
        }

        @Override
        public void onClose() {
            closed.countDown();
        }
    }

    public static void main(String[] args) {
        System.exit(new CommandLine(new ZAdvancedSub(args.length == 0))
                .setCaseInsensitiveEnumValuesAllowed(true).execute(args));
    }
}
