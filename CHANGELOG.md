# Changelog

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
