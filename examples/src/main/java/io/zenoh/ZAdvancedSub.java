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
import io.zenoh.keyexpr.KeyExpr;
import io.zenoh.liveliness.LivelinessSubscriberOptions;
import io.zenoh.pubsub.AdvancedSubscriberOptions;
import picocli.CommandLine;

import java.util.List;
import java.util.concurrent.Callable;

import static io.zenoh.ConfigKt.loadConfig;
import static picocli.CommandLine.Option;

@CommandLine.Command(name = "ZAdvancedSub", mixinStandardHelpOptions = true,
        description = "Read cached and live samples, recover missing samples and report gaps.")
public class ZAdvancedSub implements Callable<Integer> {
    private final boolean emptyArgs;

    ZAdvancedSub(boolean emptyArgs) {
        this.emptyArgs = emptyArgs;
    }

    @Option(names = {"-k", "--key"}, defaultValue = "demo/example/**", description = "Key expression to subscribe to.")
    private String key;
    @Option(names = {"-c", "--config"}, description = "Configuration file.")
    private String configFile;
    @Option(names = {"-e", "--connect"}, split = ",", description = "Endpoints to connect to.")
    private List<String> connect;
    @Option(names = {"-l", "--listen"}, split = ",", description = "Endpoints to listen on.")
    private List<String> listen;
    @Option(names = {"-m", "--mode"}, defaultValue = "peer", description = "Session mode (peer, client, router).")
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

        try (var session = Zenoh.open(config);
             var subscriber = session.declareAdvancedSubscriber(KeyExpr.tryFrom(key), options)) {
            subscriber.declareBackgroundSampleMissListener(miss ->
                    System.out.println("Missed " + miss.getNb() + " samples from " + miss.getSource()));
            var discovery = new LivelinessSubscriberOptions(true);
            subscriber.declareBackgroundDetectPublishersSubscriber(event ->
                    System.out.println("Publisher " + event.getKind() + " " + event.getKeyExpr()), discovery);

            while (true) {
                var received = subscriber.getReceiver().take();
                if (received.isEmpty()) {
                    return 0;
                }
                var sample = received.get();
                String attachment = sample.getAttachment() == null ? "" : " (" + sample.getAttachment() + ")";
                System.out.println(sample.getKind() + " " + sample.getKeyExpr() + " = " + sample.getPayload() + attachment);
            }
        }
    }

    public static void main(String[] args) {
        System.exit(new CommandLine(new ZAdvancedSub(args.length == 0)).execute(args));
    }
}
