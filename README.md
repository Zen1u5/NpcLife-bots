# NPCLife

Paper 1.21.11 plugin that spawns player-style Citizens NPCs with random names and randomly selected skins from a configurable skin pool. NPCs wander to random safe surface positions inside the selected X/Z area.

## Requirements
- Paper 1.21.11
- Java 21
- Citizens installed on the server

## Build
GitHub Actions builds automatically on pushes to `main`. You can also run:
`mvn clean package`

JAR output: `target/NPCLife-1.0.0.jar`

## Install
1. Install Citizens on the server.
2. Put `NPCLife-1.0.0.jar` in `plugins/`.
3. Start the server once.
4. Edit `plugins/NPCLife/config.yml` to customize the skin pool.
5. Restart the server.

## Commands
- `/npclife wand` — gives a blaze-rod selection wand
- Left-click a block with the wand — set position 1
- Right-click a block with the wand — set position 2
- `/npclife spawn <amount>` — spawn NPCs in the selected X/Z area
- `/npclife pause` — pause wandering
- `/npclife resume` — resume wandering
- `/npclife remove` — remove your NPC group

Requires `npclife.admin` (operators receive it by default).

## Skins
NPC names are generated randomly. Their skins are chosen randomly from `skin-pool` in `config.yml`. Citizens fetches the selected account's skin texture, so use valid Minecraft account usernames and allow time for skin fetching/caching.

## Notes
- This is a first version: NPCs wander between random surface positions; they do not yet have complex jobs, conversations, door use, or social behaviours.
- Selection and NPC groups are kept in memory and reset on server restart.
- Start with a small number (5–10). Many player NPCs can create significant server load.
- The `amount` command currently gives a reminder to remove and respawn with a new count; use `/npclife remove` followed by `/npclife spawn <amount>`.
