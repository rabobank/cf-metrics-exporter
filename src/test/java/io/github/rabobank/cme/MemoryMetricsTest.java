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

import javax.management.MBeanServer;
import javax.management.ObjectName;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.OptionalLong;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MemoryMetricsTest {

    @Test
    void parsesCommittedOtherMemory() {
        String output = "Total: reserved=5795977KB, committed=525313KB\n"
                + "-                    Thread (reserved=35944KB, committed=2068KB)\n"
                + "-                     Other (reserved=51210KB, committed=51200KB)\n";

        assertEquals(OptionalLong.of(51200L * 1024), MemoryMetrics.parseNativeMemoryOther(output));
    }

    @Test
    void otherMemoryIsZeroWhenCategoryIsAbsent() {
        String output = "Total: reserved=5795977KB, committed=525313KB\n";

        assertEquals(OptionalLong.of(0), MemoryMetrics.parseNativeMemoryOther(output));
    }

    @Test
    void noValueWhenTrackingIsNotEnabled() {
        assertEquals(OptionalLong.empty(), MemoryMetrics.parseNativeMemoryOther("Native memory tracking is not enabled\n"));
    }

    @Test
    void readsDirectMemoryWithoutNativeMemoryTracking() {
        ByteBuffer buffer = ByteBuffer.allocateDirect(10 * 1024 * 1024);

        Gauge direct = new MemoryMetrics(ManagementFactory.getPlatformMBeanServer()).get().get(0);

        assertEquals("direct_memory_used", direct.name());
        assertEquals("By", direct.unit());
        assertTrue(direct.value() >= buffer.capacity());
    }

    @Test
    void directMemoryMaxIsTheConfiguredOptionWhenSet() {
        assertEquals(10_485_760, MemoryMetrics.effectiveDirectMemoryMax(false, 10_485_760, 268_435_456));
    }

    @Test
    void directMemoryMaxIsTheMaxHeapWhenOptionIsNotSet() {
        assertEquals(268_435_456, MemoryMetrics.effectiveDirectMemoryMax(true, 0, 268_435_456));
    }

    @Test
    void directMemoryMaxIsZeroWhenOptionIsExplicitlyZero() {
        assertEquals(0, MemoryMetrics.effectiveDirectMemoryMax(false, 0, 268_435_456));
    }

    @Test
    void reportsDirectMemoryMax() {
        Gauge max = new MemoryMetrics(ManagementFactory.getPlatformMBeanServer()).get().get(1);

        assertEquals("direct_memory_max", max.name());
        assertEquals("By", max.unit());
        // the test JVM does not set MaxDirectMemorySize
        assertEquals(Runtime.getRuntime().maxMemory(), max.value());
    }

    @Test
    void unreadableOtherCategoryIsAnError() {
        String output = "Total: reserved=1KB, committed=1KB\n- Other (committed=1MB)\n";

        assertThrows(IllegalStateException.class, () -> MemoryMetrics.parseNativeMemoryOther(output));
    }

    @Test
    void tellsOnceThatNativeMemoryTrackingIsOff() throws Exception {
        MemoryMetrics metrics = new MemoryMetrics(serverReturning("Native memory tracking is not enabled\n"));

        String output = StandardOut.capture(() -> {
            metrics.get();
            metrics.get();
        });

        assertEquals(1, StandardOut.count(output, "-XX:NativeMemoryTracking=summary"), output);
    }

    @Test
    void keepsOtherGaugesAndWarnsOnceWhenNativeMemoryReadFails() throws Exception {
        MBeanServer server = mock(MBeanServer.class);
        when(server.invoke(any(ObjectName.class), anyString(), any(), any())).thenThrow(new NoClassDefFoundError("gone"));
        MemoryMetrics metrics = new MemoryMetrics(server);

        String output = StandardOut.capture(() -> {
            assertEquals(List.of("direct_memory_used", "direct_memory_max"), names(metrics.get()));
            assertEquals(List.of("direct_memory_used", "direct_memory_max"), names(metrics.get()));
        });

        assertEquals(1, StandardOut.count(output, "[WARN]"), output);
        assertEquals(1, StandardOut.count(output, "Cannot read native_memory_other, it is not sent"), output);
    }

    private static MBeanServer serverReturning(String summary) throws Exception {
        MBeanServer server = mock(MBeanServer.class);
        when(server.invoke(any(ObjectName.class), anyString(), any(), any())).thenReturn(summary);
        return server;
    }

    private static List<String> names(List<Gauge> gauges) {
        return gauges.stream().map(Gauge::name).collect(Collectors.toList());
    }
}
