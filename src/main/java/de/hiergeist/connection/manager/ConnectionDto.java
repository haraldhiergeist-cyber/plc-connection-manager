package de.hiergeist.connection.manager;

import java.util.List;

/** A connection is one namespaced PLCConnection custom resource, not the CRD definition. */
public record ConnectionDto(
        String name,
        String resourceVersion,
        Boolean active,
        String source,
        String connectionString,
        String pollInterval,
        String readTimeout,
        String vectorURL,
        List<TagDto> tags) {
    public record TagDto(String name, String address, String javaDataType) {}
}
