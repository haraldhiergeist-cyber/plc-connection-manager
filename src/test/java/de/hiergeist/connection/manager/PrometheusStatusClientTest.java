package de.hiergeist.connection.manager;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PrometheusStatusClientTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ConnectionDto connection(String name, boolean active) {
        return new ConnectionDto(name, "1", active, "source", "s7://host", "1s", "5s",
                "http://vector/", List.of());
    }

    @Test
    void exposesNoUnverifiedConnectedState() {
        assertEquals("UNKNOWN", ConnectionRuntimeStatus.from(
                connection("plc1", true), Map.of()).state());
        assertEquals("DISABLED", ConnectionRuntimeStatus.from(
                connection("plc1", false), Map.of("plc1", "CONNECTED")).state());
        assertEquals("CONNECTED", ConnectionRuntimeStatus.from(
                connection("plc1", true), Map.of("plc1", "CONNECTED")).state());
        assertEquals("DISCONNECTED", ConnectionRuntimeStatus.from(
                connection("plc1", true), Map.of("plc1", "DISCONNECTED")).state());
    }

    @Test
    void queryRequiresUpAndFreshState() {
        String query = PrometheusStatusClient.buildQuery("industrial-quarkus", 90);
        assertTrue(query.contains("plc_collector_connection_state{namespace=\"industrial-quarkus\",plc_connection!=\"\"} == 1"));
        assertTrue(query.contains("up{namespace=\"industrial-quarkus\",plc_connection!=\"\"} == 1"));
        assertTrue(query.contains("timestamp(plc_collector_connection_state"));
        assertTrue(query.contains("timestamp(up"));
        assertTrue(query.contains("on(namespace,pod)"));
        assertThrows(IllegalArgumentException.class,
                () -> PrometheusStatusClient.buildQuery("bad\"namespace", 90));
        assertThrows(IllegalArgumentException.class,
                () -> PrometheusStatusClient.buildQuery("industrial-quarkus", 0));
    }

    @Test
    void parsesLiveStatesAndHandlesDuplicatePodsSafely() throws Exception {
        var response = MAPPER.readTree("""
          {"status":"success","data":{"resultType":"vector","result":[
            {"metric":{"plc_connection":"plc1","state":"DISCONNECTED"},"value":[1780000000,"1"]},
            {"metric":{"plc_connection":"plc2","state":"CONNECTED"},"value":[1780000000,"1"]},
            {"metric":{"plc_connection":"plc3","state":"CONNECTED"},"value":[1780000000,"0"]},
            {"metric":{"plc_connection":"plc4","state":"OTHER"},"value":[1780000000,"1"]}
          ]}}
          """);
        assertEquals(Map.of("plc1", "DISCONNECTED", "plc2", "CONNECTED"),
                PrometheusStatusClient.parseResponse(response));

        var duplicate = MAPPER.readTree("""
          {"status":"success","data":{"resultType":"vector","result":[
            {"metric":{"plc_connection":"plc1","state":"CONNECTED"},"value":[1,"1"]},
            {"metric":{"plc_connection":"plc1","state":"DISCONNECTED"},"value":[1,"1"]}
          ]}}
          """);
        assertEquals("UNKNOWN", PrometheusStatusClient.parseResponse(duplicate).get("plc1"));
        assertThrows(IllegalArgumentException.class,
                () -> PrometheusStatusClient.parseResponse(MAPPER.readTree("""
                    {"status":"error","data":{"resultType":"vector","result":[]}}
                    """)));
    }
}
