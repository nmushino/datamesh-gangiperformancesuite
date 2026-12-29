# Data mesh

[日本語](data-mesh.md) | **English**

[← Back to README](../README.en.md)

## Checks across sites and domains

When testing a target that is not a data mesh, clear "Use data mesh features" in "Settings". The features below, data product
evaluation and the data arrival check are then hidden and not checked. Registrations are kept.

| Feature | Where to set it | Example with the dummy shop |
|---|---|---|
| Arrival time per site | "Intermediate points" of a step | `拠点B /api/stages/b/orders/${orderId} ready` (the first word is the point name) |
| Contract check (Avro / JSON Schema) | "Contract schema URL" of a step | `/api/schema/order` |
| Consumer lag | Test screen | `http://localhost:8088/metrics` |
| Impact on other domains | Test screen: choose a scenario that gets no load | Another scenario |
| Update the catalog (OpenMetadata) | The report | `http://localhost:8088` (any dummy token) |

- You can add up to 5 lag sources, one per cluster (each with its own name, URL, group and limit). They share one chart,
  one line per source. The limit line is drawn only when all sources have the same limit; the table shows which exceeded theirs.
- Lag is not read from Kafka directly; it reads Kafka Exporter `/metrics` or Prometheus `/api/v1/query?query=…`.
- The contract check verifies the consumer API response, not Kafka messages. For Avro it checks types and required fields;
  for JSON Schema, type / required / properties / items / enum / additionalProperties=false.
- Updating the catalog needs a data product custom property `loadTestResult` (string) in OpenMetadata and the environment
  variable `GANGI_SECRET_OPENMETADATA` (bot token). Not verified with a real OpenMetadata.

## Trying it with the Kafka dummy

Start with `kafka` in `GANGI_DUMMIES` (or `deploy/dummy.sh up kafka`) to run Kafka and an app (http://localhost:8092) that
publishes orders to the `orders` topic. Only orders the consumer (`dummy-orders`) has processed can be read.

1. Import [examples/kafka-orders.json](../examples/kafka-orders.json) on "Scenarios" and register the `localhost` domain.
2. To create delay, open `http://localhost:8092/admin?delayMs=100` (100 ms per order, about 10 a second).
   Add `dropPercent=5` to lose 5%. `delayMs=0` restores it.
3. On "Run test", set the consumer lag URL to `http://localhost:8092/metrics` and run.

To try screen operations too, use [examples/kafka-orders-screen.json](../examples/kafka-orders-screen.json). It orders through a form and moves to a
result page, so "Run on screen" shows the input and button press, and display time can be measured.

The report shows the lag over time and the time from sending until the data can be read (arrival).

## Data arrival check (data product SLO)

Even when screens respond quickly, data may not reach downstream. Enter the consumer API under the step's data arrival check,
and the time from sending until it appears is measured.

| Item | Example (dummy shop) |
|---|---|
| Data product name | orders |
| URL to check | `/api/orders/${orderId}` |
| Text that means it arrived | `ready` |
| Criteria | p95 within 5 seconds, 0% loss |

The "Running" screen shows, per data product, the number checked, arrived, not arrived and still being checked, the arrival
time (at the p90 / p95 chosen for the test), the latest reason for non-arrival, and their trend.

If the scenario opens the order status page after ordering, you can set this up without typing. After "Apply values" has turned
the order number into `${orderId}`, press "Use as arrival check" on the status step: the URL to check is filled in on the step
that took the order number. Pick the arrival text from the response with "Save, run once and show the response" (this really
sends the order).

`orderId` is extracted by the same step (for example `orderId regex 注文番号 <a href="/order/(\d+)"`; `注文番号` is the
"order number" text on the Japanese dummy shop page). The report shows arrival time, loss and duplicates per product, and
fails if any criterion is not met. Checks do not block virtual users and run up to 200 at a time. A limit test does not use
arrival time to decide how many users meet the goal. Change the dummy shop's delay and loss rate on `/admin`.

List box values can be chosen as CSV columns with [CSV template](scenarios.en.md#csv-template).
When a CSV column and an extracted value have the same name, the CSV value is used.

For a scenario that orders through a form and moves to a result page (path `${redirect}`), press "Use as arrival check" on the
result page step. After one trial run a dialog lists the values of the redirect URL and values in the response whose names end with `Id` (`_id`, `id`), and fills the order number extraction (`orderId header location [?&]id=([^&#]+)`) and
the URL to check into the ordering step. The URL is a link from the response if there is one, otherwise the result page; change
it to a status API if you have one.

## Data product evaluation (Trino)

Save Trino connections on "Pod monitoring" and register data products from a definition file
(for example `examples/droneshop-dataproducts.json`). Select them when running a test to get a verdict for each.

| Item | How it is checked |
|---|---|
| Columns | The `columns` in the definition exist in the table |
| Added rows | Rows added since the test started. Fails if 0 when `loadEffect` is `increase` |
| Delay | The newest row's time is checked every 10 seconds during load; the maximum is compared with `maxDelaySeconds` |
| Duplicates | No two or more rows with the same `keyColumns` |
| Loss | Order numbers extracted by the scenario (default name `orderId`, up to 5000) exist in `orderIdColumn` |

- Register a connection per site. Each data product is read through the connection matching its `site`.
- With a token source, client ID and secret name, tokens are obtained with client credentials and renewed before expiry.
  In droneshop, the client `openmetadata-trino` in each site's Keycloak (realm `sso`) can be used. Set the secrets in
  `GANGI_SECRET_TRINO_A`, `_B` and `_C`.
- If a table cannot be read, the result is "cannot evaluate", not a failure.
- Table times are treated as UTC. Counts include writes from outside the test.
- Data products that are only Kafka topics cannot be evaluated yet.
- Authentication values are given as `${secret.name}` (environment variable `GANGI_SECRET_name`).
