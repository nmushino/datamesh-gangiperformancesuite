# 1. Getting started

[日本語](01-start.md) | **English**

[Contents](README.en.md) | [Registering domains →](02-domains.en.md)

## Start the app

On a machine with Podman, run this in the repository (on macOS, run `podman machine start` first).

```bash
GANGI_DUMMIES=shop deploy/podman.sh up
```

| Screen | URL |
|---|---|
| Gangi | http://localhost:8089 |
| Practice dummy shop | http://localhost:8088 |

Stop with `deploy/podman.sh down`. Data is kept. For OpenShift, see [Setup and operation](../setup.en.md).
Switch the language with **EN** in the header.

## Dashboard

The first screen. Click the logo at the top left to return at any time.

![Dashboard](images/en/dashboard.png)

| Area | Contents |
|---|---|
| Top bar | The running test, or a button to run one |
| Counts | Registered domains, scenarios, reports, scheduled runs |
| Latest result | Pass or fail, comfortable user count, difference from the previous run with the same setup |
| Trend | How the comfortable user count changes. Click a point to open the report. A red × means failed |
| Getting started | What to do next and what is already done |

## Header

| Item | Contents |
|---|---|
| Menu | Domains, New scenario, Pod monitoring, Run test, Running, Reports |
| JA / EN | Display language, saved in the browser |
| Bell | Notifications of scheduled runs and their reports (per browser). Tests you run by hand are not announced |
| Calendar | Scheduled runs |
| Gear | Settings |

---

[Contents](README.en.md) | [Registering domains →](02-domains.en.md)
