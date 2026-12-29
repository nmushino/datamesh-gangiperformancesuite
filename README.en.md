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

## Getting started

All you need is Podman (on macOS, run `podman machine start` first).

```bash
deploy/podman.sh up
```

The app is at http://localhost:8089 and the practice dummy shop at http://localhost:8088. Stop with `deploy/podman.sh down`.
For OpenShift, sign-in and environment variables, see [Setup and operation](docs/setup.en.md).

## Order of use

The first screen (click the logo to return) is the dashboard. It shows the running test, the latest result and the trend
of the comfortable user count, along with a guide from registering a domain to running a test.
The bell in the header reports when scheduled runs start and finish, and their reports. Tests you run by hand are not announced (per browser; no OS notifications).

"Domains" → "New scenario" (choose a domain) → "Run test". A scenario for an unregistered domain cannot be saved.
`deploy/podman.sh up` has no fixed domain by default, so register `localhost` to use the dummy shop.

## Limitations

- Load is replayed HTTP. JavaScript execution and rendering time are [measured](docs/testing.en.md#screen-display-time) with one browser user, if you ask for it. Tests that measure it are judged by display time.
- Load is based on virtual users, so fewer requests are sent when the target slows down. Figures in the degraded range can look better than reality.
- The DB connection pool is [recorded](docs/monitoring.en.md#database-connection-pool) only for applications that expose the Quarkus (Agroal) metrics. An arrival-rate mode and distributed load generator Pods are not available yet.
- 50,000 or more virtual users are not supported in the current setup (one load generator Pod). The estimated limit in the environment we checked is about 49,000, and we recommend up to 40,000 for stable runs. See [Load generation limit](docs/testing.en.md#load-generation-limit-reference) for the conditions.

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
