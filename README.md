# cf-metrics-exporter

A JVM agent to send custom metrics to the cloud foundry custom metrics endpoint.

This also counts the container-to-container traffic and can be used for autoscaling.

The purpose of this agent:
* parse autoscaler endpoint info from VCAP_SERVICES
* collect RPS (Requests Per Second) from the application
* send RPS to Cloud Foundry custom metrics endpoint 

Sends custom metric with name `custom_throughput` and unit: `rps`.
(Cloud Foundry auto scaler has a `throughput` metric.)

The RPS is calculated as an **average** over the configured interval (default 10 seconds).
So the longer the interval, the fewer peaks in RPS over time are reported.

### Spring Boot RPS

Transforms these classes on SpringBoot API to count request/reply:

* org.springframework.web.servlet.DispatcherServlet#doService
* org.springframework.web.reactive.DispatcherHandler#handle

No need to enable Tomcat MBeans via application settings

Works for all Spring Boot servers:
* Netty (WebFlux/Reactor)
* Tomcat (also with virtual threads)
* Undertow

Use `rpsType=spring-request` to enable this feature (default).

### Tomcat RPS

For Tomcat use the JMX MBean and Attribute:
* `Tomcat:type=GlobalRequestProcessor,name="http-nio-8080"` (or similar, depending on your Tomcat configuration)
* `Attribute: requestCount`

Needs explicit application setting: `server.tomcat.mbeanregistry.enabled=true`

Use `rpsType=tomcat-mbean` to enable this feature.

### Random RPS

This is a random RPS generator, useful for testing purposes. It generates a random number of requests per second.

Use `rpsType=random` to enable this feature.

## Metric Emitters

There are three emitters:
* `CustomMetricsSender`: Sends metrics to the cloud foundry custom metrics endpoint.
* `OtlpRpsExporter`: Sends metrics to an OTLP endpoint.
* `LogEmitter`: Logs metrics to the console.

The `CustomMetricsSender` and `OtlpRpsExporter` are enabled based on the presence of the auto-scaler endpoint and the otlp endpoint 
as defined in the standard environment variables `VCAP_SERVICES` and `MANAGEMENT_OTLP_METRICS_EXPORT_URL`.

The `LogEmitter` is enabled based on the presence of the `enableLogEmitter` setting.

## Agent usage

Copy the jar to the CF container and activate it via the `-javaagent` option.

In the `manifest.yml` file, add the following:

    -javaagent:/path/to/cf-metrics-exporter-<version>.jar

with settings:

    -javaagent:/path/to/cf-metrics-exporter-<version>.jar=debug,rpsType=random,intervalSeconds=5

## Agent Settings

