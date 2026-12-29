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

Register the connection used for AI reviews of reports. Choose one of these types.

| Type | URL | Example model |
|---|---|---|
| OpenAI-compatible API | up to `/v1` | `qwen4-35b-a3b` |
| Claude (Anthropic API) | `https://api.anthropic.com` | `claude-opus-5-6` |

When running on Podman, the API key can be typed into the "API key" field. On OpenShift, set the authorization header to
`${secret.name}`. A saved key is not shown. Running an AI review sends the report contents to that address.

![AI review connection](images/en/settings-ai.png)

## Test limits

Sets the largest user count the test screen accepts. When raising it, also check the load generator's maximum CPU in the report.

![Test limits](images/en/settings-limit.png)

## Report colours

Sets how far over the target turns red, and the mark for screens that took long to display. Pass or fail does not change.

![Report colours](images/en/settings-colors.png)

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
