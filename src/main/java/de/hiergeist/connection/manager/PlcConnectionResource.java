package de.hiergeist.connection.manager;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.fabric8.kubernetes.api.model.GenericKubernetesResource;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.KubernetesClientException;
import io.fabric8.kubernetes.client.dsl.base.ResourceDefinitionContext;
import jakarta.annotation.security.RolesAllowed;
import jakarta.annotation.security.PermitAll;
import io.smallrye.common.annotation.Blocking;
import jakarta.inject.Inject;
import jakarta.ws.rs.*;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.net.URI;
import java.util.*;

/**
 * Admin-only CRUD for PLCConnection objects. Fleet owns CRD and Operator.
 * This API never directly changes the generated ConfigMap or Collector Deployment.
 */
@Path("/api/connections")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class PlcConnectionResource {
    private static final ResourceDefinitionContext CONTEXT = new ResourceDefinitionContext.Builder()
            .withGroup("plc.hiergeist.de")
            .withVersion("v1alpha1")
            .withKind("PLCConnection")
            .withPlural("plcconnections")
            .withNamespaced(true)
            .build();

    @Inject KubernetesClient client;
    @Inject ObjectMapper mapper;
    @Inject PrometheusStatusClient prometheusStatus;
    @ConfigProperty(name = "plc.connections.namespace") String namespace;

    public record ActiveUpdate(Boolean active, String resourceVersion) {}

    @PermitAll
    @GET
    public List<ConnectionDto> list() {
        try {
            return client.genericKubernetesResources(CONTEXT).inNamespace(namespace).list()
                    .getItems().stream().map(this::dto)
                    .sorted(Comparator.comparing(ConnectionDto::name)).toList();
        } catch (KubernetesClientException ex) { throw safeFailure(ex); }
    }

    /**
     * Public runtime status from Prometheus; the stored active flag remains the
     * authoritative desired state. Returns UNKNOWN when monitoring is unavailable.
     */
    @PermitAll
    @GET @Path("status")
    @Blocking
    public List<ConnectionRuntimeStatus> status() {
        Map<String, String> observed = prometheusStatus.latestStates();
        return list().stream()
                .map(connection -> ConnectionRuntimeStatus.from(connection, observed))
                .toList();
    }

    @PermitAll
    @GET @Path("{name}")
    public ConnectionDto get(@PathParam("name") String name) {
        try { return dto(required(name)); }
        catch (KubernetesClientException ex) { throw safeFailure(ex); }
    }

    @RolesAllowed("plc-connections-write")
    @POST
    public Response create(ConnectionDto input) {
        ConnectionValidation.validate(input, false);
        var item = new GenericKubernetesResource();
        item.setApiVersion("plc.hiergeist.de/v1alpha1");
        item.setKind("PLCConnection");
        item.setMetadata(new ObjectMetaBuilder().withName(input.name()).withNamespace(namespace).build());
        item.setAdditionalProperty("spec", spec(input));
        try {
            var created = client.genericKubernetesResources(CONTEXT)
                    .inNamespace(namespace).resource(item).create();
            return Response.created(URI.create("/api/connections/" + input.name()))
                    .entity(dto(created)).build();
        } catch (KubernetesClientException ex) { throw safeFailure(ex); }
    }

    @RolesAllowed("plc-connections-write")
    @PUT @Path("{name}")
    public ConnectionDto update(@PathParam("name") String name, ConnectionDto input) {
        ConnectionValidation.validate(input, true);
        if (!name.equals(input.name())) throw new BadRequestException("Name darf nicht geändert werden");
        try {
            var existing = required(name);
            requireSameVersion(existing, input.resourceVersion());
            existing.setAdditionalProperty("spec", spec(input));
            return dto(client.genericKubernetesResources(CONTEXT)
                    .inNamespace(namespace).resource(existing).update());
        } catch (KubernetesClientException ex) { throw safeFailure(ex); }
    }

    @RolesAllowed("plc-connections-write")
    @PATCH @Path("{name}/active")
    public ConnectionDto active(@PathParam("name") String name, ActiveUpdate change) {
        if (change == null || change.active() == null || change.resourceVersion() == null
                || change.resourceVersion().isBlank()) {
            throw new BadRequestException("active und resourceVersion sind erforderlich");
        }
        try {
            var existing = required(name);
            requireSameVersion(existing, change.resourceVersion());
            var spec = extractSpec(existing);
            spec.put("active", change.active());
            existing.setAdditionalProperty("spec", spec);
            return dto(client.genericKubernetesResources(CONTEXT)
                    .inNamespace(namespace).resource(existing).update());
        } catch (KubernetesClientException ex) { throw safeFailure(ex); }
    }

    @RolesAllowed("plc-connections-write")
    @DELETE @Path("{name}")
    public Response delete(@PathParam("name") String name) {
        try {
            var existing = required(name);
            client.genericKubernetesResources(CONTEXT).inNamespace(namespace)
                    .resource(existing).delete();
            return Response.noContent().build();
        } catch (KubernetesClientException ex) { throw safeFailure(ex); }
    }

    private GenericKubernetesResource required(String name) {
        var item = client.genericKubernetesResources(CONTEXT).inNamespace(namespace).withName(name).get();
        if (item == null) throw new NotFoundException("PLCConnection nicht gefunden");
        return item;
    }

    private static void requireSameVersion(GenericKubernetesResource item, String version) {
        if (!Objects.equals(item.getMetadata().getResourceVersion(), version)) {
            throw new ClientErrorException("Ressource wurde zwischenzeitlich geändert", 409);
        }
    }

    private Map<String, Object> extractSpec(GenericKubernetesResource item) {
        Object raw = item.getAdditionalProperties().get("spec");
        if (raw == null) return new LinkedHashMap<>();
        return new LinkedHashMap<>(mapper.convertValue(raw, new TypeReference<Map<String, Object>>() {}));
    }

    private ConnectionDto dto(GenericKubernetesResource item) {
        var spec = extractSpec(item);
        List<ConnectionDto.TagDto> tags = mapper.convertValue(spec.getOrDefault("tags", List.of()),
                new TypeReference<List<ConnectionDto.TagDto>>() {});
        return new ConnectionDto(item.getMetadata().getName(),
                item.getMetadata().getResourceVersion(),
                !Boolean.FALSE.equals(spec.get("active")),
                str(spec.get("source")), str(spec.get("connectionString")),
                str(spec.get("pollInterval")), str(spec.get("readTimeout")),
                str(spec.get("vectorURL")), tags);
    }

    private static String str(Object value) { return value == null ? "" : value.toString(); }

    private static Map<String, Object> spec(ConnectionDto dto) {
        var spec = new LinkedHashMap<String, Object>();
        spec.put("active", !Boolean.FALSE.equals(dto.active()));
        spec.put("source", dto.source());
        spec.put("connectionString", dto.connectionString());
        spec.put("pollInterval", dto.pollInterval());
        spec.put("readTimeout", dto.readTimeout());
        spec.put("vectorURL", dto.vectorURL());
        var tags = new ArrayList<Map<String, String>>();
        if (dto.tags() != null) {
            for (var tag : dto.tags()) {
                var item = new LinkedHashMap<String, String>();
                item.put("name", tag.name());
                item.put("address", tag.address());
                if (tag.javaDataType() != null && !tag.javaDataType().isBlank()) {
                    item.put("javaDataType", tag.javaDataType());
                }
                tags.add(item);
            }
        }
        spec.put("tags", tags);
        return spec;
    }

    private static WebApplicationException safeFailure(KubernetesClientException ex) {
        int status = ex.getCode();
        if (status < 400 || status > 599) status = 503;
        return new WebApplicationException("Kubernetes API Fehler (HTTP " + status + ")", status);
    }
}
