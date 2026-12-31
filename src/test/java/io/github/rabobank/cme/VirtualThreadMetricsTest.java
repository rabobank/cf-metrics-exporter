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

import org.junit.jupiter.api.Test;

import javax.management.InstanceNotFoundException;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VirtualThreadMetricsTest {

    private final MBeanServer server = mock(MBeanServer.class);

    @Test
    void reportsSchedulerAttributesAsGauges() throws Exception {
        givenAttribute("PoolSize", 8);
        givenAttribute("MountedVirtualThreadCount", 3);
        givenAttribute("QueuedVirtualThreadCount", 5_000_000_000L);

        List<String> gauges = describe(new VirtualThreadMetrics(server).get());

        assertEquals(List.of("vt_carrier_threads=8 {thread}", "vt_mounted=3 {thread}", "vt_queued=5000000000 {thread}"), gauges);
    }

    @Test
    void skipsUnknownValues() throws Exception {
        givenAttribute("PoolSize", 8);
        givenAttribute("MountedVirtualThreadCount", -1);
        givenAttribute("QueuedVirtualThreadCount", -1L);

        assertEquals(List.of("vt_carrier_threads=8 {thread}"), describe(new VirtualThreadMetrics(server).get()));
    }

    @Test
    void reportsNothingWithoutSchedulerMBean() throws Exception {
        when(server.getAttribute(any(ObjectName.class), any(String.class))).thenThrow(new InstanceNotFoundException("absent"));

        assertEquals(List.of(), describe(new VirtualThreadMetrics(server).get()));
    }

    @Test
    void readsSchedulerOfRunningJvmFromJava24() {
        List<String> names = new VirtualThreadMetrics(ManagementFactory.getPlatformMBeanServer()).get().stream()
                .map(Gauge::name)
                .collect(Collectors.toList());

        List<String> expected = Runtime.version().feature() >= 24
                ? List.of("vt_carrier_threads", "vt_mounted", "vt_queued")
                : List.of();
        assertEquals(expected, names);
    }

    @Test
    void tellsOnceThatJava24IsNeeded() throws Exception {
        when(server.getAttribute(any(ObjectName.class), any(String.class))).thenThrow(new InstanceNotFoundException("absent"));
        VirtualThreadMetrics metrics = new VirtualThreadMetrics(server);

        String output = StandardOut.capture(() -> {
            metrics.get();
            metrics.get();
        });

        assertEquals(1, StandardOut.count(output, "need Java 24 or newer"), output);
        assertEquals(0, StandardOut.count(output, "[WARN]"), output);
    }

    @Test
    void keepsOtherGaugesAndWarnsOnceWhenAttributeReadFails() throws Exception {
        givenAttribute("PoolSize", 8);
        when(server.getAttribute(any(ObjectName.class), eq("MountedVirtualThreadCount"))).thenThrow(new NoClassDefFoundError("gone"));
        givenAttribute("QueuedVirtualThreadCount", 2L);
        VirtualThreadMetrics metrics = new VirtualThreadMetrics(server);

        String output = StandardOut.capture(() -> {
            assertEquals(List.of("vt_carrier_threads=8 {thread}", "vt_queued=2 {thread}"), describe(metrics.get()));
            assertEquals(List.of("vt_carrier_threads=8 {thread}", "vt_queued=2 {thread}"), describe(metrics.get()));
        });

        assertEquals(1, StandardOut.count(output, "Cannot read vt_mounted, it is not sent"), output);
    }

    private void givenAttribute(String attribute, Object value) throws Exception {
        when(server.getAttribute(any(ObjectName.class), eq(attribute))).thenReturn(value);
    }

    private static List<String> describe(List<Gauge> gauges) {
        return gauges.stream()
                .map(gauge -> gauge.name() + "=" + gauge.value() + " " + gauge.unit())
                .collect(Collectors.toList());
    }
}
