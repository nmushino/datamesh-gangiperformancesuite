# 7. Monitoring and data mesh

[日本語](07-monitoring.md) | **English**

[← Reports](06-report.en.md) | [Contents](README.en.md) | [Settings →](08-settings.en.md)

## Register Pods to monitor

Registered Pods have CPU, memory and restarts recorded during tests. Grant monitoring permission first
([Monitoring](../monitoring.en.md#pod-monitoring-permissions)). Register other clusters in [Settings](08-settings.en.md#clusters-to-monitor).

![Pod monitoring](images/en/pods.png)

1. Enter cluster, project, kind, name and role.
2. For a Quarkus app, also enter the metrics port to record heap, GC and threads.
3. Press "Check connection" to confirm Pods are found, then "Register".

Select them on the test screen and the values appear in the report.

![Monitored Pod results](images/en/report-pod.png)

The values shown come from the dummy Quarkus app (`deploy/dummy.sh up quarkus`).

## Disk monitoring

Reads PVC usage and read/write volume from Prometheus. Register it lower on the same "Pod monitoring" screen.

![Disk monitoring](images/en/pods-disk.png)

## Check data arrival

Data may not reach downstream even when responses are fast. On the scenario edit screen, open the step's data arrival check and set:

| Item | Dummy shop example |
|---|---|
| Data product name | orders |
| URL to check | `/api/orders/${orderId}` |
| Text that means it arrived | `ready` |
| Criteria | p95 within 5 s, 0% loss |

The report shows arrival time, loss and duplicates. The test fails if the criteria are not met.

![Data arrival target](images/en/report-slo.png)

## Consumer lag

Set Kafka lag sources per cluster on the [test screen](05-test.en.md#consumer-lag-optional). Results appear in the
[report](06-report.en.md#data-arrival-and-consumer-lag).

## Data product evaluation (Trino)

Save Trino connections on "Pod monitoring" and register data products from a definition file
(for example [`examples/droneshop-dataproducts.json`](../../examples/droneshop-dataproducts.json)). Select them on the test
screen to check columns, added rows, delay, duplicates and loss.

![Registering data products](images/en/pods-trino.png)

See [Data mesh](../data-mesh.en.md) for details.

---

[← Reports](06-report.en.md) | [Contents](README.en.md) | [Settings →](08-settings.en.md)
