# Running tests and reports

[日本語](testing.md) | **English**

[← Back to README](../README.en.md)

## Connections and data transfer

The report plots these against the number of virtual users:

- **Open connections:** connections the load generator holds open to the target ports, and requests awaiting a response.
  Connections are reused, so there are fewer of them than virtual users. The limit to one destination is the number of
  usable local ports (about 28,000 by default on Linux). Connections are recorded when running in a Linux container.
- **Data transfer:** size of the bodies sent and received (MB/s). Headers and encryption are not included, so real
  bandwidth use is higher.

## Load generation limit (reference)

In the environment below, **the estimated limit was about 49,000 virtual users**. At about 49,000 users the whole Podman machine
ran out of memory and Gangi was killed (OOM), with the Java process using about 3.5 GB. For stable runs, we recommend **up to 40,000 users**.

| Item | Value |
|---|---|
| OS | macOS 27.3.1 (26C91) |
| CPU | Apple M4 Pro |
| Podman machine | 6 CPU cores, 6 GB memory (shared with other containers) |
| Target | The practice dummy shop on the same machine (about 100 ms per request, 1000 handled at once) |
| Scenario | 3 steps (open page, order, check order); think time about 3.7-11 s, 0.8-2.3 s and 0.5-1.5 s |
| Ramp | 500 users about every 10 s |

- At 20,500 users: about 6,500 requests/s, p95 response about 0.14 s, about 700 open connections.
- 49,000 is calculated from the elapsed time and the ramp.
- The limit depends on the scenario (think time, response size), how fast the target answers and the memory available.
  Before a large run, step up gradually in your own environment.

### Memory is decided by connections waiting for an answer

Most memory goes to **connections waiting for the target to answer**, not to the number of virtual users. When the target
slows down, connections pile up and memory grows quickly. After the run above, the HttpClient buffer was reduced from 16 KB
to 4 KB (`deploy/Dockerfile`) and these values were measured. The target was a light test server in the same Pod; the
scenario and ramp were as above.

| Condition | Requests/s | Container memory |
|---|---|---|
| 20,000 users, about 0.1 s response | about 5,900 | about 0.6 GB (with 16 KB) |
| 50,000 users, about 0.1 s response | about 14,700 | about 1.2 GB (with 16 KB) |
| 20,000 users, about 5 s response | about 2,400 | about 2.3 GB (16 KB) → about 1.5 GB (4 KB) |

- Live objects were about 6.5 KB per virtual user, and about 40 KB (16 KB buffer) → 20 KB (4 KB) per waiting connection
  (rough figures).
- Each value was measured once, for a short time at each level. Holding 50,000 users for long, and OpenShift, are not verified.
- All values in this section were measured with one Pod. The limit with load agents has not been measured.
- At about 5 s response, 30,000 users still ran the machine (6 GB) out of memory with 4 KB.

A response that never ends (Server-Sent Events) is not waited for. Under load the connection is closed as soon as the response starts; a step that checks the body or extracts a value uses what arrives first.

## Running the preview in a browser screen

A scenario made with "Start recording" also keeps your clicks and input, apart from the traffic, and "Run in a browser screen" repeats
those actions on the screen. Passwords are not recorded; the value of the CSV column with the same name as the field is used. A field
where you typed the same value as in the first CSV row gets the value of the selected row. Editing steps does not change the actions,
and a merged scenario does not keep them. Scenarios imported from HAR or from an export have no actions, so their traffic is replayed.
Load tests always replay the traffic only.

## Maximum user limit

By default a test can use up to 2000 users. Change it (1 to 100000) under "Test limits" in Settings. The startup default is
`gangi.max-users` (environment variable `GANGI_MAX_USERS`). Raising the limit does not make one load generator Pod produce more
load: check that "max load generator CPU" in the report stays under 80%, and give the Pod more CPU and memory if it does not.

