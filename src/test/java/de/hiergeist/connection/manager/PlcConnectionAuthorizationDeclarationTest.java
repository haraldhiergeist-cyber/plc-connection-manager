package de.hiergeist.connection.manager;


import jakarta.annotation.security.PermitAll;
import io.quarkus.security.Authenticated;
import jakarta.annotation.security.RolesAllowed;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

/** Policy guard: unintended changes to access annotations fail the unit build. */
class PlcConnectionAuthorizationDeclarationTest {
    private static final String WRITE_ROLE = "plc-connections-write";

    @Test
    void classDoesNotRequireAuthenticationForPublicReads() {
        assertNull(PlcConnectionResource.class.getAnnotation(Authenticated.class));
        assertNull(PlcConnectionResource.class.getAnnotation(RolesAllowed.class));
    }

    @Test
    void everyWriteMethodRequiresDedicatedWriteRole() {
        for (Method method : PlcConnectionResource.class.getDeclaredMethods()) {
            boolean writes = method.isAnnotationPresent(POST.class)
                    || method.isAnnotationPresent(PUT.class)
                    || method.isAnnotationPresent(PATCH.class)
                    || method.isAnnotationPresent(DELETE.class);
            if (writes) {
                RolesAllowed rolesAllowed = method.getAnnotation(RolesAllowed.class);
                assertNotNull(rolesAllowed, "Missing write-role restriction: " + method.getName());
                assertArrayEquals(new String[]{WRITE_ROLE}, rolesAllowed.value());
            }
        }
    }

    @Test
    void readEndpointsAreExplicitlyPublic() {
        for (Method method : PlcConnectionResource.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(GET.class)) {
                assertNotNull(method.getAnnotation(PermitAll.class),
                        "GET must allow anonymous access: " + method.getName());
                assertNull(method.getAnnotation(RolesAllowed.class),
                        "Read endpoint unexpectedly requires elevated role: " + method.getName());
            }
        }
    }
}
