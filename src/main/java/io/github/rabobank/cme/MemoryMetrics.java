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

import com.sun.management.HotSpotDiagnosticMXBean;
import com.sun.management.VMOption;

import javax.management.JMException;
import javax.management.MBeanServer;
import javax.management.ObjectName;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MemoryMetrics implements Supplier<List<Gauge>> {

    private static final Logger log = Logger.getLogger(MemoryMetrics.class);

    private static final String BYTES = "By";
    private static final Pattern OTHER_COMMITTED = Pattern.compile("Other \\(reserved=\\d+KB, committed=(\\d+)KB");

    private final MBeanServer server;
    private final Set<String> warnedMetrics = new HashSet<>();
    private boolean toldTrackingIsOff;

    public MemoryMetrics(MBeanServer server) {
        this.server = server;
    }

    @Override
    public List<Gauge> get() {
        List<Gauge> gauges = new ArrayList<>();
        addGauge(gauges, "direct_memory_used", this::readDirectMemoryUsed);
        addGauge(gauges, "direct_memory_max", this::readDirectMemoryMax);
        addGauge(gauges, "native_memory_other", this::readNativeMemoryOther);
        return gauges;
    }

    // one failing metric, for example because of a missing JDK module, must not stop the others
    private void addGauge(List<Gauge> gauges, String name, Callable<OptionalLong> reader) {
        try {
            reader.call().ifPresent(bytes -> gauges.add(new Gauge(name, bytes, BYTES)));
        } catch (Exception | LinkageError e) {
            if (warnedMetrics.add(name)) {
                log.warn("Cannot read %s, it is not sent. Further failures are logged with debug only. Error: %s", name, e);
            } else {
                log.debug("Cannot read %s: %s", name, e);
            }
        }
    }

    private OptionalLong readDirectMemoryUsed() {
        return ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
                .filter(pool -> "direct".equals(pool.getName()))
                .mapToLong(BufferPoolMXBean::getMemoryUsed)
                .findFirst();
    }

    private OptionalLong readDirectMemoryMax() {
        VMOption option = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class)
                .getVMOption("MaxDirectMemorySize");
        boolean isDefault = option.getOrigin() == VMOption.Origin.DEFAULT;
        return OptionalLong.of(effectiveDirectMemoryMax(isDefault, Long.parseLong(option.getValue()), Runtime.getRuntime().maxMemory()));
    }

    static long effectiveDirectMemoryMax(boolean isDefault, long configured, long maxHeap) {
        // the JDK uses the max heap size as limit when MaxDirectMemorySize is not set, an explicit 0 really is 0
        return isDefault ? maxHeap : configured;
    }

    private OptionalLong readNativeMemoryOther() throws JMException {
        Object summary = server.invoke(
                new ObjectName("com.sun.management:type=DiagnosticCommand"),
                "vmNativeMemory",
                new Object[]{new String[]{"summary", "scale=KB"}},
                new String[]{String[].class.getName()});
        OptionalLong other = parseNativeMemoryOther(String.valueOf(summary));
        if (other.isEmpty() && !toldTrackingIsOff) {
            toldTrackingIsOff = true;
            log.info("native_memory_other is not sent: start the application with -XX:NativeMemoryTracking=summary to get it.");
        }
        return other;
    }

    static OptionalLong parseNativeMemoryOther(String summary) {
        // without -XX:NativeMemoryTracking there is no summary at all
        if (!summary.contains("Total:")) {
            return OptionalLong.empty();
        }
        Matcher matcher = OTHER_COMMITTED.matcher(summary);
        if (matcher.find()) {
            return OptionalLong.of(Long.parseLong(matcher.group(1)) * 1024);
        }
        if (summary.contains("Other (")) {
            throw new IllegalStateException("Unexpected format of the Other category in the native memory summary");
        }
        // the JVM omits categories without allocations
        return OptionalLong.of(0);
    }
}
