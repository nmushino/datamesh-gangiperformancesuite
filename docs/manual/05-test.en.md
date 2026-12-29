# 5. Running a test

[日本語](05-test.md) | **English**

[← Preview](04-preview.en.md) | [Contents](README.en.md) | [Reports →](06-report.en.md)

Open "Run test" in the menu, or in the scenario list.

![Run test](images/en/test.png)

## 1. Choose scenarios

With "Choose domains and scenarios", pick domains and then scenarios.

![Choosing domains](images/en/test-pick.png)

With several, set their shares (100% in total) to mix them.

## 2. Choose a test type

| Type | What you learn |
|---|---|
| Performance test | Whether the criteria are met at the target user count |
| Limit test | How many users can be served within the criteria |
| Endurance test | Whether memory keeps growing over a long run |
| [Spike test](../testing.en.md#spike-test) | Whether a sudden rush is handled and it recovers afterwards |

Pressing one fills in the settings below. You can change them.

## 3. Set the load profile

![Load profile](images/en/test-load.png)

| Item | Meaning |
|---|---|
| Start / max users | Initial count and ceiling |
| Users added each time (min / max) | Added by a random amount in this range |
| Hold time at the same count (s) | Length of each judged interval. 30 s or more when searching for the limit |
| Use think time | When off, the next request is sent as soon as a response arrives |
| Duration / end time | If given, the hold time is chosen to fit |
| Also measure screen display time | Runs one browser user during load to measure [display time](../testing.en.md#screen-display-time) (not available in limit search) |

The right side previews how users increase and when the test ends.

![Load preview](images/en/test-plan.png)

## 4. Set the pass criteria

![Pass criteria](images/en/test-goal.png)

Set the response time criterion (p95 or p90) and seconds, the error rate and the target user count. Data product evaluation
(optional) is chosen below these.

### Consumer lag (optional)

For a target that uses Kafka, the lag can be read every 3 seconds during the test, from a Kafka Exporter `/metrics` or a
Prometheus query URL. Add up to 5 sources, one per cluster, with "Add a source"; each has its own name, URL, part of the group
name and limit. The test fails if any source exceeds its limit.

![Consumer lag sources](images/en/test-lag.png)

For how a limit search proceeds, see [Finding the limit](../testing.en.md#finding-the-limit).

## 5. Start

Select the Pods to monitor, tick the box confirming you have permission for the target, and press "Start test".

The whole screen looks like this. Data mesh sections can be hidden in [Settings](08-settings.en.md#data-mesh-features).

![Whole test screen](images/en/test-full.png)

## While running

![Running](images/en/running.png)

| Control | Effect |
|---|---|
| Change the user count by hand → Set | Changes the number of virtual users |
| Hold at this count | Stops the automatic increase |
| Stop | Ends the test |

The test stops automatically when the error rate exceeds 10% (can be turned off under the pass criteria).
It keeps running if you close the screen. Return with "Running" in the menu.

---

[← Preview](04-preview.en.md) | [Contents](README.en.md) | [Reports →](06-report.en.md)
