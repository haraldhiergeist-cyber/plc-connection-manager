package de.hiergeist.connection.manager;

import java.util.Map;

/** UI-oriented status. Missing metrics are UNKNOWN, never CONNECTED. */
public record ConnectionRuntimeStatus(String name, String state) {
    static ConnectionRuntimeStatus from(ConnectionDto connection, Map<String, String> observed) {
        // An explicitly disabled connection is not a monitoring failure.
        if (Boolean.FALSE.equals(connection.active())) {
            return new ConnectionRuntimeStatus(connection.name(), "DISABLED");
        }
        return new ConnectionRuntimeStatus(
                connection.name(), observed.getOrDefault(connection.name(), "UNKNOWN"));
    }
}
