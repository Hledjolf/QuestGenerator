---
contract: questgenerator.quests
version: 1.2
status: stable
provider: QuestGenerator
compatibility: minor-adds
---

# The quest format (`questgenerator.quests` 1.2)

The format of quest files for QuestGenerator, a Hytale mod. **This file is the format:** what a file may say and what it means. The JSON Schema `quest-format.schema.json`, beside it, checks the shape.

**Stable since QuestGenerator 1.0.0.** The rule is `minor-adds`:
- **A 1.x version only adds:** new objective, action, condition and alias kinds, new optional fields, new values where a field lists them. Section 13 names what's already reserved for that.
- **Nothing in 1.0 changes meaning or goes away within 1.x.** A field's default stays its default; an error code stays an error. Changing or removing anything needs 2.0.
- **A quest that uses a 1.x addition says that version** in `format_version`, so an older QuestGenerator refuses it by name instead of half-running it (1.1).

**Where things are:** this file, the schema `quest-format.schema.json`, and complete examples in section 14 (more in the mod's own sample quests, `questgenerator/quests/samples/` in its jar). That's enough to write a quest without reading the code.

**1.0 is draft 0.1 as it stood at the freeze,** with three things that the 1.0.0 engine can't do moved to section 13: the `affect` and `offer` objectives (no game event raises them yet) and `describe`'s `onto: note`. Files that say `"format_version": "0.1"` are read as 1.0 (1.1).

**1.1 (QuestGenerator 1.0.1) adds** the `cast` objective and the `spells` engine (SpellCrafter), and settles points where 1.0's text and the 1.0.0 reader differed; nothing a 1.0 file says changes meaning. It also adds the quest fields `showcase` (3.8) and `retired` (3.9), and the condition `near` (11.2). A quest that uses any of these says `"format_version": "1.1"`.

**1.2 (QuestGenerator 1.1) adds** what quests need to work with other mods:
- **the `perform` objective** (7.2.1): a verb on a block, through CustomAffordances' bindings, with the engine `affordances`;
- **the `event` objective** (7.2.2): another mod's report on CommandDeck's bus, with the engine `deck_events`;
- **`drops` on a step** (7.5): items that drop only for players on that step, through CommandDeck's loot rules, with the engine `loot`;
- **the `command` action**, with its `undo` (8), and `run_macro` carried out;
- **an alias in a condition** (11.3), and **an alias's `otherwise`** (6.2), with `filled`'s `by` (11.2);
- **`place_block`'s `facing`** (8);
- **the quest field `restart`** (3, 3.10) and **the showcase's `plan`** (3.8);
- the codes that go with them in section 12.

A quest that uses any of these says `"format_version": "1.2"`. Nothing reserved in section 13 is taken.

## 1. Rules for every file

### 1.1 Files and where they live

A content mod ships its quests as JSON files under **`questgenerator/`** in its jar (on Hytale, in the jar's resources), in any sub-folders it likes. Every file says what it is:

```json
{ "format": "questgenerator.quests", "format_version": "1.0", "kind": "quest", ... }
```

| `kind` | One file holds | Section |
| --- | --- | --- |
| `quest` | One quest: its steps, facts, aliases, things, setup, rewards | 3 |
| `binding` | One quest's game ids for one game | 4 |
| `giver` | One questgiver: which NPC, which quests it offers, how they start | 9 |
| `dialogue` | One dialogue tree | 10 |

- **Quests can also be registered at runtime** by another mod (generated quests): the same JSON, the same validator, finished text allowed instead of text keys.
- **Files are found by a loader behind one interface** (`QuestSource`). In 1.0.0 it's QuestGenerator's own, following the shared loader's rules (qualified ids, `based_on`, errors with file and pointer). When CommandDeck's shared loader (`commanddeck.loader`) exists, QuestGenerator registers this format with it instead, and only the side that calls the interface changes. File names and folders don't matter; ids do.
- **A file with another `format`** is ignored. A `format_version` with a newer **major** than the reader's is refused, naming the file. A newer **minor** loads, and any field the reader doesn't know is refused as `unknown_field` (so a quest never half-runs on an older engine).
- **Every whole number this format gives for a count, distance, radius, size or weight is 1 or more**, unless its row says otherwise (`invalid`).
- **`format_version` is `"1.0"`** for files that use nothing from 1.1, `"1.1"` for files that use `cast`, `spells`, `near`, `showcase` or `retired`, and `"1.2"` for files that use anything 1.2 added (the list at the top). The reader doesn't yet check that a file using a 1.2 field says 1.2; an older QuestGenerator refuses the unknown field anyway (`unknown_field`). **`"0.1"`** (the draft that became 1.0, unchanged in everything it shares with 1.0) is read as 1.0, so files written during the draft keep loading; change them at your next release, at leisure.
- **Text the player reads is never in these files.** It's translation keys (1.6).

### 1.2 Ids

- **Local ids** (quests, steps, facts, aliases, things, spawn groups, objectives, dialogue nodes, givers): `[a-z0-9][a-z0-9_-]*`, at most 64 characters. A quest's local ids are unique within that quest; quest, giver and dialogue ids are unique within their mod.
- **Ids are forever.** A quest, step, fact or alias id never changes once shipped. A renamed step lists its old id in `replaces`.
- **Other mods' content is named in full:** `<mod id>/<id>`, for example `Hledjolf:CalendarSeasons/easter-egg-hunt`. Your own mod's ids use the short form.
- **Game ids** (the game's own items, NPC roles, item tags) appear only in `binding` files, written as the game spells them.

### 1.3 Numbers

Whole numbers, within ±2^53. A field that says "whole" refuses a fraction.

### 1.4 Durations

A duration is a string: a whole number and a unit, `s`, `m`, `h` or `d` (`"30s"`, `"20m"`, `"2h"`, `"1d"`). It's **real time** unless prefixed `game:` (`"game:1d"` is one in-game day). A plain number is refused, to avoid seconds-or-ticks mistakes.

### 1.5 Counts

A count is one of:
- a whole number: `25`;
- a dice expression, as Generous Operator's tables use them: `"4d6+20"`, `"1d4+1"`, `"3d6x10"`;
- an object, for counts that depend on the server:

  | Field | Type | Meaning |
  | --- | --- | --- |
  | `base` | whole or dice | The starting count. Required |
  | `per_player` | whole | Added for each player online when the count is rolled. Default 0 |
  | `min` | whole | Lower bound after adding. Default 0 |
  | `max` | whole | Upper bound after adding. Default none |

Counts are rolled once, when the action that uses them runs, and the roll is logged with the instance's seed.

### 1.6 Text

- **Every text field is a translation key** (`"cs.quest.egghunt.title"`), looked up in the content mod's own language files through the game (on Hytale, the asset pack's `Server/Languages/<locale>/*.lang`).
- A key with no translation is shown as the key itself, and the validator warns (`missing_text`).
- **Placeholders** in translated text, filled and escaped by QuestGenerator: `{player}` (the player the text is for), `{players}` (a list), `{count}`, `{target}`, `{time_left}`, `{alias:<name>}` (an alias's display name), `{fact:<name>}`. An unknown placeholder is left as written.
- Text never carries commands or markup that does anything.
- **Hints follow a switch**. Every `hint` (objectives, choices, dialogue choices) obeys Mod Settings Manager's `QuestHints`, server-wide, default **on**. With hints off, hint text isn't shown, and anything unavailable that would have been shown greyed with its hint is hidden instead. `show` lines, journal lines and dialogue are unaffected. If Mod Settings Manager offers per-player settings, a player may turn hints off for themselves, never on where the server has them off.

### 1.7 Errors

Every refusal or warning names **the file, the quest (or giver or dialogue) id, and a JSON Pointer** to the field (`/steps/1/objectives/0/spawns`). A refused quest never stops other quests loading (section 12).

## 2. Two layers: the quest and its bindings

The quest file holds the quest's **shape**: steps, facts, roles and the **things** it needs, named locally (`egg`, `officer_npc`). A binding file says **which game ids fill those things on one game**.

**Game names in the quest file**: a few fields name the game's own vocabulary rather than content: damage causes, zone names and zone tags, instance, portal and prefab kinds, particle effect ids, game flags, `hytale.*` condition fields, and Hal's Mapper's query keys. These are allowed in the quest file as opaque names, read by the adapter, never by core. A quest using one the current game lacks is **dormant on that game**, not invalid. When a second game arrives, any of these that need translating per game move into bindings; until then, one place is simpler for authors.

- **A quest with no binding for the running game is dormant there:** loaded, never offered. The server's `quests.log` says so at boot (`dormant <id>: no binding for hytale`), and wherever the Quest Log would list it, it's shown as "Not available on this server", with the reasons and no Start button.
- **A quest made for one game only** may carry its bindings inline, in `bindings.<game>` (section 3). It may not have both an inline binding and a binding file for the same game (`duplicate_binding`).
- Kits (Generous Operator) and effects (BuffEffects) are named by their own content ids and need no binding: their engines bind them.

## 3. The quest file (`kind: quest`)

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `format`, `format_version`, `kind` | | yes | Section 1.1 |
| `id` | local id | yes | The quest's id |
| `type` | `main`, `side`, `epic`, `occasion`, `daily`, or a namespaced type of your own (`calendarseasons.holiday`) | yes | Grouping in the journal |
| `title` | text key | yes | Shown in the journal and the offer |
| `summary` | text key | no | One or two lines under the title |
| `silent` | true, false | no (false) | A **silent quest** (3.6): never offered, never in the journal, says nothing of its own. It records what a player has seen or done, for other quests to read |
| `banners` | `all`, `end`, `none` | no (`all`) | QuestGenerator's own banners: **"New Quest"** when an instance starts and **"Quest Complete"** when it completes, each with the quest's title under it. `end`: the completion banner only. `none`: neither, for a quest that shows its own with `message` (section 8). Silent quests and constructor tests never show them, whatever this says |
| `modes` | `{ "list": [ { "id", "title": text key } ], "default": id, "chosen_by": "template" \| "operator" \| "player" }` | no | **Modes** (3.7): Easy, Medium, Hard, or any others. The one chosen at start is the read-only instance fact `mode` |
| `zone` | whole, 1 or more | yes, unless `silent` with no rewards | The zone, for reward sizing |
| `band` | `errand`, `standard`, `hard`, `boss` | yes, unless `silent` with no rewards | The difficulty band |
| `scope` | object (3.1) | yes | Who owns the progress and the setup |
| `availability` | object (3.2) | yes | When and how it starts |
| `engines` | list of `rewards`, `effects`, `spells`, `affordances` (1.2), `deck_events` (1.2), `loot` (1.2) | no | Engines this quest can't run without (3.3) |
| `things` | object (3.4) | no | The items and NPCs it names, bound per game |
| `items` | object (3.5) | no | Quest items: things it hands out and later needs |
| `facts` | object (5) | no | Declared variables |
| `aliases` | object (6) | no | Roles filled per instance |
| `setup` | list of actions (8) | no | Run when an instance starts, before the first step |
| `cleanup` | list of actions (8) | no | Run when an instance ends, after the terminal step |
| `steps` | list of steps (7) | yes, at least one terminal step | The graph |
| `exports` | list of fact names | no | Facts other quests may read (`export` condition) |
| `time_limit` | duration | no | The instance ends after this long, whatever else happens (condition `time_up`) |
| `bindings` | object: game name → binding body (4) | no | Inline bindings, for a one-game quest |
| `showcase` (1.1) | object (3.8) | no | Marks the mod's showcase quest: its tour of itself, "What's new in <version>", or what it does together with other mods |
| `retired` (1.1) | true, false | no (false) | Retired (3.9): loaded, never offered; running instances finish |
| `restart` (1.2) | true, false | no (true) | Whether a player may **Start over** a run of this quest that's running (3.10) |

### 3.1 `scope`

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `progress` | `personal`, `shared` | `personal` | `personal`: one instance per player. `shared`: one instance for the server, with a tally per participant |
| `finish` | `first`, `each`, `collective`, `top` | `each` | Shared quests only. Refused on a personal quest |
| `setup` | `shared`, `per-player` | `shared` | Whether world setup is one set for everyone or one per player |
| `join` | `all-online`, `opt-in` | `all-online` | Shared quests only: everyone online (and everyone who joins while it runs) is a participant, or only players who accept |

### 3.2 `availability`

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `start` | `auto`, `giver`, `command`, `offer` | `command` | `offer`: listed in the Quest Log's **Offered** tab while available, with Accept (and a mode, if it has modes); nothing starts until the player accepts. The way holiday and server quests reach players without a questgiver. `auto`: starts on its own when `occasion` starts (or, with no occasion, when the server starts and `requires` holds; a personal quest starts for each player as they join, once `requires` holds for them). `giver`: offered by a questgiver (section 9). `command`: only by `/quest start` **In the Quest Log** (Showcase, Server quests), a `command` quest shows operators a **Start** button (the same as `/quest start`; for a shared quest, for everyone online) and shows other players "An operator starts this one" instead of a missing button |
| `occasion` | occasion id (Calendar & Seasons; full form unless it's your own mod's) | none | The occasion this quest belongs to. **It matches the way the registered occasion source does** (Calendar & Seasons registers itself), so an occasion that lists it in its `Also` counts too (`harvest-home` runs a `thanksgiving` quest). With `start: auto`, an occasion start starts the quest, and its end is visible to the condition `occasion` (11.2) |
| `requires` | condition (11) | none | Must hold for the quest to start or be offered, for the player it would start for (or the server, for a shared quest) |
| `repeat` | `once`, `per-occurrence`, `daily`, `always` | `once` | `once`: once per player (personal) or once ever (shared). `per-occurrence`: once per occurrence of its occasion. `daily`: once per real day. `always`: again whenever it's available |
| `cooldown` | duration | none | With `repeat: always`: the minimum time between two instances for the same player |
| `manual_time_limit` | duration | none | **When started by `/quest start` outside its occasion**, the instance's time limit (no occasion end will come). Ignored when the occasion started it |
| `offer_weight` | whole, 1 or more | 1 | Used when a giver picks one of its quests at random (9) |
| `entries` | list of entries (below) | none | **Several ways into the same quest.** Without it, `start` is the quest's one way in, named `start` |

**An instance outlives its occasion** unless the quest says otherwise: when the occasion ends, a running instance carries on. To end it with the occasion, use `fails_if` or `completes_on` with the `occasion` condition under `not`, or a timer.

**Entries: starting the same quest from different directions**. The steps already form a directed graph: a step can require any of several earlier steps, so paths split and join again. Entries add several starting points to that graph. Hear the rumour from the innkeeper, find the letter on a body, or read the gravestone, and you're in the same quest, on a different road through it.

```json
"availability": {
  "repeat": "once",
  "entries": [
    { "id": "rumour", "start": "giver" },
    { "id": "letter", "start": "trigger",
      "on": { "type": "collect", "thing": "bloody_letter" } },
    { "id": "grave",  "start": "trigger",
      "on": { "type": "use", "block": "gravestone", "at": "old_grave" },
      "actions": [ { "do": "set", "fact": "knows_name", "value": true } ] } ] }
```

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `id` | local id | | Required |
| `start` | `auto`, `giver`, `command`, `offer`, `trigger` | | Required. As `start` above, plus `trigger`: the quest starts for the player when `on` is met. Until then QuestGenerator keeps a waiting record per player, like a silent quest's (3.6) |
| `on` | an objective (7.2) | | Required with `trigger` |
| `requires` | condition | none | This way in only while it holds (on top of the quest's own `requires`) |
| `actions` | actions (8) | none | Run when the quest is entered this way, after `setup`: what this road already tells you |

- **The instance remembers every way it was entered,** in order. Steps, options and dialogue read it with the `entered` condition (11.2): `{ "type": "entered", "entry": "grave" }`. The first way in is `first: true`.
- **Coming in from a second direction later** doesn't start a second instance: the entry is recorded, its `actions` run, and steps that require it can open. Finding the letter after hearing the rumour still counts.
- **The validator checks every entry:** every step is reachable from at least one entry, and no entry leads to a dead end (`unreachable`, `dead_end`, per entry).
- `start` and `entries` can't both be given (`invalid`).

An operator can always start a quest by hand (`/quest start`), whatever `start` says, unless it's switched off.

### 3.3 `engines`

- `effects`: BuffEffects.
- `spells` (1.1): SpellCrafter. Needed by `cast`.
- `affordances` (1.2): CustomAffordances, with its capabilities `bind`, `audience`, `inline_rules` and `listen`. Needed by `perform` (7.2.1). Without it: dormant, "Needs CustomAffordances". A `perform` over an `area` also needs the capability `within_area`, and one on a block with its own Use needs `bind_native_use` (7.2.1); without the capability: dormant, "Needs a newer CustomAffordances".
- `deck_events` (1.2): CommandDeck's events library. Needed by `event` (7.2.2).
- `loot` (1.2): CommandDeck's loot rules (`commanddeck.loot` 1.0). Needed by `drops` (7.5).
- **A quest that uses `cast`, `perform`, `event` or `drops` without listing its engine is refused** (`invalid`).
- (`rewards`, for Generous Operator, is still accepted and ignored: QuestGenerator itself requires Generous Operator, so every quest may give.)
- **A quest that lists an engine that isn't installed is dormant**, with one load-log line naming it.
- **A quest that uses effects without listing `effects`** runs without them when BuffEffects is missing: they do nothing. The validator warns (`engine_not_listed`).
- QuestGenerator itself requires CommandDeck and Generous Operator (which brings Mod Settings Manager); BuffEffects and Hal's Mapper are optional. **QuestGenerator 1.1 requires CommandDeck 1.4.1 or later**, so `deck_events` and `loot` are always there in practice; they're listed so a quest says what it leans on.

### 3.4 `things`

Each entry names something the quest refers to, for the binding to fill:

```json
"things": {
  "egg":         { "kind": "item" },
  "gold_egg":    { "kind": "item" },
  "bunny_npc":   { "kind": "npc" },
  "weapons":     { "kind": "items" }
}
```

| `kind` | The binding gives | Used by |
| --- | --- | --- |
| `item` | One item id, or a weighted list (one is picked each time) | `spawn_items`, quest items, `collect`, `turn_in`, `craft`, `use` (`holding`) |
| `items` | A set of items: ids and item tags; matches any of them | `take_items`, `collect`, `turn_in` |
| `block` | One block id, or a set of block ids and block tags (a gravestone, any gravestone) | `use` |
| `npc` | One NPC role id, **or a description**: roles and entity tags, matching any of them ("a blacksmith") | NPC aliases, `kill`, `damage`, givers |

### 3.5 `items` (quest items)

**Every item a quest gives goes through Generous Operator**, quest items included: they're kits in the content mod's own Generous Operator catalog. That gives every quest item the same log, limits and power check as a reward, and it's **how a lost quest item is given again**: QuestGenerator asks Generous Operator for the same kit.

Keyed by a local name for the quest item:

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `kit` | kit id | | Required. The kit that gives it (the content mod's own, or another mod's in full form) |
| `thing` | an `item` or `items` thing | | Required. What the kit gives, so QuestGenerator can tell whether the player still has it |
| `bound` | true, false | false | Can't be dropped or traded while the quest runs; removed at cleanup |
| `reobtain` | `reissue`, `source`, `none` | `reissue` | How a player gets it back if it's lost while a later step needs it. `reissue`: the player asks the giver (or an operator replaces it through Generous Operator's quest-item replacement), and QuestGenerator asks Generous Operator for the kit again, as a reissue, if the player doesn't hold `thing`. **The kit must be marked `reissuable: true` in its catalog** (Generous Operator 1.1), and Generous Operator caps reissues (3 per player per kit per day by default); a refusal (`reissue_refused`) is told to the player with its reason. `source`: the world has a respawning source the quest names in its text. `none`: refused if a later step needs it (`lost_item`) |

Items a quest spawns but never needs again (the Easter eggs) aren't quest items and aren't listed here.

### 3.6 Silent quests

**What a player noticed is a quest nobody sees** (after West of Loathing). Reading a gravestone, meeting a creature, standing in a ruin at night: a silent quest records it, and other quests read it days later to open an option or change a step. No new kind of thing, just a quest with `silent: true`:

```json
{ "format": "questgenerator.quests", "format_version": "1.0", "kind": "quest",
  "id": "graveyard-notes", "type": "side", "title": "cs.notes.graveyard", "silent": true,
  "scope": { "progress": "personal" },
  "availability": { "start": "auto" },
  "things": { "gravestone": { "kind": "block" } },
  "aliases": { "old_grave": { "kind": "location", "anchor": "place", "place": "old_grave" } },
  "steps": [
    { "id": "read_gravestone", "journal": "cs.notes.graveyard.read",
      "objectives": [ { "type": "use", "block": "gravestone", "at": "old_grave" } ] } ] }
```

A later quest reads it: `"requires": { "type": "step", "quest": "graveyard-notes", "step": "read_gravestone", "is": "complete" }`.

- **Silent:** never offered, no journal entry, no objective lines, no messages of its own. Its actions may still `say`, `message` or apply effects, if the author wants the moment felt.
- **Started for everyone, cheaply:** with `start: auto`, a personal silent quest starts for each player as they join. Its instances wait on events like any other quest's; QuestGenerator keeps one record per player per silent quest, not a live tracker.
- **No terminal needed:** each step is one thing noticed, and needs no path anywhere (`dead_end` and the terminal rule don't apply). A silent quest with no terminal ends complete once all its steps are complete; one with a terminal ends as usual. Either way **its steps stay readable after it ends,** for good.
- **Read by step:** other quests read a silent quest's steps directly (the `step` condition with `quest`), as well as its `exports`. Ordinary quests can't be read that way.
- **Remembered for the player too** (fair play): each silent step's `journal` line is kept in the player's history. When an option or dialogue answer opens because of a silent step, and hints are on, its line is shown with that memory ("You remember the gravestone: ..."). The Quest Log's Noticed tab lists them.
- **No rewards by default:** a silent quest may give rewards (a `rewards` list on a step or option, or a `give` with a kit), but then it needs `zone` and `band` like any other.
- **Silent quests can come from any mod,** and any mod's quest can read them by full id. A quest reading a silent quest from a mod that isn't installed treats it as never noticed (FALSE, not UNKNOWN), so the option stays closed rather than the step stuck.
- Silent quests aren't listed in the Quest Log. Operators see them in `/quest list` like the rest, and can switch one off with an override (12) that says `"disabled": true`.

### 3.7 Modes

**One quest, several ways to play it**. A quest lists its modes; one is chosen when an instance starts, and steps, options, dialogue and actions read it.

```json
"modes": { "list": [ { "id": "easy",   "title": "hm.hunt.mode.easy" },
                     { "id": "medium", "title": "hm.hunt.mode.medium" },
                     { "id": "hard",   "title": "hm.hunt.mode.hard" } ],
           "default": "medium", "chosen_by": "player" }
```

- **A mode may have `requires`** (a condition, 11), or **`available: false`** (never startable, for a mode that's coming later): while it isn't available, that mode isn't startable. If the `default` isn't available, the first available mode is used; if none is, the quest is dormant.
- **A mode may have `note`** (a text key): an unavailable mode **with** a note is still shown wherever modes are offered (the Quest Log's Start buttons, the dialogue's mode choice, the constructor), greyed, with the note beside it ("For future release", "Needs Hal's Mapper"); one **without** a note is hidden. **`available: false` wins:** its `note` is what's shown even if the mode also has a `requires` that fails (the constructor writes both for Medium and Hard); a `requires` reason such as "Needs Hal's Mapper" shows only for a mode that is otherwise available. A greyed mode never makes the quest itself look unavailable while another mode can start.
- **Treasure in 1.0.0 is Easy and Medium**: Hal's Mapper's hunt and the constructor's Treasure template both list `hard` with `available: false` and the note "For future release". Hard comes later, built on KnowItAll, under the same mode id. Easy: the lights. Medium: the chest's X, Y, Z (the Quest Log's position line, 7.2), nothing else. Hard: written directions only.
- **Who chooses:** `template`, always the `default`; `operator`, the default unless an operator starts it with another (`/quest start <quest> [player] [mode]`); `player`, the giver offers the modes as choices when the quest is offered (and `start_quest` may pass `mode`).
- **The choice is the instance fact `mode`** (text, `instance` scope, set before `setup` runs, never changed). A quest with `modes` can't declare its own fact named `mode` (`invalid`). Read it with the `fact` condition, in `requires`, an action's `if` (section 8) or dialogue.
- The Quest Log shows the mode next to the title. The validator checks every path **in every mode**.

### 3.8 `showcase` (1.1)

A **showcase quest** walks a player through one mod's features, one step per feature.

```json
"showcase": { "kind": "first" }
"showcase": { "kind": "whats_new", "version": "1.1.0" }
"showcase": { "kind": "integration", "with": ["Hledjolf:KnowItAll"] }
```

| Field | Values | Required | Meaning |
| --- | --- | --- | --- |
| `kind` | `first`, `whats_new`, `integration` | yes | `first`: the mod's tour of itself (a mod may split it into several, as QuestGenerator's samples do). `whats_new`: "What's new in `version`". `integration`: what this mod does together with the mods in `with` |
| `version` | the mod's version (`1.1.0`) | with `whats_new` | The version whose features it shows |
| `with` | list of mod ids, at least one, not the quest's own | with `integration` | The partner mods. While one isn't installed, the quest is loaded and checked, shown greyed with "Needs <mod>", and can't be started (not even by `/quest start`) |
| `order` | whole number | no (0) | Order among the mod's showcase quests of the same `kind`, lowest first; then by title |
| `plan` (1.2) | a PlaytestGamified plan id | no | The playtest plan that mirrors this quest. Shown with it in the Non-Op Playtests tab |

- **`availability.start` must be `offer` or `command`** (`invalid` otherwise), and so must each entry's.
- **Listed in the Quest Log's Showcase tab,** grouped by mod, never in Offered. An `integration` quest is listed under its own mod and under each installed partner, naming the others ("with KnowItAll").
- **A step for a later partner** is guarded with `requires` and the `installed` condition (11.2). Put such steps on a side path, so the quest still ends without them.
- **Off by default.** The server's "Showcase quests" setting, with a per-mod override, decides whether a mod's showcase quests are listed. While they're off, they're loaded and checked but not offered. An operator can still start one with `/quest start`, and a running instance finishes.
- **Rewards are sized as zone 1, errand band,** whatever `zone` and `band` say. Above that, the warning `excessive` names the showcase.
- **A showcase quest leaves nothing behind** (1.2). The checker's `--release` refuses, in a showcase quest (`showcase_lasting`): a `command` without an `undo`; `run_macro`; `swap_role` with `restore: false`; an `npc` alias with `fill: spawn` and `despawn: false`; and a `spawn_items` group that nothing despawns. An NPC spawn group needs no `despawn` of its own: cleanup removes what's left of it (8). Spawned items stay in the world unless the quest despawns them.

### 3.9 `retired` (1.1)

`"retired": true` takes a quest out of circulation without breaking ids that are forever (1.2):
- it's loaded and checked, and other quests' `quest` and `export` conditions still read it;
- it's never listed or offered, and can't be started, even by an operator;
- a running instance carries on to its end;
- a finished instance stays in the player's Completed tab.

Use it for an old "What's new" quest, or any quest a mod no longer wants offered. Deleting a shipped quest's file instead loses its saved progress.

### 3.10 Runs and `restart` (1.2)

How QuestGenerator 1.1 treats a quest started again:
- **A player never has two live runs of one quest,** whichever way it's started: the Quest Log, a giver, `/quest start`, a chain's `start_quest`, or `auto`. A `shared` quest has one live run for the server. A repeat (daily, `always`, serial) starts only after the last run has ended.
- **Runs are numbered** per player and quest ("Errand, run 3"): in the Quest Log, in `quests.log` and in the events (`run`). The Quest Log shows the current run's lines only.
- **Starting a quest that's running:** the Quest Log's button reads Continue; a giver says so, with Start over as a choice; `/quest start` refuses, naming the run; a chain's `start_quest` is **queued** until the run ends, and saved across restarts.
- **Start over** (a button on the run in the Quest Log, and a choice at its giver; only for the player who started the run, and never for a shared, silent or retired quest, or a constructor test) stops the run, with its cleanup and its quest items taken back, and starts the next run. Earlier quests in a chain, and the facts and exports they recorded, stay as they are.
- **`"restart": false`** takes Start over away, for a run whose start can't be repeated (a one-off world event).

## 4. Bindings (`kind: binding`)

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `format`, `format_version`, `kind` | | yes | |
| `quest` | quest id (your own mod's) | yes | The quest this binds |
| `game` | game name (`hytale`, `necesse`) | yes | |
| `things` | object: thing name → body | yes | One body for every thing the quest declares (`unbound_thing` otherwise) |
| `places` | object: name → position | no | Fixed positions for `location` aliases with `anchor: place` |

Thing bodies:

| Thing kind | Body |
| --- | --- |
| `item` | `{ "item": "<game id>" }`, or `{ "pick": [ { "item": "<game id>", "weight": 1 }, ... ] }` (weights whole, 1 or more; `weight` defaults to 1) |
| `items` | `{ "match": [ { "item": "<game id>" } , { "tag": "<item_tag registry entry>" }, ... ] }`. Tags are entries in CommandDeck's `item_tag` registry (`commanddeck.conditions`, "Registries"); a content mod registers its own (`calendarseasons:precious_metal`) |
| `block` | `{ "block": "<game id>" }`, or `{ "match": [ { "block": "<game id>" }, { "tag": "<block tag registry entry>" }, ... ] }` |
| `npc` | `{ "npc": "<game role id>" }`, or a description: `{ "match": [ { "npc": "<game role id>" }, { "tag": "<entity tag registry entry>" }, ... ], "spawn": "<game role id>" }`. `spawn` is the role used when the quest spawns one; a description without `spawn` can only be found (`fill: nearest`), and spawning it is refused (`invalid`) |

A position is a list of numbers, as many as the game's coordinates, plus `world`: `{ "at": [120, 64, -40], "world": "default" }`. **A binding's place that names no world is in the run's world** (since 1.2.2); before 1.2.2 it was the world called `default`. A run belongs to the world it started in: the giver's, or the player's when no giver started it. A shared quest's run is in the default world. So a quest that names no world runs unchanged in any world, an instanced one included.

## 5. Facts

Keyed by fact name:

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `type` | `flag`, `number`, `text` | | Required |
| `scope` | `player`, `instance`, `server`, `player_quest` | `player` | `player`: one value per participant. `instance`: one per quest instance. `server`: one for the whole server, across instances and occurrences. `player_quest`: one per player **across all instances of this quest**, kept between repeats ("came on six of the twelve days") |
| `default` | a value of the type | `false`, `0`, `""` | |

- A fact is changed only by actions (`set`, `add`) in this quest. Other quests read exported facts with the `export` condition, never change them.
- **Referencing an undeclared fact is a load error** (`unknown_ref`).

## 6. Aliases

Keyed by alias name. Every alias has a `kind`:

**An alias still filling holds back what needs it**. Some aliases fill a moment after the instance starts (Hal's Mapper answers sites and routes over a few seconds). A step whose `on_start` actions or objectives name an alias that is **still being filled** doesn't start until it has: its actions then run with the alias filled. Only when filling has **given up** does the usual rule apply: a required alias that can't fill fails the instance with a log line; an `optional` one leaves the alias unfilled, and an action naming it is skipped and logged. The same holds for actions outside steps (`on_enter`, choices). So a step that starts at once, such as a Medium treasure's find step, places its chest where the site turns out to be instead of skipping it.
- **While a step waits, the Quest Log and the tracker say "Generating..."** (`questgenerator.log.generating`) in place of its objective lines, so the player knows something is being prepared and nothing is broken. The step's timers don't run while it waits.
- **Filling gives up after 60 seconds** (or sooner, if Hal's Mapper answers that it found nothing). Then the rules above apply; a failed instance tells the player in chat ("Couldn't find a place for this quest. Try again, or somewhere else.") and in the Quest Log, and its cleanup runs as usual.
- **Across a restart,** a waiting step asks again when the instance is restored.

**Where a placed block stands** follows the spawn rule (6.1 `within`) when its location came from an `offset` or a surface fill: the nearest spot with solid ground at about the location's own height and reachable on foot, so a chest set "24 blocks east" of a player standing by a cave mouth sits by the cave mouth, not on the cave's roof. A location from Hal's Mapper (a site, a placement) or a fixed `at` is used as it is.

### 6.1 `npc`

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `thing` | an `npc` thing | | Required |
| `fill` | `spawn`, `giver`, `nearest` | `spawn` | `spawn`: QuestGenerator spawns it. `giver`: the NPC that offered the quest (section 9). `nearest`: the nearest existing NPC of that role to `at` |
| `at` | a `location` alias name, or `world-spawn` | `world-spawn` | Where to spawn it, or search from |
| `within` | whole (blocks) | 16 | Spawn within this distance of `at`, on open ground; or search radius for `nearest`. **Where a spawn stands**: the nearest spot to `at` with solid ground and two clear blocks above it, **at about `at`'s own height** (within 4 blocks up or down) **and reachable on foot from `at`**; only if there's none within `within` does it fall back to the top of the column (the surface). So an NPC spawned by the world-spawn cave stands in front of the cave, not on its roof. The same rule places givers (`place`, section 9) |
| `wander` | whole (blocks) | 0 | It wanders up to this far from where it was spawned (its home). 0: it stays |
| `unharmable` | true, false | false | Takes no damage while the instance runs |
| `refill` | `respawn-home`, `pick-another`, `fail-quest` | | **Required.** What happens if it dies or vanishes. `pick-another` only with `fill: nearest` |
| `despawn` | true, false | true for `spawn`, false otherwise | Removed at cleanup |
| `exclusive` | true, false | true | With `fill: nearest`: an NPC already filling an alias in another running instance isn't picked, so one blacksmith isn't cast in two quests at once |

**Casting by description**: with a description thing, `fill: nearest` casts whichever NPC fits ("the nearest blacksmith"), and `refill: pick-another` recasts the role from anyone else who fits when the first one dies. That's the answer to the Chosen One getting ganked. Giving generic NPCs names, and casting them when a player asks their name, is reserved (section 13): it needs NPCs that keep an identity across unloads.

### 6.2 `location`

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `anchor` | `world-spawn`, `player`, `alias`, `place`, `site`, `prefab`, `nearest` | `world-spawn` | `world-spawn`: the spawn of the run's world (since 1.2.2). `player`: where the starting player was. `alias`: where another alias is (`of`). `place`: a fixed position from the binding's `places` (`place`). `site` and `prefab`: found by Hal's Mapper (below) |
| `of` | alias name | | With `anchor: alias` |
| `offset` | `[x, y, z]`, whole blocks | `[0, 0, 0]` | Moves the position from its anchor: `{ "anchor": "alias", "of": "treasure", "offset": [0, 1, 0] }` is the block above the treasure. With `anchor: player` or `anchor: place`, an offset across the ground only (`[12, 0, 0]`) stands on the nearest ground there that a player can walk to, by the spawn rule (6.1 `within`), once the area is loaded. An offset with a height is taken as written |
| `place` | place name | | With `anchor: place`. A **qualified** name (`Hledjolf:CalendarSeasons/nativity`) is a place another mod registers at run time through QuestGenerator's API (`registerPlace`), such as the Nativity while it stands; while it isn't registered, the alias can't fill (dormant, or unfilled if `optional`) |
| `world` (1.2.2) | a world's name | the run's world | Only with `anchor: place` and another mod's (qualified) place: **the place as registered in that world**, so an errand can cross worlds. Without it, the place is the one registered in the run's own world. With it, the quest can be started from any world, and is dormant while the place doesn't stand in the named world. A server older than 1.2.2 refuses the field. A quest writer leaves it out unless the quest crosses worlds, so the same quest runs on the Backlot, in a Village world or in an instance |
| `site` | object | | With `anchor: site`: a query passed unchanged to Hal's Mapper's `findSites` (node types, depth, must contain a block class or fluid...; its contract `halsmapper.places` defines the keys). QuestGenerator doesn't read it |
| `prefab` | list of prefab kinds | | With `anchor: prefab`: the nearest prefab of one of those kinds, from Hal's Mapper's prefab finder |
| `near` | alias name | the quest's starting player | With `site`, `prefab` or `nearest`: search outward from this alias |
| `movable` | true, false | true | **An operator may move it** for this server (with a move command that puts it where the operator stands; the command isn't in QuestGenerator 1.0.0, so for now the field only marks the alias as movable). The move is a server override, kept across restarts and updates |
| `nearest` | object | | With `anchor: nearest`: the nearest thing one of Hal's Mapper's finders can find: `{ "kind": "ore" \| "block" \| "fluid" \| "mob" \| "spawner", ... }`, the rest passed unchanged to its `findNearest` (the copper vein, the nearest water, the nearest spawner). With `kind: block`, the key `what` takes a game id, an id prefix ending at an underscore, or a list of either, and **the alias is the block itself**, since quests act on it; every other kind gives the open floor beside what was found (1.2). **`kind: spawner` needs a map provider that sees live spawners** (Hal's Mapper 1.0.2 or later); with an older one the quest is dormant, "needs Hal's Mapper 1.0.2 or later to find spawners", unless the alias is `optional` or has an `otherwise` |
| `exclude` | list of `location` alias names, and/or `reached`: true | none | With `prefab` or `nearest`: skip results within 16 blocks of those aliases, or (`reached`) of places this player has reached: `"reached": true` or `"instance"`, in this instance (the default); `"today"`, in any of this quest's instances begun this in-game day ("the nearest village not yet sung at today"); `"ever"`, in any of its instances (the last 64, saved, cleared by `/quest reset`). QuestGenerator asks Hal's Mapper for several results and takes the first that isn't excluded |
| `optional` | true, false | false | **Optional alias:** if it can't fill (Hal's Mapper missing, a capability it lacks, or nothing found), the quest isn't dormant and doesn't fail; the alias is simply unfilled, and steps read that with the `filled` condition (11.2) |
| `otherwise` (1.2) | a `location` definition with `anchor` `world-spawn`, `player`, `alias` or `place` (and its `of`, `place`, `offset`) | none | **A fall-back:** used when the alias's own definition can't fill: the search found nothing, Hal's Mapper is missing, or 60 seconds passed. The alias then always fills, so the quest isn't dormant for want of Hal's Mapper. It can't be a search itself, and can't go with `optional` (`invalid`). It's refused on an alias that can't come back empty: only `site`, `prefab`, `nearest` and another mod's (qualified) `place` can. Its own `place` must be one of the quest's own places. Read which one filled with `filled`'s `by` (11.2) |

**`site`, `prefab` and `nearest` need Hal's Mapper,** through its contract `halsmapper.places`. The `site` query's keys are that contract's (`kind`: `caveEntrance`, `chamber`, `deadEnd`, `junction`, `room`, `ravine`; `radius`, `depth`, `contains`, `dry`, `reachable`, `limit`...), QuestGenerator passes it through unread, and Hal's Mapper refuses unknown keys. `prefab` kinds are prefab folder prefixes (`Npc/Kweebec`, `Mineshaft`). `nearest` uses Hal's Mapper's finders through `findNearest`. Unless the alias is `optional`, a quest is **dormant** while Hal's Mapper is missing or can't yet answer what it asks (its `capabilities()`: `caveEntrance` and prefabs from Hal's Mapper 1.0, the other site kinds from 1.1). The alias fills when the step that needs it starts, and keeps both the position and Hal's Mapper's site reference, passing both back when it asks for words. If nothing is found, the alias fails to fill, handled like any alias failure (6.1, `refill`).


**Two keys QuestGenerator reads itself,** in a `site` query and in a route's `query` (6.4). It resolves them before passing the query on, so Hal's Mapper never sees them as written:
- **`by_mode`:** `{ "<mode>": { <keys> } }`. For an instance started in that mode (3.7), those keys are merged over the query's own, replacing any of the same name. `{ "minDistance": 48, "by_mode": { "medium": { "minDistance": 80 } } }` searches from 80 blocks out on Medium.
- **`away_from_spawn`:** whole blocks, at most 256. Answers closer than that to world spawn are left out, as if Hal's Mapper hadn't found them (a treasure chest is never on the spawn cave's doorstep). QuestGenerator passes it to Hal's Mapper as its `awayFrom` exclusion; it applies only in the world that holds the spawn point.

**An alias with a fall-back** (1.2):

```json
"skull": { "kind": "location", "anchor": "nearest",
  "nearest": { "kind": "block", "what": ["Deco_Bone_Skulls"], "radius": 64 },
  "otherwise": { "anchor": "player", "offset": [4, 0, 0] } }
```

A `place_block` with `"if": { "type": "filled", "alias": "skull", "by": "otherwise" }` then puts a stand-in there, and cleanup puts the old block back.

### 6.3 `area`

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `shape` | `sphere`, `box`, `cylinder` | | Required |
| `centre` | alias name (`location` or `npc`) | | Required. For an `npc` alias, the NPC's home |
| `radius` | whole (blocks) | | `sphere`, `cylinder` |
| `size` | list of whole numbers, one per coordinate | | `box` |
| `height` | whole (blocks) | | `cylinder` |

### 6.4 `route`

**A list of locations, as long as it turns out to be**: the checkpoints of a hunt, the stops of a patrol or a delivery round.

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `fill` | `halsmapper`, `places`, `aliases` | | Required. `halsmapper`: Hal's Mapper's `findRoute` from `from` to `to` (both location aliases), with `query` passed through unread, as `site` is (6.2). `places`: the list in `places`. `aliases`: the list in `aliases` |
| `places` | list of place names | | With `fill: places`: from the binding |
| `aliases` | list of `location` alias names | | With `fill: aliases` |
| `optional` | true, false | false | As on a location alias (6.2): if it can't fill, the quest runs on with the route unfilled, read with `filled` |
| `from`, `to` | alias names | | With `fill: halsmapper` |
| `query` | object | none | With `fill: halsmapper`: how to pick the nodes (Hal's Mapper's keys, plus QuestGenerator's own `by_mode` and `away_from_spawn`, 6.2) |
| `min`, `max` | whole | 1, 20 | How many nodes are acceptable. Outside this, the alias fails to fill (6.1, `refill`) |

- **Each node** is a location: a position, and with `halsmapper` its site reference. The list is fixed once filled, kept with the instance, and shown in the Quest Log as one line per node (if the objective shows them).
- **`<route>.next`** names the first node not yet reached, and **`<route>.last`** the final one. Both work wherever a location alias does: `marker`, `highlight`, `describe`, `reach`, `place_block`.
- `fill: halsmapper` needs Hal's Mapper's `findRoute`; until it's in `capabilities()`, a quest using it is dormant, unless the route is `optional` (as 6.2).

### 6.5 `player`

| Field | Values | Meaning |
| --- | --- | --- |
| `who` | `starter` | The player the instance started for (or who accepted it). Shared quests have no starter |

## 7. Steps

A step is a node of the quest graph. Steps are listed in any order; the graph comes from `requires`.

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `id` | local id | | Required |
| `requires` | condition (11) | none: active when the instance starts | The step becomes **active** the moment this is true. Several steps can be active at once |
| `terminal` | `complete`, `failed` | none | A terminal step ends the quest the moment it becomes active: its `on_start` actions and rewards run, then cleanup. Every other active step stops |
| `objectives` | list (7.2) | none | What must be met. A step has `objectives` or `choices`, not both (`invalid`) |
| `choices` | list (7.4) | none | Ways forward, each started by something the player does; the quest remembers which was taken |
| `pick` | `one`, `any` | `one` | With `choices`. `one`: the first option chosen completes the step and closes the rest. `any`: each option can be chosen once; the step completes when `need` of them are |
| `choose_for` | `instance`, `player` | `instance` | Shared quests with `choices`: `instance`, the first participant to choose chooses for everyone; `player`, each participant chooses for themselves |
| `need` | whole | 0 | How many objectives must be met: 0 means all, 1 means any one, n means n |
| `completes_on` | condition | none | Completes the step when true, whether or not its objectives are met |
| `fails_if` | condition | none | Fails the step when true |
| `timer` | object (7.1) | none | A clock that runs while the step is active |
| `on_start` | actions (8) | none | Run when the step becomes active |
| `on_complete` | actions | none | Run when it completes |
| `on_fail` | actions | none | Run when it fails |
| `rewards` | list (7.3) | none | Kits given when it completes (or, on a terminal step, when it's reached) |
| `journal` | text key | none | Written to the player's quest history when the step becomes active |
| `repeatable` | true, false | false | May be part of a cycle; becomes active again each time `requires` turns true |
| `replaces` | list of step ids | none | Old ids of this step (1.2) |
| `drops` (1.2) | list (7.5) | none | Items that drop only for players on this step |

**Step states:** `inactive`, `active`, `complete`, `failed`. A step completes when its objectives are met (`need`), or its choices are made (`pick`), or `completes_on` turns true, or its timer expires with `on_expire: complete`. It fails when `fails_if` turns true, or its timer expires with `on_expire: fail`. Completing and failing are final, unless `repeatable`.

**Every quest needs at least one terminal step,** and every non-terminal step needs a path to one (`dead_end`, section 12). **Silent quests are the exception** (3.6).

### 7.1 `timer`

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `duration` | duration | | Required |
| `on_expire` | `complete`, `fail` | `complete` | What expiry does to the step |
| `offline` | `run`, `pause`, `fail` | `pause` | Personal quests: when the player logs off. `run`: the clock keeps going, and anything due happens at their next login. `fail`: the step fails at once (its `on_fail` actions apply at their next login). Shared quests always `run` |
| `display` | `objective`, `effect`, `none` | `objective` | How the player sees the time left. `objective`: a "Time left" line. `effect`: also a countdown effect icon (BuffEffects; `effect` below). Without BuffEffects, `effect` falls back to `objective` |
| `effect` | effect id | `Hledjolf:QuestGenerator/countdown` | With `display: effect`: the effect shown, applied for the time left and removed when the step ends. **QuestGenerator's timer is the clock; the effect only shows it** |

Timers run in real time (or game time for a `game:` duration) and survive restarts.

### 7.2 Objectives

Every objective has these, plus its type's fields:

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `type` | below | | Required |
| `id` | local id | none | Needed only if a condition refers to it |
| `count` | whole, a count (1.5), or `{ "fact": "<name>" }` | 1 | How many are needed. A count is rolled when the step becomes active; a fact is read whenever progress is checked (an `instance` or `server` fact, so everyone sees the same target) |
| `count_into` | `number` fact name | none | Each unit of progress adds 1 to this fact (for the player who made it) |
| `show` | text key | none | The objective line (`{count}`, `{target}`, `{time_left}`) |
| (position line) | | | **An open objective with an `at` place** (a `use`, `reach`, `break` or `place` with `at`, or a route's next node) shows that place's **X, Y, Z and its distance** from the player under its line in the Quest Log, in every mode **but `hard`**. That's how a treasure's Medium gives its coordinates: a find step whose `at` is the chest, and nothing else pointing the way. A quest that wants no position line for an objective in other modes gives it no `at` |
| `hint` | text key | none | Shown when the player asks what's needed (if hints are on, 1.6) |
| `leaderboard` | whole | none | Shared quests: show the top n participants by `count_into` (any objective, not only `find`) |
| `on_each` | actions (8) | none | Run for each unit of progress, for the player who made it. In them, `this` names the spawn involved (an item picked up, an NPC used or killed) |

| `type` | Fields | Met when |
| --- | --- | --- |
| `find` | `spawns`: list of item spawn group ids (8, `spawn_items`) | The player has picked up `count` items from those spawn groups. Only the quest's own spawns count, each once |
| `collect` | `thing`: an `item` or `items` thing | The player holds `count` of it (checked against the inventory, so it's met whichever way the items arrived) |
| `turn_in` | `thing`; `to`: an `npc` alias; `keep`: true or false (default false) | The player uses the NPC while holding `count` of it. Unless `keep`, the items are taken (as `take_items`, into the NPC). **When that NPC is also a giver** (section 9), a use that a `turn_in` or `contribute` accepts is the hand-over, and the giver's dialogue doesn't open for it; a use that no objective accepts opens the dialogue as usual |
| `use` | `by`: `player`, `other` or `anyone` (default `player`); `target`: an `npc` alias, or `spawns`: list of NPC spawn group ids (8, `spawn_npcs`), or `block`: a `block` thing, with `at` (a `location` alias) and `within` (whole, default 4) optional; `holding`: a thing (optional) | The player uses the NPC or block (holding the thing, if given), `count` times. With `spawns`, each NPC of the group counts once (catch the turkeys). With `block` and `at`, only blocks within `within` of the alias count (that gravestone, not every gravestone) |
| `talk` | `to`: an `npc` alias; `node`: a dialogue node id (optional) | The player reached that node (or any node) in the NPC's dialogue |
| `reach` | `area`: an `area` alias, or `at` + `within`, or `route`: a `route` alias with `within` and `order`: `in_order` or `any` (default `in_order`) | The player is inside the area (or within that distance of the alias). With `route`: each node is reached, and each ticks off its own line (`show` may use `{n}` and `{total}`). Under `in_order`, reaching a node also ticks off every earlier one, so a shortcut never strands the player behind a checkpoint. `count` doesn't apply |
| `kill` | `thing` (an `npc` thing), `alias` (an `npc` alias), or `spawns` (NPC spawn group ids); `credit`: `participants` or `last_hit` (default `participants`); `cause`: list of damage causes (optional) | `count` of them died with the player getting credit (from one of those causes, if given: kill it with fire) |
| `craft` | `thing` | The player crafted `count` of it |
| `contribute` | `thing`; `to`: an `npc` alias; `into`: an `instance` fact; `min`: whole (default 1) | Shared quests: a participant handed over (by `turn_in` to `to`) at least `min`; every unit adds to `into` and to the participant's tally |
| `wait` | `for`: duration, or `until`: condition | The time has passed since the step became active, or the condition is true |
| `damage` | `target`: an `npc` alias, `spawns` (NPC spawn group ids), a `thing` (an `npc` thing), or `self`; `amount`: whole (default 1); `cause`: list of damage causes (optional) | The player dealt at least `amount` damage to each of `count` targets (a target counts once). Wound it without killing it |
| `speak` | `phrase`: text key, or a list; `near`: an `npc` alias (optional); `within`: whole (default 8); `contains`: true or false (default false) | The player said the phrase in chat (within `within` of `near`, if given). Matched against the phrase in the player's language and in the content mod's default language, ignoring case, punctuation and spacing; the whole message, unless `contains`. The message still goes out as normal chat; **from QuestGenerator 1.1, a line that matches a `speak` the player's run is waiting for isn't broadcast**: the player sees it echoed to themselves only |
| `break` | `block`: a `block` thing; `at` + `within`, or `area` (optional); `by`: as `use` | The player broke `count` of the block (there, if given). Fell the trees, clear the rubble. Only blocks the player breaks count: a tree felled from its base counts **once** (its base), so "fell fifty trees" is fifty trees. Counting every trunk block that falls with it (`chain`) is reserved, after a probe of what the game reports when a tree falls |
| `place` | `block`: a `block` thing; `at` + `within`, or `area` (optional); `as`: a `location` alias name (optional) | The player placed `count` of the block (there, if given). Set three torches, put down the workbench. With `as`, the alias is set to where the last one went ("within 8 blocks of the fire you lit") |
| `die` | `cause`: list of damage causes (optional); `by`: an `npc` thing (optional) | The player died (of one of those causes, or killed by one of those NPCs), `count` times. The "learn from it" step; a ghost story's way in |
| `discover` | `zone`: list of zone names, or `instance`: list of instance kinds | The player discovered it for the first time (the game's "new zone" banner). A player who discovered it before the step started meets it at once, if the game can tell |
| `enter` | `instance`: list of instance kinds; or `portal`: list of portal kinds (optional: any) | The player entered an instance of that kind (by teleporter, portal or command), or went through a portal |
| `leave` | `area`: an `area` alias | The player was inside the area while the step was active, and walked out. Standing outside when the step starts doesn't count (1.0.1) |
| `shoot` | `holding`: a thing (the weapon, optional) | The player fired or threw `count` projectiles (holding the thing, if given). Target practice |
| `cast` (1.1) | exactly one of `spell` (a spell id, or a list), `category` or `group` (SpellCrafter's ids); `vessel`: `scroll`, `potion` or `wand` (optional: any); `target`: an `npc` alias, `spawns` (spawn group ids), a `thing` (an `npc` thing) or `self` (optional: any or none); `at`: a `location` alias, with `within`: whole (default 8) (optional); `result`: `cast`, `fizzled` or `any` (default `cast`) | The player cast `count` matching spells, from SpellCrafter's cast listener. With `target`, a cast counts only if it affected that target; with `at`, only if the player stood within `within` of it. Needs `spells` in `engines` (a `cast` without it is refused, `invalid`); without SpellCrafter's casts the quest is dormant (3.3) |
| `perform` (1.2) | `verb` or `rule`; `at` or `area`; and more (7.2.1) | The player used the bound verb on the block, `count` times. Through CustomAffordances; needs `affordances` |
| `event` (1.2) | `event`: an event type; `match`; `credit` (7.2.2) | `count` matching events were raised on CommandDeck's bus. Needs `deck_events` |
| `clear` | `at`: a `location` alias at a spawner (`anchor: nearest` with `kind: spawner`, or a place) | The camp there is cleared (1.0.1): with a participant within 24 blocks, **no creature of that spawner is present for 10 seconds running.** Killing its creatures faster than it brings new ones counts; so does arriving at a camp already empty and waiting out the 10 seconds. Hytale's camps fill up again after minutes, so "stops spawning for good" is never used. Destroying the spawner itself is reserved (13) |

**Credit in shared quests:** each participant's progress is their own. A shared step completes for each participant as their objectives are met (`finish: each`), for everyone at once (`first`, `collective`), or when it closes (`top`). Under `top`, meeting the objectives only **qualifies** a participant (the hunt's `count: 1` is "found at least one egg"); the step completes for everyone through `completes_on` or its timer. Under `each`, a participant who meets them completes the step for themselves, and the step's rewards go to that participant.

### 7.2.1 `perform` (1.2)

A verb on a block for the step's players, through CustomAffordances' bindings.

```json
{ "type": "perform", "id": "search_desk",
  "verb": "search", "hold_seconds": 2,
  "at": "innkeepers_desk", "block": "desk",
  "message": "lfn.q.ledger.found",
  "if_destroyed": "restore", "if_lost": "fail",
  "show": "lfn.q.ledger.search", "hint": "lfn.q.ledger.search.hint",
  "on_each": [ { "do": "give", "item": "ledger" } ] }
```

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `verb` | one of CustomAffordances' base verb ids (`search`, `read`, `pray`...) | | **Exactly one of `verb` or `rule`.** QuestGenerator binds a rule of its own with this verb and nothing else, so it does nothing but complete; what happens next is the quest's (`on_each`, the step's actions) |
| `hold_seconds` | 0 to 30 | the verb's own | With `verb`: how long the player holds the key |
| `message` | text key | none | With `verb`: the line the player sees when it completes, a key in the quest's own lang file, like every other line (1.6). On Hytale the prompt on a block comes from the verb's id, so there's no `label` |
| `alone` | true, false | false | With `verb` only (refused with `rule`). By default a bound verb **stacks** on the block's own rules: one press runs the quest's first, then the block's ordinary one. `alone` keeps the block's own from running too |
| `rule` | a CustomAffordances rule id, full form, written with `"match": { "target": "bound" }` | | A rule another mod ships, with its own outcomes. Each completion counts, whatever its outcome |
| `at` | a `location` alias | | **Exactly one of `at` or `area`.** The block at that position |
| `area` | an `area` alias | | Any matching block within the area (CustomAffordances' capability `within_area`). Needs `block` or `family`. It names no block, so it has no loss reports and no sparkles: `if_destroyed`, `if_lost` and a `highlight` on the area are refused with it. Tries in a rule's rows count across every block in the area. The area is bound as a sphere: a sphere area as it is, a box or cylinder as the sphere that holds all of it, so a block just outside a corner may count |
| `family` | a CustomAffordances family (`bookshelf`, `crate`...) | none | With `area` only. With `block` too, a block must be both; for either-or, write two `perform` objectives |
| `block` | a `block` thing | none | With `at`: the binding holds only while the block there is still that type, and a type change is a loss. **Recommended with `restore`,** since the loss then says what to put back. With `area`: which blocks match |
| `if_destroyed` | `restore`, `spill`, `rebind`, `protect` | `restore` | When the block is broken. **`restore`:** QuestGenerator puts the block back, with its facing, and binds again; a container's contents aren't restored. **`spill`:** breaking it counts as one unit for whoever broke it, if they're on the step. **`rebind`:** the `at` alias is filled again, as when the step started, and bound there; suits found places (`site`, `nearest`), since a `place` or `alias` anchor gives the same block back. **`protect`:** breaking it is refused (world-generated blocks only) |
| `if_lost` | `fail`, `complete`, `skip` | `fail` | When the binding is lost and `if_destroyed` didn't recover it (the environment broke a `protect`ed block, `rebind` found nothing, the chunk was regenerated, or the binding was refused). **`fail`:** the step fails, with the reason as its failure line. **`complete`:** **the step waits for an operator.** Nothing is counted or given: the players see "The <block> is gone. Ask an operator to help you continue." (`questgenerator.perform.lost`), the Quest Log says so in place of the objective (`questgenerator.perform.waiting`), the wait is saved, and an operator carries the run on with `/quest step` or `/quest reissue`. **`skip`:** the objective is dropped, and the step needs only its others |
| plus `count`, `show`, `hint`, `on_each`, `count_into`, `leaderboard` | | | As every objective (7.2). `count` is the number of completions |

**How it runs:**
- **When the step becomes active,** QuestGenerator binds once per instance. The audience is the instance's player, or a shared quest's participants, kept up to date as they join and leave.
- **Progress:** a completion of our binding by a player in the audience is one unit for that player. Credit in a shared quest follows `finish` (7), as for `use`.
- **When the step or the instance ends,** the binding is released. It's in the instance's ledger, so cleanup releases it even after a crash.
- **After a restart,** QuestGenerator binds again for every running instance. Its own progress is the truth: counts already made are kept, though the new binding's own tries start fresh.
- **Which blocks count:** a block a player placed after the quest began doesn't; player-built blocks from before it do (a library in another town). A block the quest placed itself, or had the player place (`as` on a `place` objective), always counts. A block the quest placed also gives its ordinary find to anyone who searches it. **With `area`, the age check is the binding's, not the block's:** if the quest placed any block inside the area, every block in it counts, whatever its age.
- **Is the block still there?** QuestGenerator looks once a second; after two looks without it, it's lost to the environment, and `if_destroyed` applies. Before the first binding it waits up to 60 seconds for the block. `restore` never puts a block over one that's still there.
- **Not a trigger:** `perform` can't start a quest (`invalid` in `triggers`).

**On Hytale:**
- **A hold works only on a block type CustomAffordances patches** (a desk, a statue, a tombstone).
- **A block with its own Use** (a chest, door, coffin, bench or fire) takes a bound verb only with CustomAffordances' capability `bind_native_use` (CustomAffordances 1.1). A quest whose `perform` names such a block, or binds where its own `place_block` puts one, is dormant without it: "Needs a newer CustomAffordances". One found only once the quest runs (an `area` by `family`) is refused at binding, and that's a loss (`if_lost`), with the reason in `quests.log`.
- **CustomAffordances 1.0 draws no sparkles.** A `perform` step's `hint` says where to look, or the step lights the block with `highlight` (8).

**Checks:** `invalid` for both or neither of `verb` and `rule`; `hold_seconds`, `message` or `alone` with `rule`; both or neither of `at` and `area`; `area` with neither `block` nor `family`; `family` with `at`; `if_destroyed`, `if_lost` or a `highlight` on the area with `area`; no `affordances` in `engines`. `unknown_ref` for a `rule` that CustomAffordances, when installed, doesn't have as a bound rule (offline it's `unchecked`, unless the checker is given CustomAffordances' jar). The warning `no_fallback` when `if_lost` isn't written. An `optional` `at` alias that doesn't fill leaves the objective unmet, which the step's other paths must handle (`dead_end`).

### 7.2.2 `event` (1.2)

Completes on another mod's report, with no polling: Dramatis' `dramatis.onstage`, AnimatedDeco's `animateddeco.reaction_started`.

```json
{ "type": "event", "event": "animateddeco.reaction_started",
  "match": { "position": { "alias": "skull" } }, "within": 2, "credit": "participants",
  "show": "ad.q.skull.show", "hint": "ad.q.skull.hint" }
```

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `event` | an event type on CommandDeck's bus (`commanddeck.events` 1.0) | | Required |
| `match` | object: payload field → value | none | Every listed field must equal its value. A value may be literal, `"{player}"` (the progressing player's UUID), `"{owner}"` (`operator/<player UUID>`, matched as a prefix), or `{ "alias": "<name>" }`, which matches the event's position (`world` with `x`, `y`, `z`, or `pos`) within `within` blocks |
| `within` | whole (blocks) | 1 | Beside `match`, not inside it: how near an alias's place an event's position must be. Inside `match`, `within` would be a payload field to equal |
| `credit` | `player`, `nearest`, `participants` | `player` | Who the unit counts for. `player`: the payload's `player` (or `actor`). `nearest`: the participant nearest the event's position, within 16 blocks. `participants`: everyone on the step. An event that names no player needs `nearest` or `participants` |

- **Each matching event is one unit** (`count`).
- **As a trigger,** its `credit` is `player`.
- **The checker** knows QuestGenerator's own event types; others are `unchecked`.

### 7.3 Rewards

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `kit` | kit id, or a list of kit ids | | A list is a reward and its seasonal variants: Generous Operator gives the first whose occasion is active. Each entry has `kit` **or** `effect` |
| `effect` | a BuffEffects effect id | | **A boon**: applied through BuffEffects' API by QuestGenerator, with the instance and step as its `source_id`. Needs `effects` in `engines` |
| `duration`, `strength` | duration; number | the effect's own | With `effect`: within the effect's `caller_may_set` bounds |
| `to` | `all`, `top`, `who` | `all` | `all`: everyone the step completes for. `top`: the top `n` participants by `tally`. `who`: the participants for whom `who` holds |
| `n` | whole | 1 | With `top` |
| `tally` | `number` fact name | | Required with `top` |
| `ties` | `all`, `none` | `all` | With `top`: tied players at the cut-off **all** win, or none of them does |
| `who` | condition | | Required with `who`, evaluated per participant |
| `reason` | text key | | Required. Shown with the gift, and logged |

Kit rewards are given **from the server** through Generous Operator, requested "for" the quest's mod; boon rewards through BuffEffects. A temporary boon doesn't count against the quest's item budget; the validator warns `excessive_boon` above +1 step or over an hour. Before a quest is offered, every reward is checked with Generous Operator's `check`.

**`within` defaults to 4** wherever `at` is given without it (`use`, `break`, `place`). **`count` is refused** on `reach`, `leave`, `discover`, `clear` and `wait`, where it means nothing. **`die.by`** is one `npc` thing; a description binding lets it match many roles.

**`by` on `use` and `break`:** `other` means a player who isn't in this instance, `anyone` either. It's how a hunt notices "someone got here first": an option or `fails_if` on another player opening the chest.

**Damage causes** are the game's own names, opaque to core (on Hytale: `Fire`, `Ice`, `Poison`, `Lightning`, `Fall`, `Drowning`, `Projectile` and the rest of `DamageCause`). A cause the game doesn't have makes the quest dormant on that game, not invalid.

### 7.4 Choices

**Dialogue is one way of choosing among many**. A step with `choices` offers several ways forward, and each is started by something the player does: a dialogue answer, a kill, an item used on someone, a phrase said aloud (`speak`), an item handed over. Conditions decide which options are open. The quest remembers what was chosen, and later steps, dialogue and rewards read it with the `chosen` condition (11.2).

```json
{ "id": "the_bear",
  "journal": "cs.q.woods.bear",
  "choices": [
    { "id": "kill",  "on": { "type": "kill", "alias": "bear" },
      "show": "cs.q.woods.bear.kill", "journal": "cs.q.woods.bear.killed" },
    { "id": "charm", "on": { "type": "use", "target": "bear", "holding": "honey" },
      "show": "cs.q.woods.bear.charm" },
    { "id": "heal",  "on": { "type": "use", "target": "bear", "holding": "bandage" },
      "requires": { "type": "step", "step": "saw_the_trap", "is": "complete" },
      "hint": "cs.q.woods.bear.heal.hint",
      "closes": [ "hunters/bring_pelt" ] },
    { "id": "lullaby", "on": { "type": "speak", "phrase": "cs.q.woods.lullaby", "near": "bear" },
      "requires": { "type": "all", "of": [ { "type": "weather", "category": ["core:rain"] },
                                           { "type": "is_night" } ] },
      "hidden": true }
  ] }
```

An **option:**

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `id` | local id | | Required. Unique within its step; elsewhere it's `"<step>/<option>"` |
| `on` | an objective (7.2), any type, with its `count`; or `{ "type": "picked" }` | | Required. What chooses it. `picked`: only a `choose` action does (a dialogue answer, section 10) |
| `requires` | condition | none | **Open** only while it holds. Progress made while it isn't open doesn't count |
| `show` | text key | none | The option's line in the journal while it's open |
| `hint` | text key | none | While it isn't open, it's shown greyed with this, if hints are on (1.6). Without a hint, or with hints off, it's hidden until it opens |
| `hidden` | true, false | false | A secret: never listed, even when open, until it's chosen |
| `closes` | list of options (`"<option>"` in this step, `"<step>/<option>"` elsewhere) | none | Those options **close for good** when this one is chosen: never open again in this instance, whatever their `requires` says |
| `actions` | actions (8) | none | Run when it's chosen. `this` names the NPC or spawn involved |
| `rewards` | list (7.3) | none | Given when it's chosen |
| `journal` | text key | none | Written to the quest history when it's chosen ("You spared the bear") |

- **Choices open and close branches, like a proper tree**. An option elsewhere *opens* by requiring `chosen`; it *closes* by `closes`, or when its step completes under `pick: one`. QuestGenerator records every choice with when and by whom, and the graph viewer draws choices as forks with closed branches greyed.
- **Exactly one option per trigger:** if one action of the player's would choose two options at once (a kill that is also damage), the first listed wins.
- **The validator follows the tree:** `unreachable` and `dead_end` (section 12) are checked over every combination of choices, so a quest can't be stranded by a choice. Options no path can open, and choices that close branches without the player being told, are warnings (`foreclosed`, `silent_closure`).
- **Fair play.** Closing a branch should be visible when it happens: a choice that closes others should have a `show` line or a dialogue line saying so. Being punished for having forgotten something is what the journal (and, later, the Quest Log's notices, section 13) are for.

### 7.5 `drops` (1.2)

Items that drop only for players on this step: bone dust from skeletons, a torn page from bookshelves. Through CommandDeck's loot rules.

```json
"drops": [
  { "from": { "mobs": "skeleton" }, "item": "bone_dust", "count": [1, 2], "chance": 0.5 },
  { "from": { "blocks": "bookshelf" }, "item": "torn_page", "chance": 0.2 } ]
```

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `from` | exactly one of `mobs` (an `npc` thing), `blocks` (a `block` thing), `lists` (drop list ids, game names) | | Required. Which drops it's added to |
| `item` | an `item` thing (one item) | | Required |
| `count` | `[min, max]`, whole, 1 to 64 | `[1, 1]` | |
| `chance` | 0 to 1 | 1 | The chance of the addition on each drop |

- **It drops only for a player whose own run has that step active.** Another player killing the same skeleton gets the game's drop alone. A shared quest answers for each participant.
- **Loot bonuses never multiply it.**
- **Counting is an objective's job:** a `collect` of the item, or `find`. The drop itself isn't progress.
- **A drop with no player behind it gets nothing:** a tree that collapses, a chest filled when the world was made. So `from: blocks` covers blocks a player breaks, and containers aren't offered.
- **CommandDeck's power check applies.** A game item within the zone's curve passes. A mod's own item has no power rating yet, so it's withheld until the operator lists it in CommandDeck's `LootApprovedItems` (or turns on `LootPowerOptIn`); QuestGenerator warns `drop_needs_approval` at start-up, naming the setting.
- **How it's registered** (for operators reading CommandDeck's log): one loot rule per entry, `kind: add`, `unique: true`, owner `questgenerator/<quest full id>/<step id>`, name `drop<n>`, with `when` the condition `questgenerator.step` … `is: active` about the player who killed or broke. They're removed on `/quest reload` and at shutdown; a dormant quest registers none.

**Checks:** `invalid` for `from` with none or more than one kind, an `item` that isn't one item, `count` out of range, or no `loot` in `engines`. Warnings `drop_needs_approval` (above) and `drop_unused` (no objective in this step or a later one counts the item).

**Not in 1.2:** making an item that already drops do so only on the quest (`gate`: it would stop it dropping for everyone else; a content mod can register its own gate rule with CommandDeck); rewards rolled from a drop list (Generous Operator 1.2).

## 8. Actions

Actions are what quests *do*. They appear in `setup`, `cleanup`, `on_start`, `on_complete`, `on_fail`, a spawn group's `on_pickup`, an option's `actions` (7.4), and dialogue outcomes. Each is an object with a `do` field naming the action. They run in list order. **Any action may have `if`,** a condition: when it isn't TRUE for the action's player (or the server, in shared quests), the action is skipped. `{ "do": "marker", "alias": "hunt.next", "if": { "type": "fact", "fact": "mode", "op": "eq", "value": "easy" } }`.

**Who an action is for:** in a personal quest, the instance's player. In a shared quest, `to` chooses: `player` (whoever triggered it: the one who picked up the egg, finished the step), `participants` (everyone in the instance), or `everyone` (everyone online). The default is shown per action. **`who`** (a condition, optional) narrows `participants` or `everyone` to the players it holds for ("everyone who brought crops").

| `do` | Fields | Default `to` | What it does |
| --- | --- | --- | --- |
| `set` | `fact`; `value`, or `roll`: a count (1.5) | `player` | Sets the fact (for that player, for `player`-scope facts). `roll` rolls the count now and sets the result (a target scaled to the players online) |
| `add` | `fact` (a `number`); `by`: whole (may be negative) | `player` | Adds to the fact |
| `say` | `npc`: an `npc` alias, or `this` (in `on_each` or an option's `actions`); `line`: text key; `channel`: `chat` or `overhead` (default `chat`); `radius`: whole (default 16) | `player` | The NPC says the line, in chat to the players it's for (named as the NPC), or over its head to everyone within `radius` |
| `message` | `line`: text key; `style`: `chat`, `popup`, `title` (default `chat`); `subtitle`: text key (optional, `popup` and `title` only) | `player` | A message from the quest itself, not an NPC. **`title`** is a banner across the middle of the screen (Hytale's event title, its major style), with `subtitle` under it; **`popup`** is the same banner in the game's lighter style. Both also put the line (and subtitle) in chat, so it's in the chat history and still arrives if the banner can't be shown. Use banners for a quest's big moments ("The turkeys have escaped!"), not every step: the tracker already shows progress |
| `announce` | `line`: text key | `everyone` | A server-wide line. Sent at most once per instance per `line` |
| `give` | `item`: a quest item's name (3.5); or `kit`: a kit id; `data`: an object of text values, each a text key, `{ "fact": "<name>" }` or literal text (optional) | `player` | Gives through Generous Operator, from the server, "for" the quest's mod, with the quest's title as the reason. A quest item is given only if the player doesn't already hold it. Rated by the power check like any kit. **`data`** is stamped onto the item for this instance (a note's title and directions: Generous Operator's per-gift data, asked for through Hal's Mapper); QuestGenerator keeps it with the instance, so a **reissue** carries the same data |
| `take_items` | `thing` (an `item` or `items` thing); `from`: `inventory`, `worn`, `all` (default `all`); `count`: whole or `all` (default `all`); `into`: an `npc` alias, or `destroy` (default `destroy`) | `player` | Removes matching items from the player (worn items included with `worn`/`all`) and moves them into the NPC's inventory. **What doesn't fit is destroyed, and logged.** Every taken stack is logged with the player, the quest and where it went |
| `apply_effect` | `effect`: effect id; `duration`: duration (optional, within the effect's bounds); `strength`: number (optional); `ends_with_quest`, `ends_with_step`: true or false (default false) | `player` | Applies a BuffEffects effect, with the quest instance and step as its source. With `ends_with_quest` or `ends_with_step`, it's removed when the instance or the step ends (a lantern for the tunnels). Refusals are logged, never fatal. Offline players get it at their next login |
| `remove_effect` | `effect`: effect id, or `from_quest`: true (everything this quest applied) | `player` | Removes the quest's own applications only |
| `cure_effects` | `tags`: list of BuffEffects cure tags, and/or `effects`: list of effect ids | `player` | Cures through BuffEffects' cure (any source's applications, as BuffEffects' rules allow a server caller), not only the quest's own (Christmas Cheer cures `naughty`) |
| `spawn_items` | `id`: spawn group id (required); `thing` (an `item` thing); `count` (1.5); `in`: an `area` alias; `placement`: `hidden-ground` or `ground` (default `hidden-ground`); `protect`: `none` or `owner` (default `none`; `owner` needs `setup: per-player`); `on_pickup`: actions | | Spawns items on the ground as item entities, as a mob drop would: kept from despawning, spaced so they don't merge, on valid ground. Each is recorded in the instance's ledger. `on_pickup` runs for the player who picks one up |
| `spawn_npcs` | `id`: spawn group id (required); `thing` (an `npc` thing); `count` (1.5); `at`: an alias (default the quest's first `location` alias); `within`: whole (default 8); `unharmable`: true or false (default false); `stay_in`: an `area` alias (optional); `wander`: whole (default 0) | | Spawns a group of NPCs, recorded in the ledger and removed at cleanup. With `stay_in`, an NPC that's been outside the area for 10 s is put back inside it at a random valid spot. How they behave (flee, follow, wander) is their role's, the content mod's |
| `despawn` | `spawns`: list of spawn group ids (items or NPCs), `alias`: an `npc` alias, or `this` (in `on_each` or an option's `actions`): true | | Removes the quest's own spawns that are left (ledger entries only) |
| `start_quest` | `quest`: quest id, this mod's or another's (fully qualified); `mode`: mode id (optional) | `player` | Starts another quest for the player (or, if shared, starts it). Another mod's quest that isn't installed or available does nothing (logged); guard the choice with `quest` … `is: available` so it isn't offered |
| `run_macro` | `macro`: CommandDeck macro or preset id; `as`: `console` or `player` (default `console`) | | Runs it through CommandDeck's integration API, logged there. Carried out from QuestGenerator 1.1 (1.0.x loaded and skipped it, `not_built`) |
| `command` (1.2) | `line`: a command; `undo`: a command (optional); `as`: `console` or `player` (default `console`) | | Runs `line` through CommandDeck, logged there. Placeholders: `{player}` (name), `{player_uuid}`, `{alias:<name>}` (`x y z`), `{alias:<name>.world}`, `{instance}`. Run as the console, a command that acts on a place usually needs its world: `... at {alias:skull} in {alias:skull.world}`. **`undo`** runs at the instance's cleanup, however it ends; it's in the ledger, so a crash doesn't lose it. The way to ask another mod to act (Dramatis to stage a scene) |
| `marker` | `alias`; `style`: `exact` or `vague` (default `vague`); `radius`: whole (for `vague`, default 32); `until`: `step_end` or `quest_end` (default `step_end`) | `player` | A map marker on the alias. **Sparing:** the server setting `QuestMarkers` (default on) turns all of them off. Drawn by Hal's Mapper's marker book when it's installed, otherwise by the game's own objective markers |
| `end_quest` | `as`: `complete` or `failed` | | Ends the instance at once, as if that terminal state were reached (cleanup runs) |
| `choose` | `option`: `"<step>/<option>"` | `player` | Chooses the option, if its step is active and the option open; otherwise does nothing (logged). How a dialogue answer picks an option |
| `close` | `options`: list of `"<step>/<option>"` | | Closes those options for good, as `closes` does (a timer ran out, the hunters got there first) |
| `swap_role` | `alias`: an `npc` alias; `to`: an `npc` thing (a single role); `restore`: true or false (default true) | | Replaces the NPC with one of the other role, in the same place, facing the same way, with the same share of health and the same name; the alias now names the new one. The friendly variant of a hostile mob (the truce), or the reverse. With `restore`, an NPC the quest didn't spawn is swapped back at cleanup. Logged in the ledger |
| `describe` | `alias`: a `location` alias; `style`: `detailed`, `terse` or `riddle` (default `riddle`); `route`: true or false (default false); `into`: a `text` fact (optional) | `player` | Tells the player about the place in words, from Hal's Mapper's describers (`halsmapper.places` §6): the place itself, or (with `route`) how to get there from where they stand. A style this install can't do yet falls back to `detailed`, then `terse`; with none, or without Hal's Mapper, nothing is said (logged). With `into`, the words are **kept** in the fact instead of said (for the player's language at that moment), to be put on a note (`give` with `data`) or shown later. |
| `place_block` | `block`: a `block` thing (one block id), or `mark_for`: a `location` alias (Hal's Mapper picks a block that doesn't belong there, `suggestMark`, when its installed version offers it), with `block` as the fallback when it has no answer; `at`: a `location` alias; `bury`: true or false (default false); `fill`: a kit id (containers only); `as`: a `location` alias name to record where it went | | Places a block. **`mark_for`** puts the mark in the air block just above `at`'s floor, standing on it (over a buried chest, that's the floor block that covers it); without Hal's Mapper and with no fallback `block`, nothing is placed (logged). **`bury`**: one block below the floor at `at`, with the floor block put back over it as its own kind, so nothing shows. **`fill`** (1.0.0, with Generous Operator 1.1.0's `intoContainer`; detected at run time): the container is filled from the kit by Generous Operator (its power check and log apply), so the player opens a chest **with the treasure in it**. **`fill` carries its own fallback**: if the chest wasn't filled (Generous Operator lacks the call, refused it, or the fill was still pending), **the first player to open that chest gets the kit** through Generous Operator, once, as the treasure; a pending fill is then cancelled. So the quest gives the kit **only on `fill`**, never also as the find step's `rewards`: one quest file works with or without the call, and the treasure never comes twice. The opening is QuestGenerator's own record of the placed block (any `use` of it), not an objective. Whoever takes the items has them: in a shared quest, it's loot. **Cleanup takes the contents with the block:** an untouched filled chest is emptied, then put back to what was there, so nothing spills into the world. The step still completes for the player who opened it. The ledger records what was there; **cleanup restores it only if the placed block is untouched** (an opened, emptied or broken chest is left as the players made it). Not for building: one block per action. **`facing`** (1.2): `north`, `east`, `south`, `west`, `up` or `down`, the way **the block's front** faces. A block placed unturned (rotation 0) faces south (+z), so `north` turns its front north. Or Hytale's own rotation number, 0 to 63: yaw + 4 × pitch + 16 × roll, each in quarter turns, so 0 faces south and `north` is 2. Default: the block's own. A facing the block can't take is ignored: it's placed its own way, with a line in `quests.log`. A standing coffin stands |
| `highlight` | `alias`: a `location` alias (or `<route>.next`); `effect`: a particle effect id (default: a white beam, the game's `Lore_Note_Glow`, at the block's centre); `until`: `step_end` or `quest_end` (default `step_end`) | `player` | A glow at the place, **seen only by the action's players**, refreshed every 2 s while they're within 48 blocks. With `<route>.next`, it moves on as nodes are reached |
| `hytale.set_game_flag` | `flag`: name; `level`: whole (default 1), or `raise`: whole | | Sets one of Hytale's server-wide game flags, which items, interactions and NPC roles can test with no code. **A flag is on or off: write `flag` alone, and it goes from 0 to 1.** `level` and `raise` are kept for flags Hytale itself gives levels: `level` sets that level, and `raise` makes it at least that level, never lower, so two players finishing the same quest don't raise it twice. Neither adds up: a counter is a different thing (13). Hytale only (elsewhere it's skipped and logged). Carried out from 1.0.1 |
| `hytale.change_reputation` | `group`: reputation group id; `by`: whole (may be negative) | `player` | Changes the player's standing with a Hytale reputation group. Hytale only |

Every action that touches the world or a player is logged in `quests.log` with the quest, the instance, the step and the player.

## 9. Questgivers (`kind: giver`)

A giver makes an NPC offer or start quests. It doesn't change the NPC's own definition: without QuestGenerator, the NPC is an ordinary NPC.

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `format`, `format_version`, `kind` | | | |
| `id` | local id | | Required |
| `npc` | NPC role id, per game: `{ "hytale": "<role id>" }` | | Required. Every NPC of that role is this giver |
| `offers` | list of quest ids, local only (this mod's own) | none | Quests with `availability.start: giver`. A giver with no offers only talks (its `dialogue`) |
| `trigger` | `use`, `approach` | `use` | `use`: the player uses (talks to) the NPC. `approach`: the player comes within `radius` |
| `radius` | whole (blocks) | 6 | With `approach` |
| `pick` | `menu`, `random` | `menu` | `menu`: the dialogue offers each available quest as a choice (needs `dialogue`). `random`: one available quest is picked at random, by `offer_weight`, and **starts at once** |
| `dialogue` | dialogue id | none | The NPC's dialogue. Required with `pick: menu`, and for a giver with no offers |
| `cooldown` | duration | none | After a quest from this giver ends for a player, how long before the giver offers again to that player |
| `name` | text key | the role's `NameTranslationKey` | **The name over the NPC's head**. QuestGenerator sets a nameplate on every giver NPC it places or spawns, and on its recorded givers at boot; Hytale shows none otherwise. Without `name` or a role name key, no nameplate |
| `place` | `none`, `spawn`, `prefab` | `none` | Where QuestGenerator puts one of this giver's NPC if none exists: `spawn`, near world spawn on first load; `prefab`, near the nearest prefab of `prefab_kind` (Hal's Mapper). Recorded like a spawn (by UUID), never placed twice. `none`: the mod or the world provides it. Operators: `/quest giver place <giver> [here]`, `/quest giver remove <giver>` |
| `prefab_kind` | prefab kind | | With `place: prefab` |

- **Only available quests are offered:** `requires` holds, not on cooldown, not already running for that player, and switched on.
- **The quest's `npc` alias with `fill: giver`** is the very NPC the player used or approached.
- A giver with `trigger: approach` checks each player at most once a second, and never starts a second quest while one from it is running for that player.

## 10. Dialogue (`kind: dialogue`)

| Field | Type | Meaning |
| --- | --- | --- |
| `format`, `format_version`, `kind` | | |
| `id` | local id | Required |
| `quest` | quest id (your own mod's) | Optional. With it, the dialogue's conditions and actions may name that quest's facts, steps, options, aliases and quest items, for the talking player's instance of it. With no instance, those conditions are UNKNOWN (the choice is hidden) and those actions do nothing. Without it, only conditions and actions that need no quest are allowed (`unknown_ref`) |
| `entries` | list of `{ "requires": condition, "node": node id }` | Required. When the dialogue opens, the first entry whose condition holds (or has none) picks the first node |
| `nodes` | object: node id → node | Required |

A **node:**

| Field | Type | Meaning |
| --- | --- | --- |
| `line` | text key | Required. What the NPC says |
| `choices` | list | The player's answers. None: the conversation ends after the line |

A **choice:**

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `line` | text key | | Required. What the player says |
| `requires` | condition | none | Shown only when it holds |
| `hint` | text key | none | If set, the choice is shown greyed out with this when `requires` is false or it's on `cooldown` (with the time left), instead of hidden, if hints are on (1.6). Allowed on a choice with neither, where it's never shown |
| `keyword` | text key | none | **Keyword dialogue,** EverQuest style: the NPC's line shows it in [brackets], and saying it in chat near the NPC (within 8 blocks, matched as the `speak` objective matches) picks this choice, as clicking it does. A node whose choices all have keywords works with chat alone |
| `cooldown` | duration | none | Per player: once chosen, unavailable for this long |
| `actions` | actions (8) | none | Run when chosen |
| `goto` | node id | none | The next node. None: the conversation ends |
| `offer` | quest id, local only | none | Starts that quest for the player (it must be one of the giver's `offers` and available) |
| `list` | `server`, `offered` | none | Opens a list of quests to start: `server`, the server's own constructor-made quests (the `default` pack); `offered`, every quest with `start: offer` available to the player. The "[more]" answer |

A dialogue answer can choose a quest's option with the `choose` action (7.4), so talking is one more way of choosing. Conditions in dialogue are evaluated for the player talking. A dialogue may be used by a giver, or named by a quest's objective (`talk`).

## 11. Conditions

**The format is CommandDeck's shared one** (`commanddeck.conditions`): an object with a `type` and its fields; `all`, `any` and `not` combine them; every condition answers TRUE, FALSE or UNKNOWN. **Every shared type works here** (`item_count`, `in_area`, `distance`, `time_of_day`, `wearing`, `wielding`, `near_entity` and the rest), and so do namespaced types other mods register (`buffeffects.has_effect`).

**Free from the game**: QuestGenerator uses CommandDeck's shared condition types (CommandDeck's published conditions format), and **requires CommandDeck 1.3.0** (conditions 1.1; **QuestGenerator 1.1 requires 1.4.1**), which defines everything QuestGenerator asked for:
- **Places:** `zone` is Hytale's environment, and takes `tag[]`: `{ "type": "zone", "tag": ["core:cave"] }` is "underground", `core:dungeon` a dungeon. There is no separate `environment` type.
- **The player's state:** `game_mode` (`mode[]`, game ids like `hytale:Adventure`), `movement` (`state[]`: `sprinting`, `gliding`, `swimming`, `crouching`, `in_air`, `on_ground`), `out_of_combat` (`for`), `alive`, `is_player`, `has_permission`, `light_level` (sky, block or either, as a percent of the brightest).
- **The server:** `players_online`.
- **Hytale only:** `hytale.moon_phase` (`phase[]`: Hytale's numbers, 0 is full, or `full`, `gibbous`, `half`, `crescent`, `new`; no waxing or waning), `hytale.game_flag` (`flag`, `op` default `ge`, `level` default 1), `hytale.reputation`, `hytale.memory`.
- **Subjects can be any entity,** not only players (11.1). Player-only types answer UNKNOWN for anything else.

**Rain, holding, the moon**: "in the rain" is the shared `weather` type (`category: ["core:rain"]`); "while holding" is `wielding` or `item_count`, and "while holding it for 20 seconds" wraps either in `held`; night is `is_night`. The moon is `hytale.moon_phase` (above).

**CommandDeck's `block` condition** (is this block there, in this state?) may be written by its plain name, `block`, without a namespace (1.2). With an alias for its place (11.3) it tests a quest's own block: `{ "type": "block", "at": { "alias": "coffin" }, "state": ["hytale:Open"] }` in a `wait` `until`.

**How often conditions are looked at:** `completes_on`, `held` and `wait` `until` are checked on every event that touches the instance, and at least once a second while the player is online. A state that lasts a few seconds is caught; for anything shorter, use the `event` objective (7.2.2).

**Checked before the server sees them:** every condition CommandDeck answers is run through CommandDeck's own `validate`, in the checker (`condition_schema`, an error) and at start-up (a warning: "CommandDeck can't answer it, so the condition is never true").

**`hint` on a condition:** in quest and dialogue files, any condition may carry `hint`, a text key: what the journal says when that condition is what's blocking ("Needs: the Bunny's trust"). It's QuestGenerator's addition to the shared format, read only here. A `requires` whose blockers all have hints never warns `invisible_blocker`.

### 11.1 Subject

A condition's `subject` may be an `npc` or `player` alias ("the bear is below half health"), or `this` (in `on_each` and option actions, as for actions). Anything else is passed unchanged to CommandDeck (its placeholders, a UUID). Unless a condition names its `subject`, it's about **the player it's being evaluated for**: the instance's player in a personal quest; each participant in turn where a shared quest evaluates per participant (`requires` of a shared step, a reward's `who`); and the server, for a shared quest's `completes_on` and `fails_if`, where a player-based condition is UNKNOWN.

### 11.2 QuestGenerator's types

| `type` | Fields | True when |
| --- | --- | --- |
| `step` | `step`: step id; `is`: `active`, `complete`, `failed`, `ended` (complete or failed); `quest`: quest id (optional) | That step of this instance is in that state. With `quest`, that step of the subject's instance of another quest, ended or not; only **silent quests'** steps can be read this way (`unknown_ref` otherwise), so ordinary quests stay private and are read through `exports` |
| `fact` | `fact`; `op`; `value`: a value, or `{ "fact": "<name>" }` to compare two facts | The fact (for the subject, if `player`-scope) compares as given (`crops_in` ≥ `crops_needed`) |
| `quest` | `quest`: quest id (another mod's, fully qualified, allowed); `is`: `active`, `complete`, `failed`, `never`, `available` | The subject has (or, for a shared quest, the server has) that quest in that state; `never`: it never started; `available`: it's loaded, switched on and could start for the subject now. A quest from a mod that isn't installed is FALSE for every state, never UNKNOWN |
| `near` (1.1) | `at`: a `location` alias, or a qualified place name; `within`: whole, 1 to 128 (default 8) | The subject is within `within` blocks of it, in the same world. FALSE while the alias is unfilled or the place unregistered. Usable in `held` ("sing for 10 seconds at the village") |
| `installed` | `mod`: a mod id | That mod is loaded on this server ("if Hal's Mapper is here") |
| `export` | `quest`: quest id; `fact`: an exported fact; `op`; `value` | Another quest's exported fact compares as given |
| `occasion` | `occasion`: occasion id; `is`: `active`, `ended` | The occasion is active today, as the registered occasion source answers (`Also` included); `ended`: the occurrence that started this instance has ended. UNKNOWN when no source is registered (Calendar & Seasons missing) |
| `spawns_left` | `spawns`: list of spawn group ids (items or NPCs); `op`; `value` | The number of those spawns still in the world compares as given ("no eggs left", "no turkeys left": `op: eq`, `value: 0`) |
| `time_up` | none | The instance's `time_limit` (or `manual_time_limit`) has passed |
| `timer_left` | `step`: step id; `op`; `value`: duration | The step's timer has that much left |
| `objective` | `objective`: objective id; `op`; `value` | That objective's progress for the subject compares as given |
| `entered` | `entry`: entry id; `first`: true or false (optional) | The instance was entered that way (3.2); with `first: true`, that was the first way in |
| `chosen` | `option`: `"<step>/<option>"`; `is`: `chosen`, `open`, `closed` | The option was chosen; is open now; or is closed (closed by a choice or `close`, or its step ended without it). With `choose_for: player`, for the subject |
| `filled` | `alias`; `by`: `first` or `otherwise` (1.2, optional) | The alias has filled (with `by`, by its own definition or by its `otherwise`, 6.2; `by` on an alias without `otherwise` is `invalid`). FALSE for an `optional` alias that couldn't, so a quest can take another road ("reach the deep chamber" if Hal's Mapper found one, "go underground" if not). The validator checks both roads |
| `held` | `of`: a condition; `for`: duration | `of` has been TRUE, without a break, for at least `for` ("stand together near the host for 20 seconds"; "keep the lantern lit until dawn"). UNKNOWN breaks the run |

**What QuestGenerator does with UNKNOWN:** a `requires` that's UNKNOWN doesn't activate the step; a `completes_on` or `fails_if` that's UNKNOWN does nothing. The journal shows "can't check yet" for an active step whose conditions are UNKNOWN.

### 11.3 A place in a condition (1.2)

**In any condition a quest writes, `{ "alias": "<name>" }` stands for that alias's place.** QuestGenerator replaces it before CommandDeck sees the condition:
- **As the `subject`,** the condition is asked with that place as its `{here}`. AnimatedDeco's conditions answer about their subject's place: `{ "type": "animateddeco.reacting", "subject": { "alias": "skull" } }`.
- **In any other field,** it becomes the place in CommandDeck's block position form, `[x, y, z]`, with `world` added only for a place outside the default world.
- **An unfilled alias makes the condition UNKNOWN.**
- **"Here" is any place an alias can hold.** Today that's a position. Once Proscenium names places and sites, an alias filled from one works the same way, and in a field other than `subject` the site is passed as itself, not as x, y, z (reserved, 13).

## 12. Loading and validating

**Refused** (the quest isn't loaded; the message names file, id, pointer):

| Code | Meaning |
| --- | --- |
| `invalid` | Not valid against this format (a missing required field, a wrong type, a bad id, a bad duration or count) |
| `unknown_field` | A field this version doesn't know |
| `unknown_ref` | A fact, alias, thing, step, spawn group, objective, dialogue or node that isn't declared in this quest, or an id in an installed mod that doesn't exist |
| `unbound_thing` | A binding file that doesn't bind every thing |
| `duplicate_binding` | An inline binding and a binding file for the same game |
| `unreachable` | A step no path from the start can activate |
| `dead_end` | A non-terminal step with no path to a terminal step, for some combination of choices (7.4) |
| `lost_item` | A quest item a later step needs, with `reobtain: none`, or with `reobtain: reissue` and a kit not marked `reissuable` |
| `cycle` | Steps that activate each other in a loop, without `repeatable` |
| `no_refill` | An `npc` alias without `refill` |
| `unknown_mode` | A `mode` used (in `start_quest`, a condition on the `mode` fact, or `/quest start`) that the quest doesn't list |

**Warnings** (loads; shown to the author in the constructor and written to the server's `quests.log` as `check` lines):

| Code | Meaning |
| --- | --- |
| `invisible_blocker` | A `requires` that reads a fact, export or other quest no text in this quest mentions, with no `hint` |
| `missing_text` | A text key with no translation |
| `engine_not_listed` | Uses effects without listing the engine |
| `excessive` | A reward or quest-item kit Generous Operator's power check would refuse as `excessive` (above the power curve, with no operator opt-in), or that QuestGenerator rates above the quest's budget: the quest is OP |
| `takes_items` | Uses `take_items` with `into: destroy`, or `take_items` on worn items: shown so operators know |
| `excessive_boon` | A boon reward or `apply_effect` rated above +1 step by BuffEffects, or lasting over an hour. **Not yet written by QuestGenerator 1.1:** defined, not emitted |
| `foreclosed` | An option that every path closes before it can open: it can never be chosen |
| `not_built` (1.0.1) | An action this QuestGenerator loads but doesn't carry out yet (in 1.0.1: `run_macro`, `hytale.change_reputation`; QuestGenerator 1.1 carries out `run_macro`). The quest loads and the action is skipped; this says so once at load |
| `retired_reference` (1.1) | A `start_quest` action or a giver's `offers` naming a retired quest: it never starts |
| `no_fallback` (1.2) | A `perform` without `if_lost`: the author is asked to choose |
| `drop_needs_approval` (1.2) | A `drops` item that's a mod's own, withheld by CommandDeck's power check until the operator approves it (7.5). Written at start-up, since only the game knows whose item it is |
| `drop_unused` (1.2) | A `drops` item no objective in this step or a later one counts |
| `condition_schema` (1.2) | A condition CommandDeck can't answer as written (a field of the wrong type, or one its type doesn't have). An error in the checker; at start-up, a warning |
| `silent_closure` | An option that closes others, with no `show` line and no dialogue answer naming it: the player can't see the branch closing |

**Dormant** (loaded, listed, never offered; one log line): a listed engine isn't installed, or lacks a capability the quest needs (1.2: `within_area`, `bind_native_use`, live spawners; the Quest Log names the mod: "Needs a newer CustomAffordances"); no binding for this game; a reference into a mod that isn't installed (that part is skipped; the quest is dormant only if a step, alias or reward can't work without it).

**Server overrides** replace or disable a quest, giver or dialogue by full id, with `based_on`. Alias moves (6.2) are overrides too.

## 13. Reserved for later 1.x versions

Taken now, defined later. A 1.0 reader refuses each by name, as `invalid` with the message `"<name>" is reserved for a later format`:
- **Objectives moved out of the draft at the freeze** (the 1.0.0 engine has no game event for them): `affect` (an effect applied to a target, from BuffEffects' applied event; with the validator error `needs_effects`), and `offer` (an item dropped at a place, pending a check of what the game reports when an item is dropped).
- **`describe` with `onto: note`:** the directions written on Hal's Mapper's own note item (`writeNote`), unlocked by checkpoints, for Medium and Hard treasure.
- **Objectives:** `deliver_player`, `use_item_on` (1.0 covers it as `use` with `holding`), `escort`, `race`, `carry`, `hold`, `world_state`, `travel` (walk 5 km), `catch` (1.0 covers catching a spawn group as `use` with `spawns`).
- **Actions:** `react` (NPC reactions: treat or trick), `follow` (a follower NPC for an effect's duration), `steal` (take an item and drop it elsewhere), `truce`, `movement`.
- **Notices** are silent quests (3.6), so they need no names of their own. Reserved for the Quest Log: the `noticed` list that shows silent steps' journal lines. (Hytale's memories are CommandDeck's `hytale.memory`, defined in 1.3.0.)
- **Named NPCs:** `npc` alias `fill: ask` (cast when a player asks a generic NPC its name) and a `name` action (give it a name it keeps).
- **Objectives:** `heal` (healing by any means, not only effects), pending a probe. (The condition names reserved here earlier are all defined by CommandDeck 1.3.0.)
- **For the targets**: fields `frame` (on quests and steps: patron, stated and true motive, the giver's reliability, register), `while` (on objectives: a condition at the moment of progress), `reframes` (on steps); scope `progress: group`; the condition `seen_by` (an NPC noticed the player; needs a perception probe); the action `combine` (an epic's transfer ritual).
- **`clear` with `destroy: true`:** destroying the spawner itself, rather than outpacing it.
- **Counters:** a server-wide or per-player number a quest adds to and conditions compare. Name reserved: the action `count`. The condition to compare one is CommandDeck's shared `counter` type, which already exists there; QuestGenerator's counters will feed it.
- **Sites in conditions:** once Proscenium names places and sites, an alias filled from one passes the site itself to a condition (11.3).
- **Fields:** `costume` (worn-set scoring), alias kinds `settlement` and `item`, `player` alias `who: occasion` (the birthday player), message `except` (everyone but one player), giver `markers` (markers on moving NPCs), `opt_in` on players.

These come from quests being planned: holiday quests (the objectives, actions and fields) and longer epics (notices and named NPCs). `swap_role` (section 8) already covers the truce's role variant; `truce` is kept for the rest of it.

## 14. Examples

### 14.1 The Easter Egg Hunt (Calendar & Seasons)

`questgenerator/quests/easter-egg-hunt.json`:

```json
{
  "format": "questgenerator.quests", "format_version": "1.0", "kind": "quest",
  "id": "easter-egg-hunt",
  "type": "occasion",
  "title": "cs.quest.egghunt.title",
  "summary": "cs.quest.egghunt.summary",
  "zone": 1, "band": "errand",
  "scope": { "progress": "shared", "finish": "top", "setup": "shared", "join": "all-online" },
  "availability": { "start": "auto", "occasion": "easter", "repeat": "per-occurrence",
                    "manual_time_limit": "30m" },
  "engines": ["rewards"],

  "things": {
    "egg":       { "kind": "item" },
    "gold_egg":  { "kind": "item" },
    "bunny_npc": { "kind": "npc" }
  },

  "facts": {
    "eggs_found": { "type": "number", "scope": "player", "default": 0 },
    "found_gold": { "type": "flag",   "scope": "player", "default": false }
  },

  "aliases": {
    "home":  { "kind": "location", "anchor": "world-spawn", "movable": true },
    "bunny": { "kind": "npc", "thing": "bunny_npc", "fill": "spawn", "at": "home", "within": 32,
               "wander": 16, "unharmable": true, "refill": "respawn-home" },
    "field": { "kind": "area", "shape": "sphere", "centre": "bunny", "radius": 96 }
  },

  "setup": [
    { "do": "spawn_items", "id": "eggs", "thing": "egg", "in": "field", "placement": "hidden-ground",
      "count": { "base": "4d6+20", "per_player": 5, "max": 100 } },
    { "do": "spawn_items", "id": "gold", "thing": "gold_egg", "in": "field", "placement": "hidden-ground",
      "count": 1,
      "on_pickup": [
        { "do": "set", "fact": "found_gold", "value": true },
        { "do": "announce", "line": "cs.quest.egghunt.gold" } ] },
    { "do": "announce", "line": "cs.quest.egghunt.start" }
  ],

  "steps": [
    { "id": "hunt",
      "journal": "cs.quest.egghunt.hunt",
      "objectives": [
        { "type": "find", "spawns": ["eggs", "gold"], "count": 1, "count_into": "eggs_found",
          "show": "cs.quest.egghunt.found", "leaderboard": 5 } ],
      "completes_on": { "type": "any", "of": [
        { "type": "occasion", "occasion": "easter", "is": "ended" },
        { "type": "spawns_left", "spawns": ["eggs", "gold"], "op": "eq", "value": 0 },
        { "type": "time_up" } ] } },

    { "id": "done", "terminal": "complete",
      "requires": { "type": "step", "step": "hunt", "is": "complete" },
      "on_start": [ { "do": "announce", "line": "cs.quest.egghunt.end" } ],
      "rewards": [
        { "kit": "cs-easter-golden", "to": "top", "n": 1, "tally": "eggs_found", "ties": "all",
          "reason": "cs.quest.egghunt.winner" },
        { "kit": "cs-easter-hunt-thanks", "to": "who",
          "who": { "type": "fact", "fact": "eggs_found", "op": "ge", "value": 1 },
          "reason": "cs.quest.egghunt.thanks" } ] }
  ],

  "cleanup": [ { "do": "despawn", "spawns": ["eggs", "gold"] } ]
}
```

Notes:
- The `find` objective has `count: 1`, so finding any egg completes the participant's objective, while `count_into` keeps counting every egg; the step itself completes for everyone through `completes_on`. The leaderboard ranks `eggs_found`.
- The Bunny is despawned at cleanup by its alias's default (`despawn: true`).
- `cs.quest.egghunt.end` chooses its own wording for a winner, a tie or nobody, using `{players}` and `{count}`; that's Calendar & Seasons' text, not the format's.
- **The Bunny's hints** are a giver with no offers: `questgenerator/givers/easter-bunny.json` names `CS_Easter_Bunny` and the dialogue `egghunt-bunny`, whose nodes use `requires` on this quest's state (`{ "type": "quest", "quest": "easter-egg-hunt", "is": "active" }`) and a 10-minute `cooldown` on the hint choice.

`questgenerator/bindings/hytale/easter-egg-hunt.json`:

```json
{
  "format": "questgenerator.quests", "format_version": "1.0", "kind": "binding",
  "quest": "easter-egg-hunt", "game": "hytale",
  "things": {
    "egg": { "pick": [
      { "item": "CS_Easter_Egg_Red",    "weight": 1 },
      { "item": "CS_Easter_Egg_Blue",   "weight": 1 },
      { "item": "CS_Easter_Egg_Yellow", "weight": 1 },
      { "item": "CS_Easter_Egg_Green",  "weight": 1 },
      { "item": "CS_Easter_Egg_Purple", "weight": 1 },
      { "item": "CS_Easter_Egg_Pink",   "weight": 1 } ] },
    "gold_egg":  { "item": "CS_Easter_Egg_Gold" },
    "bunny_npc": { "npc": "CS_Easter_Bunny" }
  }
}
```

### 14.2 The Imperial Officer (two timed quests from one giver)

The first test of timed, branching steps. The content (the officer, his lines, the Rebel effect, his attack on marked players) is the content mod's; the officer's role attacks players carrying the Rebel effect by itself (an NPC role target filter), so the quest only applies the mark.

`questgenerator/givers/imperial-officer.json`:

```json
{
  "format": "questgenerator.quests", "format_version": "1.0", "kind": "giver",
  "id": "imperial-officer",
  "npc": { "hytale": "CS_Imperial_Officer" },
  "offers": ["confiscate-weapons", "collect-taxes"],
  "trigger": "approach", "radius": 6,
  "pick": "random",
  "cooldown": "10m"
}
```

`questgenerator/quests/confiscate-weapons.json`:

```json
{
  "format": "questgenerator.quests", "format_version": "1.0", "kind": "quest",
  "id": "confiscate-weapons",
  "type": "occasion",
  "title": "cs.quest.confiscate.title",
  "zone": 1, "band": "errand",
  "scope": { "progress": "personal" },
  "availability": { "start": "giver", "occasion": "independence-day", "repeat": "always",
                    "offer_weight": 1,
                    "requires": { "type": "not", "of":
                      { "type": "buffeffects.has_effect", "effect": "rebel" } } },
  "engines": ["effects"],

  "things": {
    "weapons":     { "kind": "items" },
    "officer_npc": { "kind": "npc" }
  },

  "aliases": {
    "officer": { "kind": "npc", "thing": "officer_npc", "fill": "giver", "refill": "fail-quest" }
  },

  "steps": [
    { "id": "comply",
      "objectives": [ { "type": "use", "target": "officer", "show": "cs.quest.confiscate.comply" } ],
      "on_complete": [
        { "do": "take_items", "thing": "weapons", "from": "all", "into": "officer" } ] },

    { "id": "warning",
      "timer": { "duration": "20s", "on_expire": "complete", "offline": "fail",
                 "display": "effect" },
      "on_start": [ { "do": "say", "npc": "officer", "line": "cs.officer.confiscate.demand" } ],
      "on_fail":  [ { "do": "apply_effect", "effect": "rebel" } ] },

    { "id": "last-chance",
      "requires": { "type": "step", "step": "warning", "is": "complete" },
      "timer": { "duration": "10s", "on_expire": "fail", "offline": "fail",
                 "display": "effect" },
      "on_start": [ { "do": "say", "npc": "officer", "line": "cs.officer.confiscate.warning" } ],
      "on_fail": [
        { "do": "say", "npc": "officer", "line": "cs.officer.failed" },
        { "do": "apply_effect", "effect": "rebel" } ] },

    { "id": "complied", "terminal": "complete",
      "requires": { "type": "step", "step": "comply", "is": "complete" },
      "on_start": [ { "do": "say", "npc": "officer", "line": "cs.officer.thanks" } ] },

    { "id": "rebel", "terminal": "failed",
      "requires": { "type": "any", "of": [
        { "type": "step", "step": "warning",     "is": "failed" },
        { "type": "step", "step": "last-chance", "is": "failed" } ] } }
  ]
}
```

`questgenerator/bindings/hytale/confiscate-weapons.json`:

```json
{
  "format": "questgenerator.quests", "format_version": "1.0", "kind": "binding",
  "quest": "confiscate-weapons", "game": "hytale",
  "things": {
    "weapons":     { "match": [ { "tag": "calendarseasons:weapons" } ] },
    "officer_npc": { "npc": "CS_Imperial_Officer" }
  }
}
```

How it runs:
- The player comes within 6 blocks; the giver picks one of its two quests (weights 1:1) and starts it. `comply` and `warning` are both active from the start; the officer says the demand (0 s); the countdown icon shows 20 s.
- **The player uses the officer within 30 s** (two timers: 20 s on `warning`, then 10 s on `last-chance`): `comply` completes, the weapons move into the officer's inventory (any that don't fit are destroyed and logged), `complied` is reached, and the quest ends; the timers stop with it.
- **They don't:** at 20 s `warning` completes and `last-chance` starts (the warning line, 10 s on the icon); at 30 s it fails: the failure line, the Rebel effect, and `rebel` ends the quest as failed. The officer's role attacks players carrying the effect.
- **They log off while the clock runs:** `offline: fail` fails the running timer step; its `on_fail` applies the Rebel effect at their next login.
- **The Rebel effect's own rules** (removed on death, on July 5, after 30 minutes) are its definition in BuffEffects, not the quest's. While it's on, `requires` keeps the officer from starting another quest for that player.
- `collect-taxes` is the same with its own lines and `"things": { "taxable": { "kind": "items" } }`, bound to the content mod's precious-metal tag (gold and silver bars and equipment); it's not repeated here.
- `takes_items` is written to `quests.log` as a `check` line at load for both quests (and shown in the constructor's readout for a quest made there). Operators can switch either off with an override, like any quest. Taking isn't a reward, so the power check doesn't rate it.

The `"rebel"` effect and the tag `calendarseasons:weapons` are short forms because they're the content mod's own; another mod's quest would write `Hledjolf:CalendarSeasons/rebel`.
