# Bulk setup

[日本語](bulk-setup.md) | **English**

[← Back to README](../README.en.md)

With many clusters, collect the information with a script and register it at once from "Settings" → "Bulk setup".

## What you need

- `oc` and Python 3 (`--copy` uses `pbcopy` on macOS)
- A kubeconfig already logged in with `oc login` for each cluster, one file per cluster
  (for example `KUBECONFIG=<path> oc login …`)
- To create monitoring accounts, permission to create ServiceAccounts, Roles and RoleBindings in the target projects

## 1. Write the config file

See [`examples/droneshop-setup.json`](../examples/droneshop-setup.json). Relative paths are resolved from the config file's location.

All Routes of a project become allowed hosts. Leave out screens you do not load-test by listing parts of Route names in `excludeRoutes` (the examples use `console`, `lakekeeper-ui`, `apicurioregistry` and `dataproducts-minio`). It can also be set per cluster. Trino endpoints are not affected.

When A, B and C share one cluster in separate namespaces (`quarkusdroneshop-demo-a`, `-b`, `-c`), use [`examples/droneshop-single-setup.json`](../examples/droneshop-single-setup.json).

```json
{
  "namespace": "quarkusdroneshop-demo",
  "clusters": [
    {
      "name": "A",
      "kubeconfig": "../kubeconfig-A",
      "exclude": ["pgo", "skupper-router"],
      "targets": [
        {"name": "web", "role": "app", "metricsPort": 8080}
      ]
    }
  ],
  "trino": [
    {"cluster": "A", "clientId": "openmetadata-trino", "clientSecret": "${secret.trino_a}"}
  ],
  "products": "droneshop-dataproducts.json"
}
```

| Item | Meaning |
|---|---|
| `namespace` | Project to monitor. Can also be set per cluster as `namespace` or `namespaces` |
| `clusters[].name` | Cluster name shown on screen |
| `clusters[].kubeconfig` | Path to that cluster's kubeconfig |
| `clusters[].local` | `true` for the cluster Gangi runs in (no connection is registered) |
| `clusters[].targets` | List only what to monitor. If omitted, all Deployments and StatefulSets. `role` (app / db / load / other); Quarkus metrics with `metricsPort`, `metricsPath` |
| `clusters[].exclude` | Names to leave out |
| `clusters[].routes` | Route names to register as domains. If omitted, all in the project |
| `excludeRoutes` | Routes whose name contains any of these are not registered as domains. Can also be set per cluster |
| `hosts` | Additional domains |
| `tokenDuration` | Token lifetime (default `720h`) |
| `trino[]` | Connection per site. The URL comes from the cluster's Route (`route`, default `dataproducts-trino`). `site` defaults to the cluster name |
| `trino[].clientId`, `clientSecret` | If given, the token source is built from the Keycloak Route (`keycloakNamespace`, `keycloakRoute`, `realm`; defaults `keycloak`, `keycloak`, `sso`). Write secrets as `${secret.name}`, never the value |
| `trino[].url`, `tokenUrl` | To specify directly instead of from Routes |
| `disks` | Disk monitoring, passed through as is |
| `products` | Data product definition file |

## 2. Dry run (changes nothing)

```bash
script/collect-setup.py examples/droneshop-setup.json --no-token > setup.json
```

This only reads the clusters. Check counts, monitored targets, domains and Trino connections in the output and `setup.json`.
A site reported as skipped because its connection is unknown does not have a Trino or Keycloak Route yet.
(The script's messages are in Japanese.) `setup.json` contains no tokens, but it has cluster URLs and the like, so do not commit it.

## 3. Real collection

```bash
script/collect-setup.py examples/droneshop-setup.json --setup-account --copy
```

When one cluster is split by namespace, pass the single-cluster config (run from the top of the repository).

```bash
script/collect-setup.py examples/droneshop-single-setup.json --setup-account --copy
```

| Option | Effect |
|---|---|
| `--setup-account` | Creates the monitoring account `gangi-monitor` in each cluster ([`deploy/external-monitor.yaml`](../deploy/external-monitor.yaml)). Asks you to type `yes` first |
| `--copy` | Copies the result to the clipboard. Required when it contains tokens; they are not printed or written to a file |
| `--no-token` | Does not create tokens. Already registered clusters with the same URL keep their tokens |

Clusters that cannot be read are skipped; their names are listed at the end and the script exits with an error.

## 4. Register on screen

1. Paste into the paste field under "Settings" → "Bulk setup" (or choose a file).
2. Check the list of additions and overwrites.
3. If there are new domains, tick the box confirming you have permission, then register.
4. If you use Trino secrets, set `GANGI_SECRET_<NAME>` (for example `GANGI_SECRET_TRINO_A`) and restart.

If you rebuild a cluster, load it again the same way. The same names are overwritten.
