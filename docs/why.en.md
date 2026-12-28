# Why we built it

[日本語](why.md) | **English**

[← Back to README](../README.en.md)

In a data mesh, each domain publishes its data as a product that other domains and sites consume.
What you want to confirm under load is not only that screens respond quickly. It is that **even when orders grow,
data reaches downstream without gaps or duplicates, within the time you set.** Even if every response succeeds,
a downstream table that is not updated is an outage for its users.

As far as we looked, we found no load testing tool that checks this out of the box.
So we built Gangi with the following ideas.

## Evaluate data products too

During and after the load, data product tables are read with Trino to check propagation delay, added rows, duplicates
and missing orders. Arrival time can also be measured through a consumer API. If any criterion is not met, the test fails.
([Data product evaluation](data-mesh.en.md#data-product-evaluation-trino), [Data arrival check](data-mesh.en.md#data-arrival-check-data-product-slo))

## Evaluate architectures that span sites

When sites and domains are separated, problems appear at the boundaries. Gangi connects to the Trino of each site and
checks the time to pass intermediate points, consumer lag and impact on other domains within the same test.
([Checks across sites and domains](data-mesh.en.md#checks-across-sites-and-domains))

## The same on Podman and on OpenShift

We wanted to build scenarios and run small checks locally, and run production-like tests on a cluster.
There are load testing tools for Kubernetes, but we valued being able to use the same form locally.
Gangi is the same app as a Podman Pod on your machine and on OpenShift in a cluster.

## Load and monitoring in one report

"It got slow" does not tell you what to fix. Gangi records Pod CPU, memory and restarts across clusters, Quarkus
Micrometer metrics (heap, GC, threads, HTTP) and disk usage, and shows them next to the number of users.

## Record with Playwright, build scenarios on screen

Load testing often stalls on the effort of writing scenarios. Record by operating the screen, or import a HAR taken
with Playwright or another tool, and it becomes a scenario. Carrying login tokens and hidden values, CSV data and
mixing scenarios are all configured on screen. No scripts are needed.
No browser runs during load; the recorded HTTP traffic is replayed.

## Anyone can reach the same conclusion

Reading response time graphs takes experience, and conclusions vary between people. Gangi first shows pass/fail against
the criteria and "how many users it can serve comfortably". It also shows the likely cause of the limit, whether the
load generator and network had problems, and a comparison with earlier runs, so you can judge whether to trust the result.

## Scheduling is easy

Performance is not something you measure once. It changes little by little with app updates and growing data. Setting up
a separate scheduler or pipeline to measure regularly tends to be too much work to keep up. In Gangi, choose "Schedule"
on a report, pick days and a time, and the same test repeats automatically. Results can be compared with earlier ones,
so you notice degradation early. Schedules run only while Gangi is running.
([Comparison and scheduled runs](testing.en.md#comparison-and-scheduled-runs))
