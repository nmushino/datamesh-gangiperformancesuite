# 8. Settings

[日本語](08-settings.md) | **English**

[← Monitoring and data mesh](07-monitoring.en.md) | [Contents](README.en.md)

Open it with the gear at the top right.

![Settings](images/en/settings.png)

## Clusters to monitor

Register a cluster to monitor Pods in a cluster Gangi does not run in.

1. Apply `deploy/external-monitor.yaml` to the monitored cluster.
2. Get the API URL, token and CA certificate with the commands shown on screen.
3. Enter them with a cluster name and press "Save".

Saved tokens are not shown. When one expires, enter it again under the same name.

## AI review connection

Register an OpenAI-compatible API URL (up to `/v1`) and model name to create AI reviews from reports.

![AI review connection](images/en/settings-ai.png)

## Data mesh features

Clear the box if the target is not a data mesh. Related sections are hidden and not checked. Registrations are kept.

![Data mesh features](images/en/settings-mesh.png)

## Bulk setup

With many clusters, register what a script collected all at once ([Bulk setup](../bulk-setup.en.md)).

![Bulk setup](images/en/settings-bulk.png)

## Reset

Deletes registrations and results at once. **It cannot be undone.** Export the scenarios you want to keep first.

![Reset](images/en/settings-reset.png)

Monitored clusters, Trino and AI connections, and domains given at startup are kept.

---

[← Monitoring and data mesh](07-monitoring.en.md) | [Contents](README.en.md)
