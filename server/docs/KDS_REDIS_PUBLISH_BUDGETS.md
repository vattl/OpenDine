# KDS Redis publication budgets (WI-084 T03)

Multiple backend instances require Redis: keep `KDS_EVENT_BUS_REDIS_ENABLED=true` on every instance. A disabled transport supports only an explicitly single-instance deployment. This change does not disable Redis automatically during failure.

Spring selects `BoundedRedisKdsEventBus` as the primary `KdsCrossInstanceEventBus` for `KdsPushService`. The existing `KdsRedisEventBus` retains subscription recovery, instance identity, inbound self-filtering and listener ownership. The primary publisher delegates identity and listener registration to that subscriber; it preserves the channel and canonical message DTO. The legacy publisher method remains for compatibility tests; production consumers must inject the interface, never the legacy concrete publisher.

| Setting | Default | Startup bounds | Purpose |
|---|---:|---|---|
| `kds.event-bus.publish-queue-capacity` / `KDS_EVENT_BUS_PUBLISH_QUEUE_CAPACITY` | 256 | 1..65536 | Waiting realtime hints, beyond the one active publish |
| `kds.event-bus.publish-cooldown-ms` / `KDS_EVENT_BUS_PUBLISH_COOLDOWN_MS` | 5000 | 1..60000 ms | Suppress attempts after a failed publish; next event after cooldown retries |

These new settings resolve directly through Spring placeholders; no existing deployment configuration needs modification. Configuration properties take precedence over their environment fallback. Bounds are validated when enabled; disabled mode constructs no publisher executor and performs no bus serialization or Redis I/O.

The caller serializes a snapshot then submits it without waiting for Redis network I/O. One dedicated daemon worker publishes accepted snapshots in FIFO order. Queue admission never blocks and never runs Redis work on the caller. Full queue, serialization failure, active cooldown and shutdown drop realtime hints. Warnings are limited to one per 30 seconds per publisher across failure categories and omit payloads/exception details. There is no retry of a particular dropped hint; a later event retries transport after cooldown. Queued hints are also dropped during cooldown.

The queue bounds waiting task count, not serialized bytes. Caller serialization still costs CPU proportional to an existing envelope. One stuck Redis command can occupy the sole worker until the Redis client's own command timeout; this change does not guarantee cancellation of in-flight network I/O or shorten the shared client's timeout. Shutdown rejects future publications, clears waiting tasks and interrupts the worker; a client call that ignores interruption can remain until its own timeout. No extra workers are created to replace blocked calls.

Local committed WebSocket broadcasts remain on their existing path. Cloud MySQL events and `event_seq` remain authoritative; clients must recover missing hints using `changes` and, when the cursor expires, `bootstrap`. Redis Pub/Sub and this bounded queue do not guarantee durable remote delivery. Monitor Redis availability, subscription recovery, cross-instance event lag and dropped-hint warnings; use cursor recovery during outages. Synthetic latch tests establish caller isolation, bounded concurrency/queue and cooldown recovery, not production throughput, incident duration, or proof that Redis caused the reported overload.
