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
package io.github.rabobank.cme.otlp;

import io.github.rabobank.cme.Gauge;
import io.github.rabobank.cme.Logger;
import io.github.rabobank.cme.MetricEmitter;
import io.github.rabobank.cme.domain.ApplicationInfo;
import io.github.rabobank.cme.util.HttpUtil;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

/**
 * OTLP HTTP JSON exporter for RPS metric and gauges.
 * Sends Gauge datapoint with resource attributes from Cloud Foundry.
 */
public class OtlpRpsExporter implements MetricEmitter {

    private static final Logger log = Logger.getLogger(OtlpRpsExporter.class);

    private final URI otlpMetricsUri; // e.g. http://host:4318/v1/metrics
    private final ApplicationInfo app;
    private final String environmentTagKey;
    private final String environmentTagValue;

    private final HttpClient httpClient;

    public OtlpRpsExporter(URI otlpMetricsUri, ApplicationInfo app, String environmentVarName) {
        this.otlpMetricsUri = otlpMetricsUri;
        this.app = app;
        this.environmentTagKey = environmentVarName;
        this.environmentTagValue = environmentVarName == null ? null : System.getenv(environmentVarName);
        this.httpClient = HttpClient.newHttpClient(); // no basic auth or mTLS supported as of now
    }

    @Override
    public void emitMetric(String metricName, int currentRps) {
        log.debug("Sending RPS: %d", currentRps);
        send(List.of(new Gauge(metricName, currentRps, "1/s")));
    }

    @Override
    public boolean supportsGauges() {
        return true;
    }

    @Override
    public void emitGauges(List<Gauge> gauges) {
        send(gauges);
    }

    // one request for all metrics: every request blocks the scheduler thread
    private void send(List<Gauge> gauges) {
        try {
            String body = buildOtlpJson(gauges, calculateCurrentTimeNanos());
            HttpRequest.BodyPublisher publisher = HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(otlpMetricsUri)
                    .timeout(HttpUtil.HTTP_REQUEST_TIMEOUT)
                    .header("Content-Type", "application/json")
                    .POST(publisher)
                    .build();

            HttpUtil.sendRequest(httpClient, request);

        } catch (Exception t) {
            log.error("Failed to send OTLP metrics", t);
        }
    }

    @Override
    public String name() {
        return "OtlpRpsExporter";
    }

    private static long calculateCurrentTimeNanos() {
        Instant now = Instant.now();
        return now.getEpochSecond() * 1_000_000_000 + now.getNano();
    }

    private String buildOtlpJson(List<Gauge> gauges, long timeUnixNano) {
        StringBuilder resourceAttrs = new StringBuilder();
        // application, space, org, instance number
        appendAttr(resourceAttrs, "cf_application_name", app.getApplicationName());
        appendAttr(resourceAttrs, "cf_space_name", app.getSpaceName());
        appendAttr(resourceAttrs, "cf_organization_name", app.getOrganizationName());
        appendAttr(resourceAttrs, "cf_instance_index", String.valueOf(app.getIndex()));
        if (environmentTagKey != null && environmentTagValue != null) {
            appendAttr(resourceAttrs, "environment", environmentTagValue);
        }
        // Remove trailing comma if present
        String attrsJson = resourceAttrs.length() > 0 ? resourceAttrs.substring(0, resourceAttrs.length() - 1) : "";

        String metricsJson = gauges.stream()
                .map(gauge -> buildMetricJson(gauge, timeUnixNano))
                .collect(Collectors.joining(",\n"));

        // Build minimal OTLP JSON (metrics/v1) with a Gauge datapoint per metric
        return "{\n" +
            "  \"resourceMetrics\": [ {\n" +
            "    \"resource\": { \"attributes\": [" + attrsJson + "] },\n" +
            "    \"scopeMetrics\": [ {\n" +
            "      \"metrics\": [\n" +
            metricsJson + "\n" +
            "      ]\n" +
            "    } ]\n" +
            "  } ]\n" +
            "}";
    }

    private static String buildMetricJson(Gauge gauge, long timeUnixNano) {
        return "      {\n" +
            "        \"name\": \"" + gauge.name() + "\",\n" +
            "        \"unit\": \"" + gauge.unit() + "\",\n" +
            "        \"gauge\": { \"dataPoints\": [ {\n" +
            "          \"asDouble\": " + gauge.value() + ",\n" +
            "          \"timeUnixNano\": " + timeUnixNano + "\n" +
            "        } ] }\n" +
            "      }";
    }

    private static void appendAttr(StringBuilder sb, String key, String value) {
        if (value == null) {
            return;
        }
        sb.append("{\"key\":\"").append(escape(key)).append("\",\"value\":{\"stringValue\":\"")
          .append(escape(value)).append("\"}},");
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

}
