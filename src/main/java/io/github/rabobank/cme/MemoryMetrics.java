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
import javax.management.ObjectName;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MemoryMetrics implements Supplier<List<Gauge>> {

    private static final Logger log = Logger.getLogger(MemoryMetrics.class);

    private static final String BYTES = "By";
    private static final Pattern OTHER_COMMITTED = Pattern.compile("Other \\(reserved=\\d+KB, committed=(\\d+)KB");

    @Override
    public List<Gauge> get() {
        List<Gauge> gauges = new ArrayList<>();
        for (BufferPoolMXBean pool : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
            if ("direct".equals(pool.getName())) {
                gauges.add(new Gauge("direct_memory_used", pool.getMemoryUsed(), BYTES));
            }
        }
        readDirectMemoryMax().ifPresent(bytes -> gauges.add(new Gauge("direct_memory_max", bytes, BYTES)));
        readNativeMemoryOther().ifPresent(bytes -> gauges.add(new Gauge("native_memory_other", bytes, BYTES)));
        return gauges;
    }

    private OptionalLong readDirectMemoryMax() {
        try {
            VMOption option = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class)
                    .getVMOption("MaxDirectMemorySize");
            boolean isDefault = option.getOrigin() == VMOption.Origin.DEFAULT;
            return OptionalLong.of(effectiveDirectMemoryMax(isDefault, Long.parseLong(option.getValue()), Runtime.getRuntime().maxMemory()));
        } catch (RuntimeException e) {
            log.debug("Cannot read the direct memory limit: %s", e);
            return OptionalLong.empty();
        }
    }

    static long effectiveDirectMemoryMax(boolean isDefault, long configured, long maxHeap) {
        // the JDK uses the max heap size as limit when MaxDirectMemorySize is not set, an explicit 0 really is 0
        return isDefault ? maxHeap : configured;
    }

    private OptionalLong readNativeMemoryOther() {
        try {
            Object summary = ManagementFactory.getPlatformMBeanServer().invoke(
                    new ObjectName("com.sun.management:type=DiagnosticCommand"),
                    "vmNativeMemory",
                    new Object[]{new String[]{"summary", "scale=KB"}},
                    new String[]{String[].class.getName()});
            return parseNativeMemoryOther(String.valueOf(summary));
        } catch (JMException | RuntimeException e) {
            log.debug("Cannot read native memory tracking summary: %s", e);
            return OptionalLong.empty();
        }
    }

    static OptionalLong parseNativeMemoryOther(String summary) {
        // without -XX:NativeMemoryTracking there is no summary at all
        if (!summary.contains("Total:")) {
            return OptionalLong.empty();
        }
        Matcher matcher = OTHER_COMMITTED.matcher(summary);
        // the JVM omits categories without allocations
        return OptionalLong.of(matcher.find() ? Long.parseLong(matcher.group(1)) * 1024 : 0);
    }
}
