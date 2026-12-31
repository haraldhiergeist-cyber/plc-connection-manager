# PLC Connection Manager

Standalone **Quarkus 3 / Java 21** management API for `PLCConnection` custom resources,
independent of the old Quarkus monorepo. The Angular frontend remains in the
`industrial-data-quarkus-platform` repository, and all Kubernetes resources remain
in the existing `industrial-data-platform-quarkus-infra` repository.

## API

The GET endpoints are publicly readable. Mutating requests require a Keycloak Bearer token with the realm role `plc-connections-write`. The Kubernetes service account has only namespace-scoped rights.

| Method | Path | Purpose |
|---|---|---|
| GET | `/api/connections` | List connections |
| GET | `/api/connections/{name}` | Read connection |
| GET | `/api/connections/status` | Runtime PLC connection statuses from internal Prometheus (`UNKNOWN` when unavailable) |
| POST | `/api/connections` | Create |
| PUT | `/api/connections/{name}` | Replace spec (requires resourceVersion) |
| PATCH | `/api/connections/{name}/active` | Set desired active state (requires resourceVersion) |
| DELETE | `/api/connections/{name}` | Delete |

Example POST body:

```json
{
  "name": "s7-simulator",
  "active": false,
  "source": "s7-simulator",
  "connectionString": "s7://192.0.2.10?controller-type=S7_1500",
  "pollInterval": "1s",
  "readTimeout": "5s",
  "vectorURL": "http://vector-local.industrial.svc.cluster.local:8080/",
  "tags": [{"name": "temperature", "address": "%DB90.DBW0:INT", "javaDataType": "Integer"}]
}
```

The `active` flag is **desired** state; it is not the live PLC connectivity status.
The public `/api/connections/status` API aggregates live collector metrics from Prometheus.
It only accepts a state if the collector's `up` metric equals 1 and both series were scraped recently.
An inactive PLCConnection reports `DISABLED`; a missing, stale or unreachable collector reports `UNKNOWN`.
A `CONNECTED` state means the collector reports a PLC connection; it does not guarantee all tags have GOOD quality or that data reached Kafka.
The CRD must support `spec.active`; it is included in the prepared Infra feature branch.

## Local development

Requires Java 21, Maven 3.9+ and access to a Kubernetes cluster with the CRD.

```bash
mvn test
mvn package -DskipTests
```

For authenticated API requests configure your local Keycloak and kubeconfig.
The app does not bundle any Kubernetes credentials.

## GitLab CI/CD

The standalone `.gitlab-ci.yml` executes `unit-test`, `build-app`, `publish-image`
and an **optional manual** `update-infra` job. Images are tagged with the full
GitLab commit SHA, not `latest`.

Set GitLab CI/CD variables:

- `HARBOR_HOST=harbor.lab.harald-hiergeist.de`
- `HARBOR_USERNAME`, `HARBOR_PASSWORD` for your Harbor robot/user
- `INFRA_REPO_TOKEN` (write_repository access in Infra, protected/masked)

Harbor target:
`harbor.lab.harald-hiergeist.de/industrial-quarkus/plc-connection-manager:<CI_COMMIT_SHA>`.

The `update-infra` job updates only
`api/plc-connection-manager/overlays/dev/kustomization.yaml` in
`harald-lab/industrial-data-platform-quarkus-infra`.
**Run it only after that Infra path has been merged** and an image was built.

## Existing infrastructure integration

The prepared Infra branch `feat/plc-connection-manager` already includes the
Deployment, Service, ServiceAccount, Role/RoleBinding, Fleet config, shared API
Ingress (plus the old Query hostname for compatibility), and CRD `active` field.
The initial Infra overlay has a placeholder image tag; never deploy that value.

Angular's existing UI feature is on branch `feat/plc-connection-manager` of
`industrial-data-quarkus-platform`, with the standalone backend removed.
It expects `https://plc-api-quarkus.lab.harald-hiergeist.de` in production.
Add DNS/TLS and confirm Keycloak `admin` realm role before exposing writes.

### Promotion order

1. Create a **new GitLab project** `harald-lab/plc-connection-manager`.
2. Push this directory as its own Git repository.
3. Run Maven/CI tests and publish the image from GitLab main.
4. Bring the Infra feature branch up to date with GitLab main (may have newer image tags than GitHub).
5. Replace the placeholder tag with the image's full SHA, merge Infra and let Fleet deploy.
6. Configure/verify `plc-api-quarkus.lab.harald-hiergeist.de` DNS + TLS.
7. Merge and deploy the Angular-only feature branch.
8. Check access as admin/non-admin and exercise `spec.active` hot reload.

Do not change the live Operator or standalone Go Collector as part of this deployment.

## Runtime monitoring

The Connection Manager queries Prometheus **server-side**; the browser never contacts Prometheus directly.
Set `PROMETHEUS_URL` to the internal Prometheus base URL (default:
`http://kube-prometheus-stack-prometheus.monitoring.svc.cluster.local:9090`).
The optional `PROMETHEUS_MAX_AGE_SECONDS` defaults to 90 (with 30-second scrapes).
The Prometheus Operator PodMonitor for the Go collectors must provide the
`plc_connection` label. If Prometheus is down, the public API still returns
an `UNKNOWN` state rather than a stale success. There is no new Keycloak role
and no public Prometheus Ingress.
