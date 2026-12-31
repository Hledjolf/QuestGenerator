# Changelog

## 1.2.2 (2026-12-30), Hytale 0.8.3

- **Quests can be played in any world.** A quest belongs to the world it was started in: its blocks, NPCs, items on the ground, places, map markers and Hal's Mapper searches are there. Before, all of that went in the default world, so a quest started anywhere else couldn't find its own barrel.
- **On a server with more than one world, quests work for players in any of them.** The Quest Log and the constructor open and their buttons answer (the Quest Log froze both worlds for ten seconds at each click), using and talking to NPCs counts, and items are handed in from any world.
- A quest giver can be placed in any world (`/quest giver place <giver> here`), and leaves it when you send it back or remove it.
- Standing at a place's coordinates in another world no longer counts as being there, and the Quest Log names the world when your next place is in another one.
- A player who joins a quest for everyone after it began gets the map markers and lights that are up. Before, only those online when a step began got them. A quest's lights are also back after a restart.
- An action in a shared quest that is for some players only (`who`) does nothing when that's nobody. Before, it was done for everyone in the quest.
- An answer in a giver's dialogue does what it says even when the dialogue isn't about a quest. Before, its actions did nothing.
- `/quest start` says what's missing when a quest can't run on the server. Before, it started, and then waited for ever.
- A quest whose world is removed (an instance that closed) ends and says so when nothing left of it can be done. Before, it stayed in the Quest Log for good. One you can still finish goes on.
- When no place can be found for a quest, chat says so once, not twice.
- `/quest` with a player's name it can't find says it looked in every world, and suggests the nearest name online.
- A search with `near` starts from that alias, as the format says (it always started from the player).
- The condition `questgenerator.quest` with `is: available` answers in every world (a few seconds late at most outside the default one), and a condition about a spot or a creature (`block`, or another mod's) is answered in whichever world that is. Before, a quest that waited for one outside the default world could wait for ever.
- An NPC placed where nobody is near is kept track of. Before, `/quest giver place` said it couldn't be placed, a quest took it for lost, and it turned up later all the same: a second Guide, for one.
- Sample: Search and sift asks for six blocks of grey stone, so bones you already had no longer end it at once.
- **For quest writers:** a quest names no world, so the same quest runs in any, and `world-spawn` is the spawn of the world it was started in. To send players to another world, a location on another mod's registered place can say which one (`"anchor": "place", "place": "<mod>/<name>", "world": "<world>"`); a server with an older Quest Generator refuses that field. A place in your quest's own binding that names no world is in the quest's own world too (it was the default world).
- **For other mods: API 1.4.** The same named place can be registered once in each world, and taken away from one of them (`unregisterPlace` with a world). A quest uses the one in the world its player is in when it starts; where there's none, it can't be started, and the Quest Log says which world has it.
- **For Hearsay,** a mod of conversations that isn't out yet: a choice in one can open a quest's offer (`Hledjolf:QuestGenerator/offer`), and the talk goes on when the offer closes.

## 1.2.0 (2026-12-17), Hytale 0.8.3

- **For Hytale 0.8.3.**
- `place_block` at a location with a height in its offset (`[0, 4, 0]`) puts the block exactly there, in the air if that's where it is, as the format always said; an offset without a height still stands it on the ground.
- `quests.log` says when a kill doesn't count for a `kill` objective, and why.
- On a test server with a playtest index (Hal's Test Server's): the Non-Op Playtests tab lists the quests in its plans, with what to test first at the top and the rest grouped by mod; a new Op Playtests tab, for operators, does the same for operators' and two-player plans; and a quest in a plan says so ("This quest supports PlaytestGamified test ..."). Without an index, the tabs work as in 1.1.
- The Showcase and playtest tabs fold each mod's quests into a group you open with a click, and the tabs go on a second row when they don't fit.
- For operators: `/quest advance <player> <quest> [step]` moves a stuck player past a step, as if they had done it (`/quest step` is another name for it, and now takes no step when only one is active). A step waiting for an operator can be advanced, and a choice takes the option named, as `fight/won`. The run remembers it, the Quest Log says "a step was advanced by ...", and the step's event says who (`advanced_by`), so a playtest reads it as skipped, not passed. The quest's own end says `advanced: true`.
- **Any wild creature:** a quest's NPC can be `hytale:creature`, every animal and monster, the ones Hytale puts in no group (lobsters, crabs, bats, ghouls...) too, and not townsfolk, merchants or tamed animals. The list is data that any mod can add its own monsters to (`questgenerator/creatures/`). For operators, `/quest creatures` shows what counts.
- Sample: Fight counts any wild creature, lobsters among them (they didn't count before).
- Sample: Search and sift counts a search of its own barrel only, not of a block beside it.

## 1.1.0 (2026-12-14), Hytale 0.8.1

- **For Hytale 0.8.1 (Update 8).** It doesn't load on 0.7.7; a 0.7.7 server keeps QuestGenerator 1.0.1.
- **Needs CommandDeck 1.4.1 or later** (1.0.x took 1.3.0): quest steps that drop items, steps that wait on another mod's event, and the `block` condition come from it.
- Quest lights go out with their quest, and no longer pile up while it runs.
- Runs of a quest are numbered, in the Quest Log from the second one on ("Errand, run 2"), in the server's `quests.log`, and in the events for other mods (`run`).
- A quest that leads to one you're still on can't be started until you finish that one, and says so. If another quest starts one you're already on, it starts when your current run ends.
- Breaking or using a block counts whatever state it's in: a chest that has been opened is still that chest.
- **Start over:** a running quest has a Start over button in the Quest Log, and its giver offers it too. It asks once, takes the quest's items back and begins again. Rewards you already had from it aren't given twice. A quest can forbid it.
- **"I lost my ...":** a running quest has a button for each quest item you had, still need and no longer hold. Generous Operator gives it again, within its daily limit. On Easy, the first press looks where you lost it: a white beam marks it on the ground or in a chest nearby. Press again for a new one.
- A quest you're on says Continue in the Quest Log, not Start.
- An answer you type for a quest isn't sent to everyone's chat any more.
- Holding a quest's item out to the wrong NPC is answered: "This is not the ... you're looking for."
- For operators: `/quest stop all <player>` and `/quest reset all <player>`, and a quest name that's nearly right is answered with the nearest ones.
- An operator stopping a quest takes its quest items back, as Start over does, and forgetting a player's finished quests takes the ones they shared with everyone off their Completed tab too.
- The Quest Log shows a quest's lines from this run only (or its last one), not from every earlier run.
- Items a quest leaves on the ground for one player can be picked up by that player. They couldn't be picked up at all before.
- For operators: `/quest step <player> <quest> <step>` completes an active step of a player's run, and `/quest reissue <player> <quest> [item]` gives a quest item they lost again.
- NPCs a quest spawned are removed when it ends, whether or not the quest despawns them itself.
- A block a quest puts back when it's broken drops nothing while the quest is looking after it. Before, it could be broken again and again for its loot.
- Sample: Search and sift puts the first barrel back by the beam when it asks you to break it, if it was broken earlier.
- A quest whose block is lost with `if_lost: complete` now waits for an operator: the player is told the block is gone and to ask one, and the Quest Log says so. Before, it counted as done by itself.
- With CustomAffordances, a quest that asks for a custom action on a chest, door, coffin, bench or fire waits for a CustomAffordances that can bind those (it says "Needs a newer CustomAffordances").
- For quest authors: `check-quests.py` checks every condition CommandDeck answers against CommandDeck's own rules, and calls one that could never be true (a field of the wrong type, or one its type doesn't have) an error. The server warns about it at start-up too.
- For playtest servers: a "Non-Op Playtests" tab (a setting, off by default) lists every showcase quest a player can start without an operator, and runs a finished one again.
- A window that updates just as another opens can no longer disconnect the player.
- A new showcase quest, "What's new in QuestGenerator 1.1", and with CustomAffordances a new sample, "Sample: Search and sift": a quest's own search still finds something in a barrel you've emptied, in any barrel nearby, and in one you break.
- Every sample but Everyone together is listed in the Non-Op Playtests tab too.
- A block a quest placed goes away with the quest after it's been used or another mod has moved it, unless it's a chest that was opened.
- Sample: Camp clearing finds camps with Hal's Mapper 1.0.2 and later. With an older Hal's Mapper, it's listed as needing 1.0.2 and isn't offered.
- With Generous Operator 1.2, rewards and quest chests are sized for the quest's zone and difficulty, and the constructor notes a reward that pays more than its difficulty does.
- **For quest authors: quest format 1.2.** A verb on one block (CustomAffordances), another mod's events, commands with an undo, an alias's position in any condition, a fall-back for a place that isn't found, and items that drop only for players on a step. `run_macro` works too. `place_block` takes `facing`. A verb can be on any block of a kind in an area, such as any shelf in a library (CustomAffordances with `within_area`).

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
