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
| `config.yml` | Checks, movement settings and commands |
| `punishments.yml` | Violation thresholds and punishment actions |
| `messages.yml` | Alerts and command messages |

Player commands:

- `/navro alert` — toggle alerts
- `/navro reload` — reload anticheat configuration
- `/navro debug` and `/navro debug2` — toggle diagnostic output
- `/navro proxyping [player]` — view connection timing

Backend integration sources are in [`backend/geyser`](backend/geyser), [`backend/nukkit`](backend/nukkit) and [`backend/pocketmine-mp`](backend/pocketmine-mp).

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

- [Boar](https://github.com/opencollab-incubator/Boar)
- [GeyserMC](https://github.com/GeyserMC/Geyser)
- [CloudburstMC Protocol](https://github.com/CloudburstMC/Protocol)
- [Mojang Bedrock Protocol Docs](https://github.com/Mojang/bedrock-protocol-docs)
- [Nioney1277](https://github.com/Nioney1277)
- [GLOBEsg](https://github.com/globesg)
- [GhostNgEnd](https://github.com/GhostNgEnd)
- [huangyxHUTAO](https://github.com/huangyxHUTAO)
- [Theu5er](https://github.com/Theu5er)

## License

[MIT](LICENSE)
