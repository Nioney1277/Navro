# Navro

[![Build](https://github.com/Nioney1277/Navro/actions/workflows/build.yml/badge.svg)](https://github.com/Nioney1277/Navro/actions/workflows/build.yml)
[![License](https://img.shields.io/github/license/Nioney1277/Navro?style=flat-square)](LICENSE)

Navro is a free and open-source predictive anticheat proxy for Minecraft: Bedrock Edition.
It simulates player movement, tracks the client-visible world and checks gameplay packets between players and the backend server.

## Features

- Movement simulation and collision prediction
- Lag compensation for world, entity and inventory state
- Movement, velocity, timer and interaction checks
- Configurable alerts, setbacks and punishments
- RakNet and NetherNet transports
- Backend integrations for Geyser, Nukkit and PocketMine-MP

## Getting started

Navro runs on Windows and Linux with **Java 21**.

1. Download a distribution ZIP from the [latest successful build](https://github.com/Nioney1277/Navro/actions/workflows/build.yml).
2. Extract the full archive and start Navro to generate its configuration.
3. Set your backend address in `plugins/Navro/network.yml`, then restart the proxy.
4. Connect to the proxy's listening address.

```yaml
frontend: raknet
listen: 0.0.0.0:19132
backend-transport: raknet
backend-address: 127.0.0.1:19133
backend-auth: auto
```

Start Navro from the extracted distribution:

```sh
# Linux
bin/navro-proxy
```

```powershell
# Windows
.\bin\navro-proxy.bat
```

Both `frontend` and `backend-transport` accept `raknet` or `nethernet`.
For a NetherNet backend, use its signaling URL as `backend-address`.
Use `backend-type: bds` when connecting to Bedrock Dedicated Server.
Keep the backend accessible through the proxy.

## Configuration

Configuration files are generated in `plugins/Navro/`.

| File | Purpose |
| --- | --- |
| `network.yml` | Listener, backend connection and transport settings |
| `config.yml` | Movement settings and command source |
| `punishments.yml` | Server-wide check selection, violation thresholds and actions |
| `messages.yml` | Alerts and command messages |

Enable or disable checks for the whole server in `punishments.yml`, then run `/navro reload`.
Only checks selected by at least one group's `checks` list run. To disable a check,
remove it from every matching group or clear its group's list:

```yaml
Punishments:
  Timer:
    checks: []
    commands: ["1:1 [alert]"]
```

Use `Punishments: {}` to disable all configurable checks. Clearing or omitting
`commands` disables punishment actions while keeping the selected checks active.
Selectors use case-insensitive substrings: `BadPackets` selects every variant;
`Timer` also selects `NegativeTimer`. `!` excludes matches in its own group only,
and `*` matches any characters. Another matching group can still enable a check.
The defaults exclude `NegativeTimer` from the Timer group and `VehiclePrediction`
from the Prediction group so their counters remain independent.

`Prediction` controls movement correction and dispatches its movement subchecks
(Phase, GroundSpoof, NoSlow, Velocity, Collisions, Horizonal and Vertical). Keep
that parent selected when enabling its subchecks. Removing one child does not
stop correction by its parent or other active checks. Removing `VehiclePrediction`
from all groups stops vehicle detection and its anticheat corrections. Protocol
validation, world synchronization and connection timeouts remain active.

Player commands:

- `/navro alert` — toggle alerts
- `/navro reload` — reload anticheat configuration
- `/navro debug` and `/navro debug2` — toggle diagnostic output
- `/navro proxyping [player]` — view connection timing

Backend integration sources are in [`backend/geyser`](backend/geyser), [`backend/nukkit`](backend/nukkit) and [`backend/pocketmine-mp`](backend/pocketmine-mp).

### PocketMine-MP-NG private NetherNet

For a proxy and backend on the same machine, install `NavroBackendBridge.phar` and set `private-nethernet.enabled: true` in the plugin's `config.yml`. Leave its signaling bind address on `127.0.0.1` and its signaling port at `19608`. If the bridge is the only NetherNet backend, disable the core's own `network.nethernet.enabled` listener.

Generate a signing key once from the proxy distribution directory:

```powershell
.\bin\navro-nethernet.exe -init-backend-signing-key .\keys\navro-backend.pem
```

Copy `navro-backend.pub.pem` into the PM bridge's data directory. Keep the matching private key in the proxy's `keys` directory. Set the following in `plugins/Navro/network.yml`:

```yaml
frontend: nethernet
listen: 0.0.0.0:19132
backend-transport: nethernet
backend-address: http://127.0.0.1:19608
backend-auth: pmmp-ng
backend-signing-key: keys/navro-backend.pem
```

Start PocketMine first, confirm it finishes enabling without a private listener error, then start Navro. Players connect to Navro on TCP `19132` for signaling and UDP `19210–19273` for ICE. The backend's TCP `19608` and its ICE range stay on loopback in this setup.

### Nukkit-MOT private NetherNet and bridge reload

Nukkit-MOT uses the same proxy network settings above. Install
`NavroBackendBridge.jar`, copy the public key into `plugins/NavroBridge/`, and enable
`private-nethernet.enabled` in that directory's `config.yml`. Keep the Nukkit core's
`network-settings.nethernet.enabled: true`; the Nukkit bridge reuses its native
NetherNet implementation. Use the same loopback signaling address and signing-key
configuration as the PocketMine setup above. If upgrading from the old registration
name, rename `plugins/NavroFireworkBridge/` to `plugins/NavroBridge/` before starting
the backend, preserving its configuration, alert preferences and public key.

On either backend, run `navro reload` from the backend console to reload the bridge's
`trusted-proxy-addresses`, `console-alerts` and `staff-chat-alerts`. The command
requires `navrobridge.reload`. Restart the backend to change private listener ports,
bind addresses or keys. In game, `/navro reload` continues to reload the proxy's
anticheat configuration when command bridging is negotiated.

### Geyser bridge extension

The optional extension in `backend/geyser/extension` adds Navro alerts and player management commands to Geyser. It targets **Geyser 2.12.1 build 1305 / Java 21** and uses Geyser internals to intercept the private bridge channel for trusted upstream peers. Rebuild and test it before changing Geyser versions.

Build with the matching Standalone JAR (the dependency is not included in the extension):

```sh
python backend/geyser/extension/build.py --geyser-jar /path/to/Geyser-Standalone.jar --skip-tests
```

Copy `backend/geyser/extension/build/NavroGeyserBridge.jar` into Geyser's `extensions/` directory, then restart Geyser. Its independent settings are generated at `extensions/navrobridge/config.yml`:

```yaml
trusted-proxy-addresses:
  - "127.0.0.1"
  - "::1"
console-alerts: true
staff-chat-alerts: true
```

Only add the numeric IP of an actual trusted Navro proxy. The extension checks the raw Bedrock transport peer, before any forwarded player address. Keep Geyser's Bedrock listener private and Xbox login validation enabled. It does not bypass login authentication. For Navro's signed RakNet identity forwarding, the existing `backend/geyser/navro-floodgate.patch` and `NavroForwardedLogin.java` are still required; this extension handles commands and alerts after login.

Use `commands.source: bridge` in Navro's `config.yml` for `/navro debug <player>`, `/navro debug2 [player]`, `/navro proxyping [player]`, and player `/navro reload`. With `commands.source: proxy`, those commands stay with the proxy. `/navro alert` mutes or unmutes Geyser staff alerts for the current connection. Geyser console `navro reload` reloads only the extension's trust and alert settings; removing a trusted IP detaches its existing bridge sessions. Existing mute choices survive this reload.

Permissions are `navrobridge.debug`, `navrobridge.proxyping`, `navrobridge.reload`, and `navrobridge.alerts`, registered with operator defaults on platforms that support operators. On Standalone, grant them using a compatible Geyser permissions extension. Staff chat alerts reach Geyser-connected players with the alert permission; Java-only staff are outside this extension's scope.

The extension advertises command and alert capabilities separately. It never sends native backend Tick or world-state synchronization messages. Checks requiring actual native backend ticks remain unavailable through this extension alone. The separate NetherNet inspection adapter is unchanged and does not gain this RakNet bridge handshake.

The extension emits no custom startup banner; Geyser may still print its own extension discovery and enable messages. Configuration errors and runtime alerts remain visible.

## Building

Install **JDK 21** and **Go 1.26**, then run:

```sh
# Linux
bash gradlew distZip
```

```powershell
# Windows
.\gradlew.bat distZip
```

Distribution ZIPs are written to `build/distributions/`.

## Credits

- [Nioney1277](https://github.com/Nioney1277)
- [GLOBEsg](https://github.com/globesg)
- [GhostNgEnd](https://github.com/GhostNgEnd)
- [huangyxHUTAO](https://github.com/huangyxHUTAO)
- [Theu5er](https://github.com/Theu5er)

## License

[MIT](LICENSE)
