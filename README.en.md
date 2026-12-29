<p align="center">
  <img src="docs/banner.svg" alt="Gangi Performance Suite, a load testing tool for data mesh platforms" width="100%">
</p>

<p align="right">

[日本語](README.md) | **English**

</p>

A load testing tool built with Quarkus. It increases virtual users in steps (by random amounts) and reports how far the target holds up.
Use it only against environments you manage or have permission to test.

## Why we built it

In a data mesh, a fast screen is not enough. You also need to confirm that **even when orders grow, data reaches
downstream without gaps or duplicates, within the time you set.** We found no load testing tool that checks this
out of the box, so we built one around these points.

- Evaluate data products and architectures that span sites
- Run the same way on Podman and on OpenShift
- See load and monitoring in one report
- Build scenarios on screen, without writing scripts
- Let anyone reach the same conclusion, and repeat tests on a schedule

See [Why we built it](docs/why.en.md) for details.

## Features

| Area | Features | Details |
|---|---|---|
| Scenarios | Record by operating the screen, import HAR (drop static files, mask credentials, carry tokens and hidden values) | [Scenarios](docs/scenarios.en.md) |
| | Step editing, CSV data and templates, `${secret.name}`, think time, export and import | [Scenarios](docs/scenarios.en.md#csv-template) |
| | Preview (one row or in order, run in a browser screen, save the result) | [Preview](docs/scenarios.en.md#preview) |
| Test runs | Performance, limit and endurance tests, stepped load, change or stop while running, auto stop above 10% errors | [Tests](docs/testing.en.md#test-types) |
| | Narrowing down the limit, repeated measurement, soak check | [Finding the limit](docs/testing.en.md#finding-the-limit) |
| | Mixed scenarios, finish time, scheduled runs | [Tests](docs/testing.en.md#mixing-scenarios) |
| Reports | Pass/fail, comfortable user count, likely cause of the limit, CSV / HTML / JUnit | [Tests](docs/testing.en.md) |
| | Screen display time (JavaScript and rendering included; used for pass/fail when measured) | [Tests](docs/testing.en.md#screen-display-time) |
| | Comparison with earlier runs, trends, load generator check, AI review | [Tests](docs/testing.en.md#comparison-and-scheduled-runs) |
| Monitoring | Pod CPU, memory and restarts across clusters, Quarkus metrics, disks (PVC) | [Monitoring](docs/monitoring.en.md) |
| Data mesh | Data arrival time, loss and duplicates, data product evaluation with Trino | [Data mesh](docs/data-mesh.en.md) |
| | Arrival time per site, contract checks, consumer lag, impact on other domains, catalog update | [Data mesh](docs/data-mesh.en.md#checks-across-sites-and-domains) |
| Screens and settings | Dashboard, notifications, Japanese/English, domain allowlist, bulk setup, reset | [Setup and operation](docs/setup.en.md), [Bulk setup](docs/bulk-setup.en.md) |

## Required tools and environment

| Feature | What you need |
|---|---|
| Run locally | Podman (`podman machine` on macOS). The build runs in a container, so Java need not be installed |
| Run on OpenShift | `oc` and Keycloak for sign-in |
| Record screen operations, measure display time | The recording browser container (`recorder/`, Playwright 1.66.1) |
| Pod monitoring | API URL and token of the target cluster ([permissions](docs/monitoring.en.md#pod-monitoring-permissions)) |
| Quarkus metrics, DB connection pool | `quarkus-micrometer-registry-prometheus` in the target ([monitoring](docs/monitoring.en.md#quarkus-metrics)) |
| Data arrival check | A consumer-side API that returns the status for an order number or similar |
| Data product evaluation | Trino, a client usable with client credentials (such as Keycloak), and a definition file |
| Bulk setup (`script/collect-setup.py`) | Python 3, `oc`, a kubeconfig per cluster ([bulk setup](docs/bulk-setup.en.md)) |
| Development (without containers) | Java 21, Maven (Quarkus 4.0.1) |

For the environment we checked and the load limit, see [Load generation limit](docs/testing.en.md#load-generation-limit-reference).

## Architecture applied to data products

What is evaluated is a setup where data crosses domains only through data products (the droneshop example).

```mermaid
flowchart LR
  G[Gangi] -->|orders and other load| W[Domain services]
  W --> K[Kafka<br/>raw events]
  K --> F[Flink<br/>normalize, aggregate, join]
  F --> P[Kafka<br/>data products]
  F --> I[(Iceberg<br/>tables)]
  I --> T[Trino<br/>dataproducts.*]
  G -.->|row count, delay, duplicates, loss| T
  P --> C[Consumer API]
  G -.->|arrival time| C
  S[Apicurio<br/>schemas] --- P
```

| Principle | Meaning |
|---|---|
| Cross-domain data | Goes through data products; no direct reads of another domain's topics or databases |
| Production | Flink builds them from domain events and writes Kafka topics and Iceberg tables |
| Publication | Consumers read `dataproducts.*` through Trino |
| Schemas | Managed in Apicurio Registry, kept backward compatible |
| Sites | A Trino is registered per site (A, B, C) and each product is read from the one matching its `site` |

- Gangi reads Trino, the consumer API and consumer lag. It does not read Kafka messages directly.
- The data products to evaluate are listed in a [definition file](examples/droneshop-dataproducts.json). See [data mesh](docs/data-mesh.en.md) for the checks.
- The practice dummy shop has no Trino, so only data arrival can be checked there.
- The definition file and reading through Trino have not been verified on a real cluster yet.

## Getting started

All you need is Podman (on macOS, run `podman machine start` first).

```bash
deploy/podman.sh up
```

The screen is at http://localhost:8089. Stop it with `deploy/podman.sh down`.
The practice [dummy apps](docs/setup.en.md#dummy-apps) start only when you ask (`GANGI_DUMMIES=shop deploy/podman.sh up` puts the dummy shop at http://localhost:8088).
For OpenShift, sign-in and environment variables, see [Setup and operation](docs/setup.en.md).

### Dummy apps

There are four apps for trying things locally. Pick them with `GANGI_DUMMIES` (several as in `shop,kafka`, or `all`).
To add one later run `deploy/dummy.sh up <name>`, and `deploy/dummy.sh down <name>` to stop it.
Choose `shop`, `keycloak` and `kafka`, which you open in a browser, at `podman.sh up` time.

| Name | URL | What it does | Material to try |
|---|---|---|---|
| `shop` | http://localhost:8088 | Practice shop: place an order and view its status. `/admin` changes processing time, concurrency and failure rate. It also has stand-in APIs for data arrival checks, contract checks, catalog updates and AI review | The droneshop example under "Create from a template" |
| `quarkus` | http://localhost:8091 (inside the Pod only) | A Quarkus app with metrics (`/q/metrics`). It also answers as a cluster API, so you can [try Pod monitoring](docs/monitoring.en.md) | Target `/work` |
| `keycloak` | http://localhost:8180 | Keycloak for scenarios with sign-in (the shop starts too). Users are in [realm.json](dummy/keycloak/realm.json) | [Login screen](examples/keycloak-login.json), [token](examples/keycloak-token.json) |
| `kafka` | http://localhost:8092 | An app that sends orders through Kafka, for consumer lag and data arrival. `/admin?delayMs=100` adds delay and `dropPercent=5` drops messages ([steps](docs/data-mesh.en.md#trying-it-with-the-kafka-dummy)) | [Order API](examples/kafka-orders.json), [screen operation](examples/kafka-orders-screen.json) |

Keycloak uses up to 1 GB of memory and Kafka up to 1.5 GB in two containers. No dummy apps are created on OpenShift.

## Order of use

The first screen (click the logo to return) is the dashboard. It shows the running test, the latest result and the trend
of the comfortable user count, along with a guide from registering a domain to running a test.
The bell in the header reports when scheduled runs start and finish, and their reports. Tests you run by hand are not announced (per browser; no OS notifications).

"Domains" → "New scenario" (choose a domain) → "Run test". A scenario for an unregistered domain cannot be saved.
`deploy/podman.sh up` has no fixed domain by default, so register `localhost` to use the dummy shop.
For targets that sign in through Keycloak, see [Signing in with Keycloak](docs/scenarios.en.md#signing-in-with-keycloak).

## Limitations

- Load is replayed HTTP. JavaScript execution and rendering time are [measured](docs/testing.en.md#screen-display-time) with one browser user, if you ask for it. Tests that measure it are judged by display time.
- Load is based on virtual users, so fewer requests are sent when the target slows down. Figures in the degraded range can look better than reality, so we recommend not using them for evaluation.
- The DB connection pool is [recorded](docs/monitoring.en.md#database-connection-pool) only for applications that expose the Quarkus (Agroal) metrics.
- With one load generator Pod, the estimated limit is about 49,000 virtual users, and we recommend up to 40,000 for stable runs ([conditions](docs/testing.en.md#load-generation-limit-reference)). On OpenShift you can split the load by adding [load workers](docs/setup.en.md#using-load-workers-openshift), but we have not measured how far that goes.

## Documentation

For step-by-step instructions with screenshots, see the **[User manual](docs/manual/README.en.md)**.

| Chapter | Contents |
|---|---|
| [Why we built it](docs/why.en.md) | Background |
| [Setup and operation](docs/setup.en.md) | Podman and OpenShift setup, development mode, reset, language |
| [Creating and checking scenarios](docs/scenarios.en.md) | Recording, HAR, CSV, preview, export |
| [Running tests and reports](docs/testing.en.md) | Test types, finding the limit, schedules, comparison, AI review |
| [Monitoring](docs/monitoring.en.md) | Pod monitoring permissions, Quarkus metrics, disks |
| [Data mesh](docs/data-mesh.en.md) | Arrival checks, cross-site checks, evaluation with Trino |
| [Bulk setup](docs/bulk-setup.en.md) | Registration when you have many clusters |
| [Design and quality checks](docs/design.en.md) | Package design, tests, static analysis, security checks |

## References

### Manual

- [User manual (with screenshots)](docs/manual/README.en.md)

### Official documentation of the technologies used

| Technology | Used for |
|---|---|
| [Quarkus](https://quarkus.io/), [Micrometer](https://quarkus.io/guides/telemetry-micrometer) | The app, target metrics |
| [Playwright](https://playwright.dev/docs/intro), [codegen](https://playwright.dev/docs/codegen), [noVNC](https://novnc.com/info.html) | Recording and replaying screen operations |
| [Podman](https://podman.io/docs), [OpenShift](https://docs.redhat.com/en/documentation/openshift_container_platform) | Runtime |
| [Keycloak](https://www.keycloak.org/documentation) | Sign-in |
| [Kubernetes resource metrics](https://kubernetes.io/docs/tasks/debug/debug-cluster/resource-metrics-pipeline/), [Prometheus API](https://prometheus.io/docs/prometheus/latest/querying/api/) | Pod and disk monitoring |
| [Trino](https://trino.io/docs/current/), [OpenMetadata](https://docs.open-metadata.org/) | Data product evaluation and catalog |
