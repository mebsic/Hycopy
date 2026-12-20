Limbo is a standalone Minecraft 1.8 backend. Velocity uses ViaVersion to translate for newer clients.

## Upload the End world

Upload the extracted Java 1.8.x End world to `docker/development/maps/limbo/` on the VPS. Put `level.dat` at the root and keep the End region files under `DIM1/region/`. On startup, the build server copies these files into its world volume when the `limbo` directory is absent.

## Import and publish

1. Connect to the build server with `/build`. On first import, run `/mv import limbo THE_END`, then use `/mv tp limbo` to enter the world. [Multiverse 2 command reference](https://github.com/Multiverse/Multiverse-Core/wiki/Command-Reference#import-command) · [Environment names](https://github.com/Multiverse/Multiverse-Core/wiki/World-Properties#environment)
2. Stand where players should arrive, face the right direction, and run `/edit LIMBO`. Click **Limbo Spawn** to save your position and facing to the `limbo` document in MongoDB's `maps` collection and publish the world.
3. After the **Done!** confirmation, run `docker compose restart limbo`. Startup requires the published world and all five saved spawn values (`x`, `y`, `z`, `yaw`, and `pitch`).

## Edit the map

- **Limbo Spawn** saves your position and facing and publishes the world.
- **Save Map** publishes the updated world using the saved spawn.
- **Locations** shows the saved coordinates. Left-click **Limbo Spawn** to teleport there or right-click it to delete the saved spawn. Set a new spawn before restarting Limbo after a deletion.
- **Close** dismisses the editor.

Both save buttons export `level.dat` and `DIM1/region/` to `docker/production/maps/limbo/`.

## Player behavior

Players moved to Limbo after five minutes of lobby inactivity see an AFK notice and a persistent title. Moving returns them to an available lobby. Players who enter with `/limbo` can explore the room and use `/lobby` to return. Each player keeps their own skin, has the room to themselves, and sees only their own name in the Tab list. Player chat is disabled, and `/limbo` shows help while inside.

Limbo uses the End sky and stays at midnight. Players enter in Survival mode in a read-only world with no mob spawning.
