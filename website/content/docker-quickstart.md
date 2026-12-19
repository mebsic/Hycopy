Run Hycopy locally with Docker Compose. You will need Git, Docker with Compose, and a Java 25 JDK to build the plugins. Use `./gradlew` from the repository root; it supplies Gradle for you.

> **Before starting:** clone [mebsic/Hycopy](https://github.com/mebsic/Hycopy), create `.env` using the [environment template](/configuration#environment), and keep real credentials out of Git.

The commands below build and run the Minecraft network. They are separate from the documentation website.

## Quick Start

1. Build plugin jars:

   ```bash
   ./gradlew shadowAll
   ```

   This builds shaded jars and copies runtime plugin jars into `docker/development/plugins/`:
   - `Hycopy.jar`
   - `MurderMystery.jar`
   - `HycopyBuild.jar`
   - `HycopyProxy.jar`

2. Set secrets in `.env` (single source of truth for credentials).

3. Edit shared non-secret runtime settings in:

   ```text
   docker/production/config.json
   ```

4. Upload your [Limbo world](#limbo-world), then start the stack:

   ```bash
   docker compose up --build
   ```

5. Connect to:

   ```text
   localhost:25565
   ```

## Services and Ports

- `velocity` publishes `25565` to the host.
- `mongo` publishes `27017` to `${MONGO_BIND_IP:-127.0.0.1}` by default.
- `redis` is internal-only (no host port mapping in Compose).
- `control-panel` is internal-only (no host port mapping).
- `murder-mystery-hub`, `murder-mystery-game`, and `build` are backend services discovered by proxy from Mongo `server_registry` heartbeats.
- `build` uses `SERVER_ID=build`, so it registers in Mongo with `_id=build`.
- `limbo` is a standalone Minecraft 1.8 backend. It reads its spawn from MongoDB, and Velocity uses ViaVersion to translate for newer clients.

## Limbo World

1. Upload the extracted Java 1.8.x End world to `docker/development/maps/limbo/` on the VPS. Put `level.dat` at the root and keep the End region files under `DIM1/region/`. On startup, the build server copies these files into its world volume when the `limbo` directory is absent.
2. Connect to the build server with `/build`. On first import, run `/mv import limbo THE_END`, then use `/mv tp limbo` to enter the world. [Multiverse 2 command reference](https://github.com/Multiverse/Multiverse-Core/wiki/Command-Reference#import-command) · [Environment names](https://github.com/Multiverse/Multiverse-Core/wiki/World-Properties#environment)
3. Stand where players should arrive, face the right direction, and run `/edit LIMBO`. Click **Limbo Spawn** to publish `level.dat` and `DIM1/region/` to `docker/production/maps/limbo/` and save your position and facing to the `limbo` document in MongoDB's `maps` collection.
4. After the **Done!** confirmation, run `docker compose restart limbo`. Startup requires the published world and all five saved spawn values (`x`, `y`, `z`, `yaw`, and `pitch`).

For later edits, use **Save Map** to publish the updated world with the saved spawn. **Locations** lets you view the spawn and teleport to it.

Players moved to Limbo after five minutes of lobby inactivity see an AFK notice and a persistent title. Moving returns them to an available lobby. Players who enter with `/limbo` can explore the room and use `/lobby` to return. Each player keeps their own skin and has the room to themselves. Player chat is disabled, and `/limbo` shows help while inside.

Limbo uses the End sky and stays at midnight. Players enter in Survival mode in a read-only world with no mob spawning.

## Runtime Defaults

- Paper image build default:
  - `PAPER_VERSION=1.8.8`
- If that version cannot be resolved from the Paper API, bootstrap falls back to the latest available **1.8.x** version.
- Hub defaults:
  - `SERVER_MAX_PLAYERS=100`
- Build defaults:
  - `SERVER_MAX_PLAYERS=10`
- Game default in Compose:
  - `SERVER_MAX_PLAYERS=16`
