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
import io.zenoh.exceptions.ZError;
import io.zenoh.ext.CacheConfig;
import io.zenoh.ext.HeartbeatMode;
import io.zenoh.ext.MissDetectionConfig;
import io.zenoh.keyexpr.KeyExpr;
import io.zenoh.pubsub.AdvancedPublisherOptions;
import io.zenoh.pubsub.PublisherPutOptions;
import picocli.CommandLine;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;

import static io.zenoh.ConfigKt.loadConfig;
import static picocli.CommandLine.Option;

@CommandLine.Command(name = "ZAdvancedPub", mixinStandardHelpOptions = true,
        description = "Publish numbered samples and keep a history for late or disconnected subscribers.")
public class ZAdvancedPub implements Callable<Integer> {
    private final boolean emptyArgs;

    ZAdvancedPub(boolean emptyArgs) {
        this.emptyArgs = emptyArgs;
    }

    @Option(names = {"-k", "--key"}, defaultValue = "demo/example/zenoh-java-advanced", description = "Publication key.")
    private String key;
    @Option(names = {"-v", "--value"}, defaultValue = "Pub from Java!", description = "Value to publish.")
    private String value;
    @Option(names = {"-i", "--history"}, defaultValue = "10", description = "Number of samples to cache.")
    private long history;
    @Option(names = {"-a", "--attach"}, description = "Attachment to send with each sample.")
    private String attachment;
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
        var options = new AdvancedPublisherOptions();
        options.setEncoding(Encoding.ZENOH_STRING);
        options.setCacheConfig(new CacheConfig(history));
        options.setSampleMissDetection(new MissDetectionConfig(
                new HeartbeatMode.PeriodicHeartbeat(Duration.ofMillis(500))));
        options.setPublisherDetection(true);

        try (var session = Zenoh.open(config);
             var publisher = session.declareAdvancedPublisher(KeyExpr.tryFrom(key), options)) {
            publisher.declareBackgroundMatchingListener(status ->
                    System.out.println("Matching subscribers present: " + status.getMatching()));
            var put = new PublisherPutOptions();
            if (attachment != null) {
                put.setAttachment(attachment);
            }
            for (long i = 0; ; i++) {
                String payload = "[" + i + "] " + value;
                publisher.put(payload, put);
                System.out.println("Published " + key + " = " + payload);
                Thread.sleep(1000);
            }
        }
    }

    public static void main(String[] args) {
        System.exit(new CommandLine(new ZAdvancedPub(args.length == 0)).execute(args));
    }
}
