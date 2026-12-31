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

import java.util.List;

public interface MetricEmitter {
    void emitMetric(String metricName, int metricValue);
    String name();

    /**
     * Emitters that only support throughput, like the auto-scaler, ignore gauges.
     */
    default void emitGauges(List<Gauge> gauges) {
        // ignored by emitters that do not support gauges
    }

    default boolean supportsGauges() {
        return false;
    }
}
