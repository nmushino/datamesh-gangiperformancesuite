# Setup and operation

[日本語](setup.md) | **English**

[← Back to README](../README.en.md)

## Requirements

| To do this | You need |
|---|---|
| Run locally | Podman |
| Run on OpenShift | `oc`, and Keycloak for sign-in |
| Record screen operations into a scenario | Playwright. It is included in the recording browser container (`recorder/`), so nothing to install |
| Record on your own machine and import a HAR | Node.js and Playwright (`npx playwright codegen --save-har`) |

Playwright is not used while applying load. No browser runs; the recorded HTTP traffic is replayed.
Screen display time is [measured with the recording browser](testing.en.md#screen-display-time) only for tests that ask for it. HAR files obtained by other means can also be imported.

## Installation

The same app runs on local Podman and on OpenShift.

| | Podman | OpenShift |
|---|---|---|
| Suited to | Building scenarios, small checks, targets only on your machine | Production-like load tests, team use |
| Sign-in | None (reachable only from your machine). Basic auth with `GANGI_PASSWORD` | Keycloak |
| App URL | http://localhost:8089 | Route host |
| Data storage | Volume `gangi-data` | PVC `gangi-data` (1Gi) |
| Pod monitoring | Register the cluster in "Settings" | Same cluster: just grant permissions. Other clusters: register in "Settings" |

For monitoring permissions, see [Monitoring](monitoring.en.md#pod-monitoring-permissions).

### Podman

All you need is Podman. On macOS, run `podman machine start` first.
In the cloned repository, run:

```bash
deploy/podman.sh up
```

This builds the app and the recording browser and starts them in one Pod (the practice [dummy apps](#dummy-apps) only when you ask).
The app is at http://localhost:8089. The first run takes a while to pull and build images.
Use the same command to update. To stop (data is kept):

```bash
deploy/podman.sh down
```

| Environment variable | Meaning |
|---|---|
| `GANGI_ALLOWED_HOSTS` | Hosts you may load (comma separated). These are fixed and cannot be deleted on screen. Register others on the "Domains" screen |
| `GANGI_PASSWORD` | Enables Basic auth (user `gangi`) |
| `GANGI_PORT`, `GANGI_DUMMY_PORT` | Local ports (default 8089 and 8088) |
| `GANGI_SECRET_<NAME>` | Secret value read by `${secret.name}` in scenarios and connections |

### OpenShift

Log in with `oc` and have a Keycloak ready for sign-in. We recommend a different cluster or node from the target.

**1. Create a project**

```bash
oc new-project gangi
```

**2. Create the Keycloak client and Secret**

Create a client `gangi` in Keycloak (confidential, redirect URI `https://<Route host>/*`) and put the connection
details in the Secret `gangi-oidc`. The app does not start without it. Add `GANGI_OIDC_ROLE` to allow only users with that
realm role. Add `GANGI_OIDC_CLIENT_ID` if the client has a different name.

```bash
oc create secret generic gangi-oidc --from-literal=GANGI_OIDC_ISSUER=https://<Keycloak>/realms/<realm> --from-literal=GANGI_OIDC_CLIENT_SECRET='<client secret>'
```

If scenarios or connections use `${secret.name}`, put the values in the Secret `gangi-scenario` as `GANGI_SECRET_<NAME>` (optional).

**3. Apply the manifests**

Change `GANGI_ALLOWED_HOSTS` in the ConfigMap `gangi` in [`deploy/openshift.yaml`](../deploy/openshift.yaml) for your environment, then apply.

```bash
oc apply -f deploy/openshift.yaml
```

**4. Check that it started**

The cluster does not build images. It pulls them from public repositories on quay.io.

| Image | Contents |
|---|---|
| `quay.io/nmushino/gangi` | The app (load agents use the same one) |
| `quay.io/nmushino/gangi-recorder` | Recording browser (about 3 GB) |

The manifests use the tag `latest`. To pin a version, change the tag in `deploy/openshift.yaml` (for example `0.3.0`).
To move to a newer `latest`, run `oc rollout restart deployment/gangi`. Get the app URL with:

```bash
oc get route gangi -o jsonpath='{.spec.host}'
```

With quarkusdroneshop-ansible, the `gangi` stage does this setup automatically. Choose the version with `GANGI_VERSION` (default `latest`).

#### Publishing the images

Build with Podman on your machine and push to quay.io. The images are built for amd64 to match OpenShift.

Once, create the public repositories `gangi` and `gangi-recorder` on quay.io and log in with an account that can write to them.

```bash
podman login quay.io
```

Run with a version.

```bash
deploy/push-images.sh 0.3.0
```

| Argument | Tags pushed |
|---|---|
| Starts with a digit, such as `0.3.0` | `0.3.0` and `latest` |
| Anything else, such as `dev` | that tag only |

Add `--no-push` to build only. On an Apple silicon Mac the recording browser is built under emulation, so it takes a while.

### Using load agents (OpenShift)

When one Pod cannot produce enough users, you can add Pods that only generate load (load agents). The `gangi` Pod (the
controller) still handles the screens, judgement and monitoring.

**1. Create a token**

The controller and the workers use the same value.

```bash
oc create secret generic gangi-worker --from-literal=GANGI_WORKER_TOKEN="$(openssl rand -hex 32)"
```

**2. Apply the definitions and restart the controller**

```bash
oc apply -f deploy/openshift-workers.yaml
```

```bash
oc rollout restart deployment/gangi
```

Change the number of workers under "Add load agents" in Settings, or with `oc scale deployment/gangi-worker --replicas=4`
(1 to 20; the screen refuses while a test is running). Applying the definitions again resets it to the number in the file (2). The controller counts the ready Pods
when a test starts and uses them (the number appears in the `gangi` log). Do not change it while a test is running.

- Only the controller Pod can connect to the workers (NetworkPolicy).
- If a worker stops responding during a test, the test stops and its result is marked invalid. A worker that hears nothing
  from the controller for 10 seconds stops by itself.
- Workers read `${secret.name}` in scenarios, so put those values in the Secret `gangi-scenario`.
- Requests reach the target from the worker Pods. Check the target's access rules and rate limits.

To go back to a single Pod:

```bash
oc delete -f deploy/openshift-workers.yaml
```

```bash
oc rollout restart deployment/gangi
```

Outside OpenShift, start workers with `GANGI_ROLE=worker` and list their URLs, separated by commas, in the controller's
`GANGI_WORKERS`. Give both the same `GANGI_WORKER_TOKEN`.

### Running directly for development

With Java 21 and Maven, you can start without containers. Recording screen operations needs the recording browser container.

```bash
mvn quarkus:dev
```

Open http://localhost:8089 and under "Create from a template" press "Create scenario" with "droneshop example", or import a HAR. To create a HAR on your own machine:

```bash
npx playwright codegen --save-har=order.har http://localhost:8080
```

Requests can be sent to `GANGI_ALLOWED_HOSTS` (fixed) and to domains registered on the "Domains" screen.

## Dummy apps

Environments for trying things locally. None starts by default. Choose with `GANGI_DUMMIES` (several as in `shop,quarkus`; `all` for every one).

| Name | What it is | URL | Folder |
|---|---|---|---|
| `shop` | Practice dummy shop (pages in Japanese) | http://localhost:8088 | `dummy/shop/` |
| `quarkus` | App exposing [Quarkus metrics](monitoring.en.md#quarkus-metrics) | http://localhost:8091 (inside the Pod only) | `dummy/quarkus/` |
| `keycloak` | For trying [Keycloak sign-in](scenarios.en.md#signing-in-with-keycloak) (starts the shop too) | http://localhost:8180 | `dummy/keycloak/` |
| `kafka` | For trying lag and arrival of [orders that go through Kafka](data-mesh.en.md#trying-it-with-the-kafka-dummy) | http://localhost:8092 | `dummy/kafka/` |

```bash
GANGI_DUMMIES=shop,keycloak deploy/podman.sh up
```

To avoid giving it every time, copy `deploy/local.env.example` to `deploy/local.env`.
To add one later use `deploy/dummy.sh up quarkus`; to stop one, `deploy/dummy.sh down keycloak`.
The ports you can open from your own browser (8088, 8180, 8092) are only those chosen at `podman.sh up`.

On the shop's `/admin` you can change processing time, concurrency and failure rate.
Keycloak uses up to 1 GB of memory and the two Kafka containers up to 1.5 GB, so stop it when measuring the load limit. No dummy app is created on OpenShift.

## Reset

"Reset" at the bottom of "Settings" deletes registrations and results at once. It cannot be undone, so export the scenarios you want to keep first.

- Deleted: domains, scenarios (including carry-over candidates), monitored Pods, disk monitoring, data products, reports (including AI reviews), schedules
- Kept: monitored clusters, Trino and AI connections, domains given at startup (`GANGI_ALLOWED_HOSTS`)
- Not available while a test is running

## Display language

Switch with JA / EN in the header. The choice is saved in the browser.
English strings are the "Japanese → English" pairs in `src/main/resources/META-INF/resources/i18n-en.js`. When you add screen text, add it there too.
Exported files (HTML / CSV / JUnit) and AI review text remain in Japanese.
