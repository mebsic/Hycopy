Players connect through Velocity. Paper runs the hubs, games, and build worlds. Limbo runs as a standalone Minecraft 1.8 backend.

## The connection flow

![Velocity routes players to the Lobby, Games, Build Server, and Limbo. Redis handles match requests and events. Paper reports server heartbeats to MongoDB, and Limbo connects to MongoDB at startup. The Control Panel receives update requests from Velocity, reads player counts and scaling policies from MongoDB, and writes drain state there.](/assets/network.svg)

1. A Java Edition client connects to Velocity on port `25565`. ViaVersion supports newer clients.
2. Velocity discovers Paper servers through MongoDB's `server_registry` heartbeats. Limbo has a fixed entry in the Velocity configuration.
3. The proxy routes the player to a hub or an available game server. Players enter Limbo after five minutes of lobby inactivity or by running `/limbo`.
4. MongoDB stores profiles, map settings, and the server registry. Redis coordinates queues and events between servers.

## Project modules

| Module | Responsibility |
| --- | --- |
| `core` | Shared Paper services: profiles, ranks, punishments, menus, registry, and queues |
| `proxy` | Velocity routing, parties, friends, chat channels, maintenance, and update hooks |
| `murdermystery` | Murder Mystery hub and game logic |
| `build` | Map editing and world export tools |
| `limbo` | Standalone Minecraft 1.8 server for AFK players and `/limbo` visits |
| `website` | This documentation site |

## Runtime services

The Docker stack includes MongoDB, Redis, the internal control-panel service, and the Minecraft servers. Only Velocity needs to receive player connections. MongoDB binds to localhost by default; Redis and the control panel have no host port mapping in Compose.

### Control Panel and MongoDB

Lobby and game servers report player counts in their `server_registry` heartbeats. The Control Panel uses those counts and MongoDB policies in `autoscale` to decide how many lobby and game containers Docker Compose should run.

When scaling down, the Control Panel writes a drain record to `autoscale`. Velocity reads it and stops sending new players to that server. The Control Panel removes the container once it empties or the drain times out.

Velocity also forwards `/update` requests to the Control Panel, which syncs plugin jars and applies the configured rollout mode.

### Redis coordination

Velocity and Paper use Redis for matchmaking requests and pub/sub events such as punishment updates. Docker Compose waits for Redis and MongoDB to be healthy before starting the Control Panel.

See [Quickstart](/docker-quickstart) for ports and [Deployment](/deployment) for startup dependencies.

## World templates and data

Map templates are stored under `docker/production/maps/<gameKey>/<worldDirectory>/`. Map settings live in MongoDB. Paper entrypoints resolve the selected map and copy or link its world template into the container's data directory.

The build server can export templates to both production and development map directories. See [Templates](/map-templates) for the complete workflow.