The following settings are available:
- `debug`: Enable debug logging. To enable just add `--debug` without value.
- `trace`: Enable trace logging. To enable just add `--trace` without value.
- `rpsType`: Type of RPS to use. Options are `spring-request` (default), `random`, `tomcat-mbean`.
- `intervalSeconds`: Interval in seconds for sending metrics. Default is 10 seconds. Note: the average RPS is calculated for every interval.
- `metricsEndpoint`: The endpoint to send metrics to. Not used currently, will pick it up from `VCAP_SERVICES`.
- `environmentVarName`: The name of the environment variable to use to extract the value for the environment (e.g `CF_ENVIRONMENT` where for example `CF_ENVIROMENT=test` in the env settings). 
- `enableLogEmitter`: Enable logging of emitted metrics. Default is false. To enable just add `--enableLogEmitter` without value.
- `disableAgent`: Disable the agent completely. Default is false. To disable just add `--disableAgent` without value.
- `enableRequestMetrics`: Also emit request metrics, see [Request metrics](#request-metrics). Default is false.
- `enableMemoryMetrics`: Also emit memory metrics, see [Memory metrics](#memory-metrics). Default is false.
- `enableVirtualThreadMetrics`: Also emit virtual thread metrics, see [Virtual thread metrics](#virtual-thread-metrics). Default is false.

Run with debug enabled to see stacktraces of exceptions.

## Memory metrics

With `enableMemoryMetrics` these metrics are sent to the OTLP endpoint and the log emitter, not to the auto-scaler. Values are in bytes.

- `direct_memory_used`: the JMX `direct` buffer pool. It does not include all off-heap memory: it can miss memory allocated by Netty (with `Unsafe` enabled, or Netty 4.2 on Java 25) and by `Arena` on newer Java versions.
- `direct_memory_max`: the limit of the JDK for direct memory: `-XX:MaxDirectMemorySize`, or the max heap size when that is not set.
- `native_memory_other`: the committed `Other` category of Native Memory Tracking, which does include that memory. Only sent when the application runs with `-XX:NativeMemoryTracking=summary`, for example via `JAVA_OPTS`. Native Memory Tracking adds some overhead.

Do not add `direct_memory_used` and `native_memory_other` up: they overlap.

To tune direct memory, change `-XX:MaxDirectMemorySize` and leave `io.netty.maxDirectMemory` unset. Values are sampled once per interval, so leave headroom for short peaks.

When Netty counts its own memory (the cases where `direct_memory_used` misses it), it applies the same limit separately, so off-heap use can reach twice the limit. Use `native_memory_other` there. See the [Netty documentation](https://github.com/netty/netty/wiki/Java-24-and-sun.misc.Unsafe).

## Virtual thread metrics

With `enableVirtualThreadMetrics` these metrics of the virtual thread scheduler are sent to the OTLP endpoint and the log emitter, not to the auto-scaler. They need Java 24 or newer, on older versions nothing is sent.

- `vt_carrier_threads`: the number of carrier threads.
- `vt_mounted`: an estimate of the virtual threads running on a carrier thread.
- `vt_queued`: an estimate of the virtual threads waiting for a carrier thread. A value that stays high means the carrier threads cannot keep up.

A virtual thread that waits, for example for I/O, and has left its carrier thread is in neither of the last two.

## Request metrics

With `enableRequestMetrics` this metric is sent to the OTLP endpoint and the log emitter, not to the auto-scaler. It needs `rpsType=spring-request`, the default.

- `requests_in_flight`: the requests that Spring MVC is handling at the moment of sampling. It is only sent after the first request has been counted. WebFlux requests are not counted. Asynchronous MVC requests count only until the controller method returns, and are counted again during their dispatch. A forward or include counts as an extra request.

## Env variables

The following environment variables are used from within the cloud foundry container:
- `VCAP_APPLICATION`
- `VCAP_SERVICES`
- `CF_INSTANCE_INDEX`

The `VCAP_SERVICES` should contain the custom metrics endpoint and basic auth credentials or mTLS endpoint.

There is a `src/test/resources/test.env` file that can be used to set these variables for local testing.
The `src/test/resources/test-missing-basic-auth.env` can be used to test with mTLS instead of basic auth.

Use via `source src/test/resources/test.env` in your terminal or add as env file in the IDE runner.

# Open Telemetry

The agent will send the RPS metric to an Open Telemetry endpoint if the `OTEL_EXPORTER_OTLP_ENDPOINT` environment variable is set.
It currently only supports the http protocol and no authentication. The metric name is `custom_throughput`. The unit is `1/s`.
The attributes are:    
- `cf_application_name`
- `cf_space_name`
- `cf_organization_name`
- `cf_instance_index`
- `environment`

- The `environment` is the value of the system environment as given by the `environmentVarName` variable.

## Build

To build the project, use the following command:

```shell
./mvnw clean package
```

The agent jar will be created in the `target` directory: `target/cf-metrics-exporter-LOCAL-SNAPSHOT.jar`

## Test metrics endpoint

A WireMock server is included to test the agent. It can be used with basic-auth (port 58080) and mTLS (port 58443).

The certificates for mTLS are generated with the `mtls-certs/mtls-certificate-setup.sh` script.
This script is executed in the compile step of the Maven build.
The certs are in `target/generated-certs`.

Beware: PKCS#1 and PKCS#8 PEM formats are both encountered in practice. This project implements
a minimal pure‑Java parser for unencrypted PKCS#1 (those that start with "BEGIN RSA PRIVATE KEY") keys
and uses standard JCA APIs for PKCS#8 ("BEGIN PRIVATE KEY") keys. No external crypto providers are required.



