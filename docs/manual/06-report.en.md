# 6. Reports

[日本語](06-report.md) | **English**

[← Running a test](05-test.en.md) | [Contents](README.en.md) | [Monitoring and data mesh →](07-monitoring.en.md)

## List

![Reports](images/en/reports.png)

- Click the start time to open a report.
- Change a name by typing and pressing "Register".
- Tick two and compare them, or delete the ones you do not need.
- Reports created by a schedule are marked.

## Reading a report

First look at **pass or fail** at the top right and the **comfortable limit** in the verdict.

![Report](images/en/report.png)

![Verdict](images/en/report-judge.png)

| Item | Meaning |
|---|---|
| Comfortable limit | The most users that stayed within the targets |
| Throughput ceiling | The highest requests per second |
| Users at which response time exceeds the target | The smallest count that exceeded it. "Not reached" means it never did |
| Users at which errors start | The count where the error rate reached the criterion |

Then look at the graphs to see how response time and throughput changed as users increased.

![Response time and users](images/en/report-graph.png)

When throughput stops growing although users increase, that is the processing limit.

For tests run with "Also measure screen display time", the "By request" tab shows the display median and p90 / p95 next to
the response times, with details below.

![Screen display time](images/en/report-render.png)

## Data arrival and consumer lag

Tests with a data arrival check show "Data arrival target (SLO)"; tests with consumer lag show it right below. With several
lag sources, one chart draws a line per source, and the table below gives values and verdicts per source, group and topic.
The limit line is drawn only when all sources have the same limit.

![Consumer lag](images/en/report-lag.png)

When there are similar past tests, the report also shows how this run compares with them.

### Tabs

| Tab | Contents |
|---|---|
| Summary | Verdict, graphs, monitoring, conditions |
| By request | Count and response time per step. Find the slow step |
| By load level | Results per user count |
| Assessment | Likely cause of the limit and Pod values |
| Errors | Error messages and counts |

![By request](images/en/report-requests.png)

![By load level](images/en/report-levels.png)

![Assessment](images/en/report-cause.png)

## Actions on a report

| Action | Effect |
|---|---|
| CSV / HTML / JUnit | Export to a file (file contents are in Japanese) |
| Test again | Opens the test screen with the same conditions (tick the permission box again) |
| Schedule | Runs the same conditions on chosen days and times |
| Report to compare with | Compares with the selected report |
| Delete this report | Cannot be undone |

AI review is available after registering a connection in [Settings](08-settings.en.md#ai-review-connection). Data is sent only when you press the button.

## Compare

Differences over 10% are marked worse or better. A warning appears when the conditions differ.

![Comparison](images/en/compare.png)

With monitored Pods, CPU, memory, heap and GC are also shown side by side.

![CPU comparison](images/en/compare-resource.png)

## Scheduled runs

![Scheduling](images/en/schedules.png)

1. Press "Schedule" on a report.
2. Choose days and a time.
3. Confirm that load may be applied automatically and press "Register".

Schedules run only while Gangi is running; missed times are not run later. Orders and other operations are really performed.

---

[← Running a test](05-test.en.md) | [Contents](README.en.md) | [Monitoring and data mesh →](07-monitoring.en.md)
