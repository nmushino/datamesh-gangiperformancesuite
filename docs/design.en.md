[日本語](design.md)

# Design and quality checks

## Package design

Under `io.quarkusdroneshop.gangi`, code is split into a domain layer and an infrastructure layer (the same idea as
quarkusdroneshop-counter).

| Package | Responsibility |
|---|---|
| `domain.scenario` | Scenarios, steps, carried-over values, CSV, merging scenarios |
| `domain.load` | Test conditions, user levels, limit search, response time statistics |
| `domain.monitoring` | Monitoring targets and results (Pods, disks, lag, screen display time) |
| `domain.dataproduct` | Data product definitions and evaluation, contract checks, import |
| `domain.report` | Reports, pass/fail and limit judgement, trends |
| `domain.settings` | Feature settings, the rule for referring to secrets |
| `infrastructure.web` | Screens and API, authentication |
| `infrastructure.run` | Running tests, scheduled runs, impact on other domains |
| `infrastructure.http` | The HTTP client that sends load, allowed destinations, preview, arrival checks |
| `infrastructure.monitoring` | Reading from clusters, Prometheus, Kafka Exporter, the browser and others |
| `infrastructure.external` | AI, OpenMetadata, Trino, the recording browser |
| `infrastructure.persistence` | Saving to JSON files |
| `infrastructure.interchange` | HAR import, report export |

### Controller and load workers

To generate load from several Pods, the same application runs in two roles (`GANGI_ROLE`).

| Class (`infrastructure.run`) | Responsibility |
|---|---|
| `LoadRun` | User levels, limit search, monitoring, reports (controller) |
| `LoadGenerator` | Runs virtual users |
| `Tally` | Aggregates results per period; takes out and merges the differences |
| `RemoteLoad` / `WorkerService` | Exchanging instructions and results (controller / worker) |

Every 0.2 seconds the controller sends the current period and user count, and each worker returns what changed since the
last reply. Response times travel as distributions (HdrHistogram), so p95 and the like are computed from the combined
distribution. Virtual user numbers are divided between Pods without overlap, so CSV rows do not overlap either.
`domain.report.Judge` decides pass or fail.

`ArchitectureTest` (ArchUnit) checks these dependency rules:

- The domain layer does not depend on the infrastructure layer, Jakarta, Quarkus, networking or files
- Every class is in the domain layer or the infrastructure layer
- The API (`*Resource`) lives in `infrastructure.web`, and other packages do not use it
- There are no cyclic dependencies between packages

Running tests (`infrastructure.run`) uses the monitoring and HTTP implementations directly, without interfaces in between.

## Quality checks

```bash
script/quality.sh
```

The results are collected in `target/test-report/index.html`. It uses `mvn`, `python3`, `podman`, `semgrep`, `gitleaks`,
`trivy` and `wapiti`.

| Check | Tool |
|---|---|
| Tests and coverage | JUnit, ArchUnit, JaCoCo |
| Static analysis | Checkstyle (`checkstyle.xml`), PMD (`pmd-ruleset.xml`), SpotBugs with FindSecBugs (exclusions and reasons in `spotbugs-exclude.xml`) |
| Security (code) | Semgrep, gitleaks |
| Vulnerabilities (libraries) | Trivy |
| Dynamic testing | Wapiti, against a temporary environment with no data, removed afterwards. SSRF and XXE checks are left out because they contact external servers |
