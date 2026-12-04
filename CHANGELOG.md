# Changelog

## 1.0.1 (2026-12-04), Hytale 0.7.7

- A quest giver speaks under its own name in the dialogue window and chat, the same as its nameplate.
- Quest lights are white beams (the game's Lore_Note_Glow), at the centre of the block, in place of the purple squares. When Hal's Mapper's routes carry a trail, Easy lights the next six points of it as well.
- Constructor templates are data that any mod can ship (`questgenerator.templates`), and the constructor lists every installed mod's. The Hunt template is now **Scavenge** (Sample: Hunt is Sample: Scavenge). The Treasure template, Sample: Treasure and the treasure-z kits are gone: the Treasure Map is Hal's Mapper's, offered when it's installed. A draft saved from the old Treasure template opens as the Treasure Map, and waits, listed as needing Hal's Mapper, while it's missing.
- In the constructor, a step's reward can differ by mode, and a route step can light its way (a white beam and a map marker on the next checkpoint), in every mode or only some.
- **Showcase quests.** Any mod can ship short quests through its own features, and the Quest Log lists them in one tab, Showcase, by mod. QuestGenerator's samples are its showcase quests now, with a new one, "What's new in QuestGenerator 1.0.1". **They're off by default: to see the samples again, turn on "Showcase quests" in Mod Settings Manager,** for every mod or for some. A server that had changed the old Sample quests setting keeps its choice.
- A showcase quest may be about what several mods do together: it's listed under each of them, and greyed, naming what's missing, until they're all installed.
- **Four new samples:** Errand (carry a letter, and choose what to say), The follow-up (it remembers what you said, and hides a chest; Easy or Medium), Guard duty (spar with a boar, then make peace) and Camp clearing (with Hal's Mapper). Sample: Everyone together ends with a pile of logs that everyone adds to.
- Quests can now change an NPC into another kind and back, ask players to clear a spawner or to leave an area, and set the game's own flags. These were in the format, and did nothing.
- A quest condition `near`: within so many blocks of a place, usable for "stay here for ten seconds". A spot set off across the ground from a player or a place is on ground you can walk to.
- The server log says when a quest uses an action this version doesn't carry out yet.
- A quest item isn't given twice to someone who already holds it.
- A player never has two runs of the same quest at once, however it's started: from the Quest Log, by a giver, by a command, by another quest, or after a restart.
- **Light markers for quests are still under construction.**
- **Known limit:** Sample: Camp clearing usually can't find a camp yet, even when you're standing in one. The quest then ends by itself, and can be started again.
- A mod can retire a quest: it's never offered again, players in the middle of it finish, and its id keeps working.
- For other mods: quest and step endings on CommandDeck's event bus (with CommandDeck 1.4), and two conditions, `questgenerator.quest` and `questgenerator.step`, for any mod's rules.
- `java -jar QuestGenerator-1.0.1.jar <a mod>` checks a mod's quest files without the game.
- For quest authors: an authoring guide, the format reference, a JSON Schema brought up to date with the reader, and two example quest packs that load as they are, in the repository's `docs/`.

## 1.0.0 (2026-11-19), Hytale 0.7.7

First release.
- The quest engine: quests from any mod's data files, checked when they load, run on the server and saved across restarts.
- The quest format 1.0 (`questgenerator.quests`), with a JSON Schema. Files written to the draft (`"format_version": "0.1"`) load unchanged.
- The Quest Log (/quest): active, completed and noticed quests, server quests and samples, with history, hints and timers. Up to three quests on screen in Hytale's objective tracker.
- "New Quest" and "Quest Complete" banners, with a chat line too.
- Steps for gathering, crafting, breaking, placing, using, handing over, killing, damage, dying, reaching and leaving places, discovering zones, portals, shooting, waiting, words in chat and choices; gates for time, weather, moon, zone, gear, health, movement and light (through CommandDeck 1.3).
- Quest givers with a dialogue window.
- Shared quests with a tally and a leaderboard.
- Rewards through Generous Operator 1.1, with its trust and power checks; treasure chests filled with their kit, or the kit given to whoever opens the chest first.
- Boons (with BuffEffects 1.0.1): short reward buffs, including a lantern light and a celebration glow.
- Treasure hunts on Easy (follow the lights) and Medium (coordinates only); with Hal's Mapper, in a real cave at the end of a route.
- Ten sample quests, switched off together in the settings.
- The quest constructor (/quest construct, operators): Hunt, Treasure, Errand and Epic templates, Try it, and Save to the server's own quests.
- Settings in Mod Settings Manager: sample quests, hints, map markers.
