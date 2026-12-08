# TestServers definitions

Docker integration tests are driven by **run profiles** (ordered chains) of **test sets** (multi-stage scripts). One profile run uses **one cold boot per target**; later test sets in the profile reuse the same JVM (`warm-continue`).

## Layout

| Path | Role |
|------|------|
| `markers/` | Reusable log substring libraries |
| `sets/` | One test set per file (`smoke-zip`, `smoke-7z`, `git-mode`, …) |
| `profiles/` | Ordered test sets + session policy |

## CLI

```bash
./gradlew testServers "-Pchronos.testServers.args=--profile default"
./gradlew testServers "-Pchronos.testServers.args=--profile smoke-only --only fabric-1.21.4"
```

- **`default`**: `smoke-zip`, then `smoke-7z`, then `git-mode` on the same server session.
- **`smoke-only`**: zip speedtest only (legacy-style single test set).