# Monitoring

[日本語](monitoring.md) | **English**

[← Back to README](../README.en.md)

## Pod monitoring permissions

Grant read permission in each monitored project. To monitor gangi itself, apply it to `gangi` as well.

```bash
oc apply -n <monitored project> -f deploy/monitor-rbac.yaml
```

Register a Deployment, StatefulSet or label on the "Pod monitoring" screen and select it in the test settings.
Values are read every 10 seconds from `metrics.k8s.io` (the same as `oc adm top pods`). The cluster updates them every few tens of seconds.
Pods without CPU or memory limits show usage instead of a percentage, and are not used to judge the cause.

To monitor another cluster, create a read-only account there and register the connection in "Settings".

```bash
oc apply -f deploy/external-monitor.yaml
```

"Settings" shows how to get the token and other values. Registrations are stored on the data volume in a file only the owner
can read (not encrypted). Tokens are never returned to the screen. When a token expires, register it again under the same name.

When running locally, use `oc proxy` and set `GANGI_KUBE_URL=http://127.0.0.1:8001`.
`oc proxy` exposes your logged-in permissions on your machine, so stop it when done.

You sign in to the app as a Keycloak user (local Podman has no sign-in).

## Quarkus metrics

If you enter a metrics port (usually 8080) on "Pod monitoring", heap usage, GC pauses, thread count, and server-side request
count and response time are recorded from each Pod's `/q/metrics`, in addition to CPU and memory. The target needs
`quarkus-micrometer-registry-prometheus`. Because the cluster API's Pod proxy is used, add `get` on `pods/proxy` to the
monitoring role (`deploy/monitor-rbac.yaml`, `deploy/external-monitor.yaml`).
This permission allows GET on any port of a Pod, so do not add it if you do not use metrics. JMX is not read directly.

### Try it locally

`deploy/dummy.sh up quarkus` starts a dummy Quarkus app that exposes metrics in the same Pod. It also imitates the cluster
API, so you can try it as follows.

1. In "Settings", register a cluster named `demo` with API URL `http://localhost:8091` and any token (it is not checked).
2. On "Pod monitoring", register cluster `demo`, project `demo`, Deployment `quarkus-demo`, metrics port `8091`.
3. Run a scenario with target URL `http://localhost:8091` and path `/work`.

## Database connection pool

If a Pod whose metrics are read exposes the connection pool (Agroal) metrics, the "Assessment" tab shows the values below.
The target application needs these lines in `application.properties`:

```properties
quarkus.datasource.metrics.enabled=true
quarkus.datasource.jdbc.enable-metrics=true
```

| Item | Meaning |
|---|---|
| DB connections in use | Connections currently handed out (total over all Pods) |
| Waiting for a DB connection | Requests waiting for a free connection (total over all Pods) |
| DB connection acquire time | Average time to get a connection once |

- When the average acquire time reaches 50 ms, the likely cause says the application may be short of DB connections.
- The pool maximum is not in the metrics, so no usage percentage is shown.
- Server-side connection counts (such as PostgreSQL's `pg_stat_activity`) are not read.

## Disk monitoring

On "Pod monitoring", register the Prometheus URL, project and part of the PVC name, and select it on the test screen.
PVC usage (`kubelet_volume_stats_*`) and read/write volume per Pod (`container_fs_*_bytes_total`) are read every 5 seconds.
If you set a usage limit, the test fails when it is exceeded or cannot be read. Authentication is given as `Bearer ${secret.name}`.
OpenShift's thanos-querier and the availability of cluster metrics have not been verified. With the dummy shop, use `http://localhost:8088`.
