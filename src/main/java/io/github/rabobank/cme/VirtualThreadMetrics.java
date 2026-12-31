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

import javax.management.InstanceNotFoundException;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Reads the virtual thread scheduler MBean of Java 24 and newer. It is accessed by name, so this compiles for Java 11.
 */
public class VirtualThreadMetrics implements Supplier<List<Gauge>> {

    private static final Logger log = Logger.getLogger(VirtualThreadMetrics.class);

    private static final String SCHEDULER = "jdk.management:type=VirtualThreadScheduler";
    private static final String THREADS = "{thread}";

    private final MBeanServer server;
    private final Set<String> warnedMetrics = new HashSet<>();
    private boolean toldSchedulerIsAbsent;

    public VirtualThreadMetrics(MBeanServer server) {
        this.server = server;
    }

    @Override
    public List<Gauge> get() {
        List<Gauge> gauges = new ArrayList<>();
        addGauge(gauges, "vt_carrier_threads", "PoolSize");
        addGauge(gauges, "vt_mounted", "MountedVirtualThreadCount");
        addGauge(gauges, "vt_queued", "QueuedVirtualThreadCount");
        return gauges;
    }

    private void tellSchedulerIsAbsent() {
        if (!toldSchedulerIsAbsent) {
            toldSchedulerIsAbsent = true;
            log.info("Virtual thread metrics are not sent: they need Java 24 or newer, this is Java %d.", Runtime.version().feature());
        }
    }

    private void addGauge(List<Gauge> gauges, String name, String attribute) {
        try {
            long value = ((Number) server.getAttribute(new ObjectName(SCHEDULER), attribute)).longValue();
            // -1 means the value is not available
            if (value >= 0) {
                gauges.add(new Gauge(name, value, THREADS));
            }
        } catch (InstanceNotFoundException e) {
            tellSchedulerIsAbsent();
        } catch (Exception | LinkageError e) {
            if (warnedMetrics.add(name)) {
                log.warn("Cannot read %s, it is not sent. Further failures are logged with debug only. Error: %s", name, e);
            } else {
                log.debug("Cannot read %s: %s", name, e);
            }
        }
    }
}
