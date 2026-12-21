package de.hiergeist.connection.manager;

import java.util.HashSet;
import java.util.regex.Pattern;
import jakarta.ws.rs.BadRequestException;

/** Validate input before it gets sent to Kubernetes. Schema validation remains authoritative. */
public final class ConnectionValidation {
    private static final Pattern NAME = Pattern.compile("[a-z0-9](?:[-a-z0-9]*[a-z0-9])?");
    private ConnectionValidation() {}

    public static void validate(ConnectionDto dto, boolean requireVersion) {
        if (dto == null || dto.name() == null || dto.name().length() > 63
                || !NAME.matcher(dto.name()).matches()) {
            throw new BadRequestException("Ungültiger Kubernetes-Ressourcenname");
        }
        required(dto.source(), "source");
        required(dto.connectionString(), "connectionString");
        required(dto.pollInterval(), "pollInterval");
        required(dto.readTimeout(), "readTimeout");
        required(dto.vectorURL(), "vectorURL");
        if (requireVersion) required(dto.resourceVersion(), "resourceVersion");
        var names = new HashSet<String>();
        if (dto.tags() != null) {
            for (ConnectionDto.TagDto tag : dto.tags()) {
                if (tag == null) throw new BadRequestException("Ungültiger Tag");
                required(tag.name(), "tags.name");
                required(tag.address(), "tags.address");
                if (!names.add(tag.name())) throw new BadRequestException("Doppelter Tag: " + tag.name());
            }
        }
    }

    private static void required(String value, String field) {
        if (value == null || value.isBlank()) throw new BadRequestException(field + " ist erforderlich");
    }
}
