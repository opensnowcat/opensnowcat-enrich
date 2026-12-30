# Health probe

Enrich can start an HTTP server with liveness and readiness endpoints, for example for Kubernetes
probes. It works with every input (Pub/Sub, Kinesis, Kafka, NSQ and the file input). It is off by
default.

## Configuration

Add this to the `monitoring` section of the config file:

```hocon
"monitoring": {
  "healthProbe": {
    "enabled": true
    "port": 8000
    "unhealthyAfter": "5 minutes"
  }
}
```

| Field            | Default     | Description                                                                                       |
|------------------|-------------|---------------------------------------------------------------------------------------------------|
| `enabled`        | `false`     | Start the HTTP server.                                                                            |
| `port`           | `8000`      | Port the server listens on, on all interfaces.                                                    |
| `unhealthyAfter` | `5 minutes` | `/health/live` fails when records are in flight and nothing has been checkpointed for this long. |

## Endpoints

### `GET /health/ready`

- `503` while enrich starts: the server starts before the enrichment assets are downloaded and the
  enrichments are initialised.
- `200` after the enrich stream has started.

### `GET /health/live`

Enrich counts chunks of records as they are taken from the input and as they are checkpointed. A
chunk is in flight between those two points.

- `200` when nothing is in flight. An idle input never fails the probe.
- `200` when chunks are in flight and a chunk was checkpointed within `unhealthyAfter`.
- `503` when chunks are in flight and no chunk has been checkpointed for `unhealthyAfter`. Enrich
  logs a warning with the number of chunks in flight each time the probe fails.

The tracking is done once per chunk, not once per event.

## What the probe detects

The liveness probe fails when the process is running but has stopped making progress on records it
has already read. For example:

- a write to the good, bad or PII output that never completes
- a checkpoint that never completes
- GC pauses so long that no chunk is checkpointed within `unhealthyAfter` (if the JVM is too busy to
  answer the probe at all, the probe request times out, which Kubernetes also counts as a failure)

Processing that is slow but still checkpoints a chunk within `unhealthyAfter` is reported as healthy.

## What the probe does not detect

- **The input stops returning records while a backlog exists.** In that case nothing is in flight,
  so the probe reports healthy. Enrich cannot tell this apart from an idle input without knowing the
  backlog. Monitor the backlog outside the process instead, for example the age of the oldest
  unacknowledged message on a Pub/Sub subscription, the iterator age on a Kinesis stream, or the
  consumer lag on a Kafka topic.
- **Failures that already stop the process.** If the input or an output raises an error, the stream
  fails and the process exits, as before.

## Kubernetes example

```yaml
readinessProbe:
  httpGet:
    path: /health/ready
    port: 8000
  periodSeconds: 10
livenessProbe:
  httpGet:
    path: /health/live
    port: 8000
  periodSeconds: 30
  failureThreshold: 3
```

The liveness endpoint returns `200` during startup, so a slow asset download does not cause a
restart.
