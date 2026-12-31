# Quest Generator

The building blocks and scaffolding for quests and quest chains in Hytale. Quest Generator doesn't tell a story of its own: it gives quest packs and server operators the parts (steps that listen to what players do, gates that wait for the right moment, actions that set the scene, links from one quest to the next) and does the running: the Quest Log, progress saved across restarts, rewards, cleanup, and fixes for operators.

Quests are data files. A mod ships them, or an operator builds them in the game with the quest constructor (`/quest construct`).

## Requirements

- A Hytale server (or singleplayer), **0.8.3** (Update 8). QuestGenerator 1.0.x is for 0.7.7.
- **CommandDeck 1.4.1** or later (conditions, commands, loot rules and the event bus).
- **Generous Operator 1.1.0** or later (rewards and treasure chests).
- **Mod Settings Manager 1.0.2** or later (settings).
- Optional: **BuffEffects 1.0.1** or later (boons), **Hal's Mapper 1.0** or later (places, routes, map markers, cave treasure), **SpellCrafter 1.0.1** or later (quests about casting), **CustomAffordances 1.0** or later (custom actions on blocks).

## Install

Put the Quest Generator jar and its required mods in the server's `mods` folder (singleplayer: `%APPDATA%\Hytale\UserData\Mods\`), start the server, and type `/quest`.

## Use

- `/quest` opens your Quest Log: active, completed, noticed and offered quests, the server's own quests, and, when the server turns them on, mods' showcase quests (QuestGenerator's samples among them). Track up to three on screen.
- `/quest help` lists the commands. Operators (permission `hledjolf.questgenerator.operator`) can start, stop and reset quests for players, place quest givers, and reload the quest files. Operator actions go in `quests.log`, in the mod's data folder.
- `/quest construct` opens the quest constructor (permission `hledjolf.questgenerator.constructor`): Scavenge, Errand and Epic templates (and any other mod's, such as Hal's Mapper's Treasure Map), Try it, and Save to the server's own quests.
- Settings (Showcase quests, Hints, Map markers) are in Mod Settings Manager's window.

## For mod authors

Ship quests in your own mod as JSON files under `questgenerator/quests/` in your jar. Without Quest Generator installed they're never read, so there's no hard dependency. A pack that's only data can be an asset pack. Rewards are Generous Operator kits. Mods with their own mechanics can use the API in `questgenerator.api` (`QuestGeneratorApi`): read quest state, raise signals, start quests, register places (from 1.4 of the API, the same one once in each world), supply the day's occasions, and (from 1.2) list a player's active quests and advance a stuck step for an operator's window (a choice step by one of its options).

Each quest file is checked when it loads; a mistake refuses that quest, with a log line naming the file, the quest and the problem.

## Building from source

Needs a JDK 25 that Gradle can find, and the Hytale server jar (default: the launcher's install under `%APPDATA%`; set `hytaleServerJar=<path>` in `~/.gradle/gradle.properties` to use another). The jars of CommandDeck, Generous Operator, BuffEffects and Hal's Mapper's API are compile-only; set `commandDeckJar`, `generousOperatorJar`, `buffEffectsJar` and `halsMapperApiJar` the same way.

```
gradlew build
```

The plugin jar is written to `build/mods/`. `core/` is game-agnostic Java 17; `adapters/hytale/` is the Hytale plugin, with the core merged in.

## Game APIs used

**Hytale** (server 0.8.3):
- **Plugins and events:** `server.core.plugin` (`JavaPlugin`, `PluginManager`); `server.core.event.events` (`BootEvent`, `PlayerReadyEvent`, `PlayerDisconnectEvent`, `PlayerChatEvent`, `AddPlayerToWorldEvent`).
- **ECS events:** `server.core.event.events.ecs` (`BreakBlockEvent`, `PlaceBlockEvent`, `UseBlockEvent.Post`, `UseEntityEvent.Post`, `CraftRecipeEvent.Post`, `InventoryChangeEvent`, `DiscoverZoneEvent.Display`).
- **Damage and projectiles:** `server.core.modules.entity.damage` (`Damage`, `DamageCause`, `DamageEventSystem`, `KillFeedEvent`); `server.core.modules.projectile.event.ProjectileLaunchEvent`.
- **Entities and inventories:** `server.core.modules.entity` (item entities, `DespawnComponent`, `PreventPickup`, `PreventItemMerging`, `TransformComponent`); `server.core.inventory` (`InventoryComponent`, `ItemContainer`, `ItemStack` metadata).
- **NPCs, worlds and text:** `server.npc` (`NPCPlugin.spawnNPC`, `NPCComponent`); `server.core.HytaleServer` (its task scheduler); `server.core.universe` (worlds, players, spawn provider, heightmaps, `WorldTimeResource`); `server.core.modules.i18n`; `server.core.command`; `server.spawning.spawnmarkers` (spawners).
- **Under `builtin`:** `builtin.tagset` (`TagSetPlugin`, `NPCGroup`: groups of creatures) and `builtin.gameflags` (`GameFlagsResource`: the game's own flags).

**Other mods:** CommandDeck 1.4.1 (`hledjolf.conditions.api`, `hledjolf.events.api`, `hledjolf.loot.api`); Generous Operator 1.1 (`generousoperator.api`); BuffEffects 1.0.1 (`buffeffects.api`, optional); Hal's Mapper's `halsmapper.places` 1.0 (optional).

## License

MIT (see `LICENSE`). Bundling it in a modpack is fine: keep the license with it.
