# KDS Redis event transport

KDS-CA-1.3 remains authoritative: cloud owns identity, committed business state,
commands and event cursors. Redis Pub/Sub distributes committed envelopes between
cloud server instances; it is not a business database or durable event log.

`kds.event-bus.redis-enabled` reads `KDS_EVENT_BUS_REDIS_ENABLED` and defaults to
`true`. Keep it true on **every instance** when running multiple cloud servers,
and configure their shared Redis connection through the existing Spring Redis
settings. Otherwise clients attached to other instances miss realtime broadcasts;
durable changes/bootstrap cursor recovery remains available but does not replace
cross-instance realtime delivery.

For an explicitly **single-instance** local/development deployment without Redis,
set `KDS_EVENT_BUS_REDIS_ENABLED=false` in that process environment and restart the
server. This skips construction/initialization of the KDS Redis listener and skips
KDS bus serialization and publication. Cloud after-commit broadcasts to the local
WebSocket hub continue. This flag applies only to the KDS bus; other Redis users
in the application retain their own configuration and requirements. The checked-in
example retains true; actual deployment `.env` files are not changed automatically.

When enabled, Spring Data Redis 2.3.2 starts subscriptions asynchronously. The
`lifecycle started (subscription recovery enabled)` application log confirms
lifecycle initialization, **not a successful Redis connection**. A Redis connection
failure retains the container and its library-managed retry (default 5000 ms), so
restoring Redis allows subscriptions to recover without restarting the server.
Do not silence reconnect logs or use false as automatic multi-instance failover.
Check Redis reachability/configuration and subscription recovery on each instance.

A synchronous listener setup/start exception destroys the partially initialized
container and logs that cross-instance subscription is unavailable. Local hub
delivery survives; repair the startup configuration and restart the application.
Shutdown destroys the owned container, stopping subscriptions and releasing its
managed resources. Shared Spring Redis connection factories/templates remain
Spring-owned and are never destroyed by this bus.

Repeated reconnect warnings establish Redis unavailability, not the root cause of
whole-server CPU saturation or cashier disconnection. Correlate process CPU/thread
profiles, request/DB pool latency and incident timing before attributing overload.
No production environment, database or KDS device was used by WI-084 local tests.
