package de.hiergeist.connection.manager;

import org.junit.jupiter.api.Test;
import jakarta.ws.rs.BadRequestException;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ConnectionValidationTest {
    private ConnectionDto valid() {
        return new ConnectionDto("s7-simulator", null, false, "s7-simulator",
                "s7://192.0.2.10", "1s", "5s", "http://vector:8080/",
                List.of(new ConnectionDto.TagDto("temperature", "%DB1.DBW0:INT", "Integer")));
    }
    @Test void acceptsCreate() { assertDoesNotThrow(() -> ConnectionValidation.validate(valid(), false)); }
    @Test void requiresVersionForUpdate() {
        assertThrows(BadRequestException.class, () -> ConnectionValidation.validate(valid(), true));
    }
    @Test void rejectsDuplicateTags() {
        var dto = valid();
        var invalid = new ConnectionDto(dto.name(), dto.resourceVersion(), dto.active(), dto.source(),
                dto.connectionString(), dto.pollInterval(), dto.readTimeout(), dto.vectorURL(),
                List.of(dto.tags().get(0), dto.tags().get(0)));
        assertThrows(BadRequestException.class, () -> ConnectionValidation.validate(invalid, false));
    }
    @Test void rejectsInvalidKubernetesName() {
        var dto = valid();
        var invalid = new ConnectionDto("My_PLC", dto.resourceVersion(), dto.active(), dto.source(),
                dto.connectionString(), dto.pollInterval(), dto.readTimeout(), dto.vectorURL(), dto.tags());
        assertThrows(BadRequestException.class, () -> ConnectionValidation.validate(invalid, false));
    }
}
