/*
 * Copyright (C) 2026 Peter Paul Bakker - Rabobank
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.github.rabobank.cme;

import io.github.rabobank.cme.rps.RequestsPerSecond;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

public class MetricsProcessor {

    private static final Logger log = Logger.getLogger(MetricsProcessor.class);

    private final RequestsPerSecond rps;
    private final List<MetricEmitter> metricEmitters;
    private final Supplier<List<Gauge>> gauges;

    public MetricsProcessor(RequestsPerSecond requestsPerSecond, List<MetricEmitter> metricEmitters) {
        this(requestsPerSecond, metricEmitters, List::of);
    }

    public MetricsProcessor(RequestsPerSecond requestsPerSecond, List<MetricEmitter> metricEmitters, Supplier<List<Gauge>> gauges) {
        this.rps = requestsPerSecond;
        this.metricEmitters = List.copyOf(metricEmitters);
        this.gauges = gauges;
    }

    public void tick() {
        emitThroughput();
        emitGauges();
    }

    private void emitThroughput() {
        try {
            int currentRps = rps.rps();

            if (currentRps < 0) {
                log.debug("RPS not available, skip send.");
                return;
            }

            if (log.isDebugEnabled()) {
                log.debug("Sending RPS: " + currentRps);
            }

            emitToAll(emitter -> emitter.emitMetric(CfMetricsAgent.CUSTOM_THROUGHPUT_METRIC_NAME, currentRps));
        } catch (Exception e) {
            log.error("Error while processing metrics", e);
        }
    }

    private void emitGauges() {
        try {
            List<Gauge> currentGauges = gauges.get();
            if (!currentGauges.isEmpty()) {
                emitToAll(emitter -> emitter.emitGauges(currentGauges));
            }
        } catch (Exception | LinkageError e) {
            // an escaping error would silently stop the scheduler, and with it the throughput metric
            log.error("Error while processing gauges", e);
        }
    }

    private void emitToAll(Consumer<MetricEmitter> emit) {
        for (MetricEmitter emitter : metricEmitters) {
            try {
                emit.accept(emitter);
            } catch (Exception e) {
                log.error("Error while emitting metric to " + emitter.name(), e);
            }
        }
    }

}
