## Player behavior

Players moved to Limbo after five minutes of lobby inactivity see an AFK notice and a persistent title. Moving returns them to an available lobby. Players who enter with `/limbo` can explore the room and use `/lobby` to return. Each player keeps their own skin, has the room to themselves, and sees only their own name in the Tab list. `/limbo` shows help while inside.

## Chat

Public chat is disabled in Limbo. Use `/msg`, `/reply`, or `/boop` to message friends, or `/immuted` to notify a friend while muted. Use `/pchat` to send one party message or `/chat party` to make party chat your active channel. `/chat all` switches back to the public channel. Staff can use `/staffchat` in Limbo.

## World and compatibility

Players enter in Survival mode in a read-only world with no mob spawning. The world clock stays at midnight.

Limbo runs on a standalone Minecraft 1.8 backend. Velocity uses ViaVersion to support newer clients.

## Player capacity

Limbo starts with a capacity of 100 players and rises to 105 at 90 players online. Capacity adjusts in steps of five as players join or leave, with 100 as the minimum.

## Upload the world

Upload the extracted Java 1.8.x world to `docker/development/maps/limbo/` on the VPS. Keep `level.dat` at the root and the region files in their original folders. On startup, the build server copies these files into its world volume when the `limbo` directory is absent.

## Import and publish

1. Connect to the build server with `/build`. Use Multiverse to import the world as `limbo`, then run `/mv tp limbo` to enter it. [Multiverse 2 import command](https://github.com/Multiverse/Multiverse-Core/wiki/Command-Reference#import-command)
2. Stand where players should arrive, face the right direction, and run `/edit LIMBO`. Click **Limbo Spawn** to save your position and facing to the `limbo` document in MongoDB's `maps` collection and publish the world.
3. After the **Done!** confirmation, run `docker compose restart limbo`. Startup requires the published world and all five saved spawn values (`x`, `y`, `z`, `yaw`, and `pitch`).

## Edit the map

- **Limbo Spawn** saves your position and facing and publishes the world.
- **Save Map** publishes the updated world using the saved spawn.
- **Locations** shows the saved coordinates. Left-click **Limbo Spawn** to teleport there or right-click it to delete the saved spawn. Set a new spawn before restarting Limbo after a deletion.
- **Close** dismisses the editor.

Both save buttons export `level.dat` and the edited dimension's region files to `docker/production/maps/limbo/`. Limbo detects the dimension from the published folder layout.
