package de.hiergeist.connection.manager;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Reads live PLC connection states through Prometheus' internal instant-query API.
 * No Prometheus credentials or endpoint is exposed to the browser.
 */
@ApplicationScoped
public class PrometheusStatusClient {
    private static final Logger LOG = Logger.getLogger(PrometheusStatusClient.class);
    private static final Set<String> VALID_STATES =
            Set.of("CONNECTING", "CONNECTED", "DISCONNECTED", "DISABLED");

    @Inject ObjectMapper mapper;

    @ConfigProperty(name = "plc.monitoring.prometheus-url")
    String prometheusUrl;

    @ConfigProperty(name = "plc.connections.namespace")
    String namespace;

    @ConfigProperty(name = "plc.monitoring.max-age-seconds")
    int maxAgeSeconds;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    public Map<String, String> latestStates() {
        try {
            // Only a state=1 from a reachable collector with recent scrapes counts.
            // If either series is missing or stale, Prometheus returns no sample.
            String query = buildQuery(namespace, maxAgeSeconds);
            String base = prometheusUrl.endsWith("/")
                    ? prometheusUrl.substring(0, prometheusUrl.length() - 1) : prometheusUrl;
            URI uri = URI.create(base + "/api/v1/query?query="
                    + URLEncoder.encode(query, StandardCharsets.UTF_8));
            var request = HttpRequest.newBuilder(uri)
                    .GET()
                    .timeout(Duration.ofSeconds(4))
                    .build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                LOG.warnf("Prometheus status lookup returned HTTP %d", response.statusCode());
                return Map.of();
            }
            return parseResponse(mapper.readTree(response.body()));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Map.of();
        } catch (IOException | RuntimeException ex) {
            LOG.warnf("Prometheus status lookup unavailable: %s", ex.getClass().getSimpleName());
            return Map.of();
        }
    }

    static String buildQuery(String namespace, int maxAgeSeconds) {
        if (namespace == null || !namespace.matches("[a-z0-9](?:[-a-z0-9]*[a-z0-9])?")) {
            throw new IllegalArgumentException("Invalid Kubernetes namespace");
        }
        if (maxAgeSeconds < 1) {
            throw new IllegalArgumentException("max-age-seconds must be positive");
        }
        String labels = "{namespace=\"" + namespace + "\",plc_connection!=\"\"}";
        String states = "plc_collector_connection_state" + labels;
        String up = "up" + labels;
        String match = " and on(namespace,pod) ";
        return "(" + states + " == 1)"
                + match + "(" + up + " == 1)"
                + match + "(time() - timestamp(" + states + ") < " + maxAgeSeconds + ")"
                + match + "(time() - timestamp(" + up + ") < " + maxAgeSeconds + ")";
    }

    static Map<String, String> parseResponse(JsonNode response) {
        if (!"success".equals(response.path("status").asText())
                || !"vector".equals(response.path("data").path("resultType").asText())
                || !response.path("data").path("result").isArray()) {
            throw new IllegalArgumentException("Unexpected Prometheus query response");
        }
        Map<String, String> states = new HashMap<>();
        for (JsonNode sample : response.path("data").path("result")) {
            String name = sample.path("metric").path("plc_connection").asText("");
            String state = sample.path("metric").path("state").asText("");
            JsonNode value = sample.path("value");
            if (name.isBlank() || !VALID_STATES.contains(state)
                    || !value.isArray() || value.size() != 2
                    || !"1".equals(value.get(1).asText())) {
                continue;
            }
            // In an unexpected duplicate-target scenario, fail closed.
            if (states.containsKey(name)) {
                states.put(name, "UNKNOWN");
            } else {
                states.put(name, state);
            }
        }
        return Map.copyOf(states);
    }
}