Raising the limit does not add capacity. If "load generator max CPU" goes above 80%, give the Pod more CPU and memory or add
[load agents](setup.en.md#using-load-agents-openshift). With workers, that CPU value is the busiest Pod's.

## Spike test

Checks that a sudden rush is handled and that the target recovers afterwards. It runs at the normal user count (start users),
jumps at once to the spike count (maximum users), then returns to the normal count.

- It passes when all three periods (normal, spike, after) meet the response time target and the error rate limit.
- The report shows whether the spike was handled and how long it took to settle within target after dropping back.
- So that recovery can be observed, "stop automatically when the error rate exceeds 10%" starts unticked.
- A duration or end time cannot be given.

## Test types

Choosing performance, limit or endurance on the test screen fills in the settings. To use different criteria for reads and
writes, set a target time per step in the scenario. An endurance test uses the same start and maximum users, for up to 24 hours.
If memory per Pod keeps growing in a test of 10 minutes or more with a constant user count, the report says so
(monitored targets must be registered).

## Finding the limit

Choosing to search for the limit measures in this order.

1. Raise users by random amounts until the goal (p90 or p95 response time, and error rate) is exceeded
2. Halve the range between that count and the one before until the difference reaches the "step" (default 5 users)
3. Measure again, moving up and down by the step from the previous result, and report the median and spread (default 3 rounds)
4. If requested, confirm by keeping that count for a long time

Before each round the load is lowered so the target recovers, and up to 5 seconds right after an increase are not judged.

- Use **at least 30 seconds at the same user count** (60 or more if possible). Shorter windows have few requests and results vary.
- The value applies to that scenario, data volume and Pod layout. For autoscaling targets, decide first whether to fix the Pod count.
- While searching you cannot change the user count by hand. You can stop.

## Mixing scenarios

Select several scenarios on the test screen and set their shares (100% in total, up to 10). Each time a virtual user repeats,
it picks a scenario by share. Actual shares and success/failure are shown in the report.

## Finish time

If you give a duration or end time, the time at each user count is chosen to fit, and the test ends at that time.
A limit search that runs out of time reports the result up to that point.

## Comparison and scheduled runs

When the same scenario has run twice or more, the report shows a comparison with the previous run. Items more than 10% worse
are marked as degraded. "Schedule" on a report runs the same conditions automatically on chosen days and times.
Schedules run only while Gangi Performance Suite is running; missed times are not run later. Orders and other operations are
really performed. Reports created by a schedule are marked in the list and in the report heading.

## Screen display time

If you tick "Also measure screen display time" on the test screen, the recording browser (headless) repeatedly performs the
scenario as one user while load is applied, and measures the following for each step that opens a page (needs the recorder
container). On the report's "By request" tab, the median and p90 / p95 (whichever is judged) of "Displayed" sit next to the
response times. "Screen display time details" below shows medians of these items per step and per user count.

| Item | Meaning |
|---|---|
| Response received | Until the HTML has been received |
| First paint | Until something is first painted (FCP) |
| Displayed | Until loading has finished and the largest element is painted (the later of load and LCP) |
| JavaScript execution | Time the browser spent running JavaScript |
| Received to displayed | "Displayed" minus "Response received" (of the medians). Includes loading images and other files, JavaScript and painting |

- Each run starts with no cache. Images, CSS and JavaScript are loaded.
- **Tests that measure it are judged by display time.** For each step, p90 / p95 of "Displayed" (steps that open a page) or of the
  response time (other steps) is compared with the target. The error rate condition is unchanged. The "comfortable limit" follows the same judgement.
- **Not measured in limit search** (the box cannot be ticked; judgement uses response time and error rate).
- **Values with fewer than 20 measurements for a step at a user count are marked "reference"**, and that step is judged by response time.
- A measurement is taken about every 5 to 10 seconds. For 20 or more, hold each user count for at least 3 minutes (longer in proportion to the number of mixed scenarios).
- Values are affected by the speed and load of the machine running the recorder.
- Orders and other operations are performed once more for every measurement.
- Requests that do not open a page (API calls) are not measured.

### Colours for values over target

In reports, response and display times are green within the target, orange when they exceed it by less than 50%, and red
by 50% or more (both with a background). In the details, "Received to displayed" turns red at 500 ms or more.
The 50% and 500 ms can be changed under "Report colours" on the settings screen (pass/fail does not change).

## Load generator check

During a test, TCP connect time to the target is measured every 3 seconds. The report summarizes the load generator's CPU,
changes in connect time and connection failures, folded away when there is no problem. It only covers up to the target's
entry point (router and so on).

## Trends

Shown in reports of tests with disk or Pod monitoring. For PVC usage it estimates the time to reach the limit (80% if unset);
for write volume and memory it looks at correlation with the user count. It needs at least 60 seconds and 6 data points.
Predictions are rough straight-line extrapolations.

## Trend against similar past tests

The report "Summary" lists similar past tests (up to 10) and how this run compares. No AI connection is needed.

| Similarity | Condition |
|---|---|
| Same conditions | Same scenario with the same test type, users, step duration, target, think time, mix and target URL |
| Other conditions | Same scenario with any of those different |
| Similar scenario | Same target host and at least 70% of the steps (method and path) in common |

- The trend is computed from **runs with the same conditions only**, and only with 3 or more of them. Others are listed for reference.
- "Worse" or "Better" means more than 10% from the median (0.5 points for error rate) and outside the past range.
- "Worsening in a row" means the two previous runs and this one each got worse.
- Items: comfortable users, response time p90 / p95, error rate, peak requests, peak CPU and memory usage.
- HTML and CSV exports do not include this table.

## AI review

Two connection types can be registered under "Settings": an OpenAI compatible API (URL up to `/v1`), or Claude
(`https://api.anthropic.com`, model such as `claude-opus-5-6`, API key). With Podman the key can be typed
into the settings screen (stored unencrypted in the `gangi-data` volume, readable by the owner only, never returned to the screen,
and sent only to the URL it was saved for). Elsewhere set `GANGI_SECRET_ANTHROPIC` and use `${secret.anthropic}`. The AI endpoint does not need to be registered as a domain. Report contents
are sent to Anthropic and usage is billed. On supported models a fallback to another model is requested if the answer is
declined. Not yet tried against the real Claude API.

Register an OpenAI-compatible API URL (up to `/v1`) and model name (for Qwen4, `qwen4-35b-a3b`) in "Settings", then create a
summary, issues and next actions from the report. Data is sent only when you press the button, and you can check what will be
sent (time series points, sample data, headers and bodies are not included).
It has not been verified against a real Qwen4 server. With the dummy shop, use `http://localhost:8088/v1`.
