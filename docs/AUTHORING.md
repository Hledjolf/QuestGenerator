# Writing quests for QuestGenerator

QuestGenerator runs quests that other mods ship as data. You don't need to write any code, and you don't need QuestGenerator's source. A quest pack is an ordinary Hytale mod holding JSON files and a language file. QuestGenerator finds them when the server starts, checks them, and runs them.

This guide shows how to package a quest. **`quest-format.md`**, beside it, is the reference: every field, its type, its default and its limits. **`quest-format.schema.json`** checks a file's shape in any editor that reads JSON Schema. The two examples in `examples/` load as they are.

## 1. What a quest pack looks like

```
MyFirstQuest/
├── manifest.json
├── questgenerator/
│   └── quests/
│       └── gather-logs.json          one quest per file
├── Server/
│   └── Languages/
│       └── en-US/
│           └── myfirstquest.lang     the text players read
└── generousoperator/
    └── catalog.json                  your reward kits (only if you give rewards)
```

- **Quest files go anywhere under `questgenerator/`.** Sub-folders are up to you. File names don't matter; the `id` inside does.
- **The pack can be data only,** with no Java and no `Main` in its manifest. **Ship it as a `.zip`**, with `manifest.json` at the top of the zip, and put it in the server's `mods/` folder like any mod. Don't ship a data-only pack as a `.jar`: a jar with a manifest and no code stops the server booting. The manifest needs `Group`, `Name`, `Version` and `ServerVersion`, plus the dependencies below; the examples' manifests are complete.
- **Without QuestGenerator installed, nothing happens.** The files are never read. Your pack doesn't break the server, and it needs no hard dependency.

### The manifest

List QuestGenerator as optional, so the pack loads with or without it:

```json
"OptionalDependencies": { "Hledjolf:QuestGenerator": ">=1.0.0" }
```

If you give rewards from your own kits, list Generous Operator too (`"Hledjolf:GenerousOperator": ">=1.1.0"`). QuestGenerator always requires it, so it's there whenever your quests run.

## 2. Ids

- **Your own ids are short:** `gather-logs`, `lantern-thanks`. Lower case, digits, `_` and `-`, at most 64 characters.
- **Everyone else's are in full:** `<mod id>/<id>`, where the mod id is your manifest's `Group:Name`. Your quest is `YourName:MyFirstQuest/gather-logs` to other mods and to `/quest start`. Another mod's kit is `Hledjolf:SpellCrafter/spells-starter`.
- **Ids are forever.** Once you've shipped a quest, don't rename it or its steps: players' saved progress refers to them. A renamed step lists its old id in `replaces`.

## 3. Text

Players never see the JSON. Every text field is a **translation key**, looked up in your language file.

- **The key is the file's name plus the line's name.** In `myfirstquest.lang`, the line `logs.title = Firewood` is the key `myfirstquest.logs.title`.
- **A key with no line** shows as the key itself, and QuestGenerator warns (`missing_text`). That's the usual sign of a typo.
- **Placeholders** such as `{player}`, `{count}` and `{time_left}` are filled in for you (`quest-format.md` 1.6).

## 4. Game ids live in bindings

A quest names its items, blocks and NPCs by your own local names (`logs`, `torch`, `villager`). A **binding** says which game ids fill them. That keeps the quest's shape separate from one game's item names.

```json
"things":   { "logs": { "kind": "items" } },
"bindings": { "hytale": { "things": { "logs": { "match": [ { "tag": "hytale:Type=Trunk" } ] } } } }
```

`kind` is `item` (one item), `items` (any of a set), `block`, or `npc`. A thing with no binding for the game makes the quest **dormant** there: it loads, but it's never offered.

**Any wild creature** (from 1.2): `{ "match": [ { "tag": "hytale:creature" } ] }` on an `npc` thing is every animal and monster: the wild NPC groups, and the wild roles Hytale puts in no group (the lobster, crab, bat, ghoul, wraith and others). Townsfolk, merchants, temple NPCs and tamed animals are left out. `/quest creatures` lists what it covers on a server, and `/quest creatures Lobster` says whether one role counts and why.

The list is data, `questgenerator/creatures/hytale.json` in QuestGenerator's jar. Your mod adds its own monsters with a file of its own at `questgenerator/creatures/<name>.json`:

```json
{ "format": "questgenerator.creatures", "format_version": "1.0", "game": "hytale",
  "groups": [ "MyMod_Beasts" ], "roles": [ "MyMod_Ogre", "MyMod_Imp_*" ], "leave_out": [ "MyMod_Pet_*" ] }
```

`groups` are Hytale NPC groups, `roles` are role ids, and `*` stands for any run of characters. Every mod's files add up, and a role any file leaves out never counts.

## 5. Your first quest

`examples/minimal/` is the smallest useful quest: collect five logs. It's offered in the Quest Log's **Offered** tab, and it ends with a message. Read it beside `quest-format.md` sections 3 and 7.

- **Every quest needs** `format`, `format_version` (`"1.0"`), `kind`, `id`, `type`, `title`, `zone`, `band`, `scope`, `availability`, and `steps` with at least one **terminal** step.
- **`zone`** (1 to 4) and **`band`** (`errand`, `standard`, `hard`, `boss`) size the quest. They decide what rewards fit (section 7).
- **Steps form a graph.** A step becomes active when its `requires` is true. `{ "type": "step", "step": "gather", "is": "complete" }` chains one step after another.
- **`availability.start`:** `offer` lists it in the Quest Log for the player to accept. `giver` has an NPC offer it (section 6). `auto` starts it when its requirements hold. `command` starts it only for an operator (`/quest start`).

## 6. A fuller quest

`examples/complete/` is a short quest pack. It has:
- a Kweebec villager filled from the nearest one;
- gather, craft and place steps, with hints;
- a choice the player makes by saying a word in chat;
- a reward from the pack's own kit.

It shows the pieces most quests use:
- **Aliases** fill roles for each run of a quest: the nearest Kweebec, a place, an area (section 6 of the reference). `refill` says what to do if the NPC dies or leaves.
- **Hints** sit under an objective's line in the Quest Log. Operators can turn them off server-wide.
- **Choices** are ways forward: whichever the player takes first completes the step. A later quest can read which one was taken, if you `export` it.
- **Givers** (`kind: giver`) make an NPC offer quests, with a dialogue tree (`kind: dialogue`). They're in sections 9 and 10 of the reference, and the Guide in Hal's Kweebec Tutorial (mod id `Hledjolf:HytaleTutorial`) is a working example. An answer's actions run even when the dialogue isn't about a quest. **If a later quest should know what the player did there,** record it with KnowItAll, so that it's in the player's notes and the later quest can ask for it.

## 7. Rewards

Rewards are **Generous Operator kits**. QuestGenerator asks Generous Operator to give them, so every reward passes Generous Operator's checks and goes in its gift log.

- **Ship your kits in your own mod,** in `generousoperator/catalog.json` (Generous Operator's published `generousoperator.catalog` format). Name them from your quests by their short id: `"rewards": [ { "kit": "lantern-thanks", "to": "all" } ]`.
- **Another mod's kits** are named in full: `Hledjolf:SpellCrafter/spells-starter`. **Generous Operator doesn't trust a pack with another mod's kits by default:** your own kits are given, but another mod's are refused as `not_trusted` until the server's operator turns on "<your mod> may give other mods' kits" in Generous Operator's settings. Ship your own kits wherever you can.
- **The power check:**
  - Generous Operator rates each kit by its strongest item, against the quest's `zone`.
  - A kit above the curve is refused as `excessive`, and QuestGenerator warns when the quest loads.
  - An operator can allow a stronger kit in Generous Operator's settings.

  Keep a quest's rewards to its zone, and to roughly the time the quest takes.
- **Boons** (short buffs, with BuffEffects installed) are listed in `quest-format.md` 7.3.

## 8. When the server starts

QuestGenerator reads every installed mod's quest files, then checks each one. A broken file never stops anything else loading.

- **Refused:** the quest isn't loaded. The log names the file, the quest id and the field, as a JSON Pointer (`/steps/1/objectives/0/count`), with a code such as `invalid`, `unknown_field` or `unknown_ref`. The full list is in `quest-format.md` section 12.
- **Warning:** the quest loads, and the warning is written to `mods/Hledjolf_QuestGenerator/quests.log` on the server, as a line starting `check`: `missing_text`, `excessive` and others. The constructor shows its own quest's warnings in its window.
- **Dormant:** the quest loads but is never offered. This happens when an engine it lists isn't installed, it has no binding for this game, or it needs a mod that's missing. The log says so once.

`/quest reload` reads the files again without a restart. Running quests carry on.

## 9. Writing quests in the game instead

Operators can build quests in the game with `/quest construct`, from templates. The constructor writes the same format, so its quests are a good starting point for a pack:
- it saves to the server's own quests, the `default` mod;
- on a Hytale server those are in `mods/Hledjolf_QuestGenerator/default/`: the quests in `quests/`, their text in `default.lang`, and the constructor's drafts in `drafts/` (the drafts aren't quests; leave them out of a pack);
- give your pack a real mod id and change the ids it uses, because nothing published may be called `default`.

**Your own templates.** A mod can ship constructor templates too, so operators start from your kind of quest. They're files in the `questgenerator.templates` format, described in `template-format.md`.

## 10. Changing someone else's quest

**Don't edit another mod's files.** An update would overwrite your change. A server **overrides** another mod's content instead, by id, so the override still works after the mod reorganizes its files.

- **Where:** any `.json` file in `mods/Hledjolf_QuestGenerator/overrides/<Group>_<Name>/`, for the mod `<Group>:<Name>`. For `Hledjolf:HytaleTutorial`, that's `overrides/Hledjolf_HytaleTutorial/`. File names and folders inside it don't matter.
- **Replace:** a whole quest, giver, dialogue, binding or template file, with the same `kind` and `id` as the one it replaces (a binding: the same `quest` and `game`). It replaces that one, whatever file the mod keeps it in.
- **Disable:** `{ "kind": "quest", "id": "lesson-3", "disabled": true, "based_on": "1.0.0" }` takes it out. A disabled quest isn't listed or offered.
- **`based_on`:** the version of the mod you wrote the override against. When the installed mod's version differs, `quests.log` gets a `check` line ("your override of quest lesson-3 is based on Hledjolf:HytaleTutorial 1.0.0; Hledjolf:HytaleTutorial is now 1.1.0"), and the override still wins. Then compare yours with the mod's new one. An override without `based_on` works too, and the log suggests adding it.
- **Overrides only replace or disable.** An override naming an id the mod doesn't have is refused, with a line in the log. New quests of your own go in your own mod or in `default`.
- **Other files** (a pack's `commands.json`) replace the mod's file at the same path, as in QuestGenerator 1.0.0. Overrides written for 1.0.0, at the same path as the mod's file, keep working.
- **The log** (`quests.log`) has a line for each override: what it replaced or disabled, or why it was refused.

## 11. Versions

- **The format is `questgenerator.quests` 1.2, and it's stable.** A 1.x version only adds things. Nothing in 1.0 changes meaning or goes away before 2.0.
- **Write `"format_version": "1.0"`,** or `"1.1"` if the quest uses something 1.1 added: the `cast` objective (SpellCrafter), the `near` condition, `showcase` or `retired`; or `"1.2"` for anything in section 13, `restart`, or a showcase's `plan`. A quest that uses something added in a later 1.x says that version, so an older QuestGenerator refuses it by name rather than half-running it.
- **What's planned but not yet defined** is listed in `quest-format.md` section 13. Don't use those names.
- **Ids are forever.** To stop offering a quest you've shipped, give it `"retired": true` (`quest-format.md` 3.9): players in the middle of it finish, and other quests can still ask about it. Deleting its file loses their progress.

**A showcase quest** is a short quest through your mod's own features, with `"showcase": { "kind": "first" }`, or `{ "kind": "whats_new", "version": "1.1.0" }` for a new version's, or `{ "kind": "integration", "with": ["<mod id>"] }` for what your mod does together with another (`quest-format.md` 3.8). An integration quest can't be started until every mod in `with` is installed. Players find every mod's in the Quest Log's Showcase tab, when the server's "Showcase quests" setting is on; it's off by default, and a server can turn it on for your mod alone. Give each objective a hint, leave nothing in the world when it ends (`despawn` what you spawn, in `cleanup`), and keep its rewards small.

**For mods with code:** QuestGenerator tells CommandDeck's event bus (CommandDeck 1.4) when a step or a quest ends for a player: `questgenerator.step_completed`, `step_failed`, `quest_completed` and `quest_failed`. From 1.2, a step an operator moved on (`/quest advance`) carries `advanced_by`, the operator's name, and the end of its quest carries `advanced: true`. And any mod's conditions can ask where a player stands: `{ "type": "questgenerator.quest", "quest": "<mod id>/<quest id>", "is": "active" }` and `{ "type": "questgenerator.step", "quest": "<mod id>/<quest id>", "step": "<step id>", "is": "complete" }`.

## 12. Checking your work

1. **Run the checker.** QuestGenerator's jar checks a pack by itself, with the same reader a server uses and no game running:

   ```
   java -jar QuestGenerator-1.0.1.jar <your mod's folder, jar or zip> --with <another mod's jar>
   ```

   - It needs Java 25 or later. The game brings its own: `jre/latest/bin/java` in Hytale's install folder.
   - **ERROR** lines are what a server would refuse, **WARNING** lines what it would warn about, and **UNCHECKED** ones what only a running server can tell.
   - `--with` adds a mod whose kits or quests yours names; repeat it for more.
   - `--release` also checks showcase quests for a release: nothing left in the world, a hint on every objective.
   - `--json` prints the findings for a tool to read. The exit code is 0 (clean), 1 (refused), 2 (warnings only) or 3 (it couldn't run).
   - Given a server's `mods/Hledjolf_QuestGenerator` folder, it checks the overrides in it against the mods named by `--with`.
2. Validate each quest file against `quest-format.schema.json` in your editor, as you write.
3. Start a test server with your pack and QuestGenerator, and read the log for your mod id.
4. Run `/quest list <your mod id>`, then start a quest with `/quest start <your mod id>/<quest id>`, and play it through.
5. Check `/quest status` while it runs.

Questions and bug reports: the issues page of QuestGenerator's repository.

## 13. Working with other mods (format 1.2)

Each of these needs its engine in `engines`. Without that mod, the quest is dormant and the Quest Log says which mod it needs.

### A verb on one block

`"engines": [ "affordances" ]` (CustomAffordances). The player holds a key on one block: searching a desk, praying at a statue.

```json
{ "type": "perform", "verb": "search", "hold_seconds": 2,
  "at": "innkeepers_desk", "block": "desk",
  "message": "lfn.q.ledger.found",
  "if_destroyed": "restore", "if_lost": "fail",
  "show": "lfn.q.ledger.search", "hint": "lfn.q.ledger.search.hint",
  "on_each": [ { "do": "give", "item": "ledger" } ] }
```

- **`verb`** is one of CustomAffordances' own, or give `rule`: a bound rule another mod ships. What happens next is your quest's, in `on_each`.
- **Name the `block`.** If the block is broken, `restore` then knows what to put back. While the step looks after it, a block it puts back drops nothing when broken, so it can't be farmed. Between steps nothing looks after it: if a later step needs it, `place_block` it again at that step's start (a block already there is replaced, in the same cell).
- **Always write `if_lost`:** what happens when the block is gone for good. `fail` fails the step, so give your quest a step for that; `complete` hands the step to an operator: nothing is counted or given, the player is told the block is gone and to ask an operator, the Quest Log says so, and an operator carries it on with `/quest step <player> <quest> <step>`; `skip` goes on without it.
- **A chest or a door keeps its own key,** so the verb there is instant. Say so in the `hint`.

**Any block like it in an area:** give `area`, an area alias, in place of `at`, and say which blocks count with `block`, a CustomAffordances `family`, or both (then a block must be both). "Any shelf in this library":

```json
{ "type": "perform", "verb": "search", "area": "library", "family": "bookshelf",
  "show": "lfn.q.library.search" }
```

- **It needs CustomAffordances with `within_area`.** With an older one the quest isn't offered: "Needs a newer CustomAffordances".
- **No block is named,** so nothing can be lost: `if_destroyed`, `if_lost` and a `highlight` on the area are refused. Light one of its blocks through a location alias instead.
- **The area is a sphere round its centre.** A box or a cylinder is bound as the sphere that holds all of it, so a block just outside a corner may count too.
- **Blocks a player puts in it after the quest starts don't count,** unless the quest placed a block in it itself.

### Another mod's event

`"engines": [ "deck_events" ]` (CommandDeck 1.4). The objective counts each event of that type whose fields match.

```json
{ "type": "event", "event": "animateddeco.reaction_started",
  "match": { "position": { "alias": "skull" }, "reaction": "Hledjolf:AnimatedDeco/chatter" }, "within": 2,
  "credit": "participants",
  "show": "ad.q.skull.show" }
```

- **`credit` says who it counts for.** The default, `player`, is the event's own `player` or `actor` field. Many events name no player: use `participants`, or `nearest` (within 16 blocks).
- **`match` takes** plain values, `"{player}"`, `"{owner}"` (anything that player staged) or an alias's position. An alias's position matches within `within` blocks, 1 by default: when the alias is the block itself (a barrel to search), write `"within": 0`, or a block beside it counts too.

### Asking another mod to do something

```json
{ "do": "command", "line": "/animdeco play chatter at {alias:skull} in {alias:skull.world}",
  "undo": "/animdeco stop at {alias:skull} in {alias:skull.world}" }
```

- It runs as the console, through CommandDeck. **The console isn't in a world,** so a command that takes a place usually wants the world too. `{player}`, `{player_uuid}`, `{alias:<name>}`, `{alias:<name>.world}` and `{instance}` are filled in.
- **Write an `undo`** for anything that lasts. It runs when the quest is over, however it ends. A showcase quest needs one.

### A place in another mod's condition

`{ "alias": "<name>" }` stands for that place wherever a condition takes a position: `{ "type": "block", "at": { "alias": "gate" }, "match": { "id": [ "hytale:Wood_Door" ] } }`. A condition that's asked about "here" takes it as its subject: `{ "type": "animateddeco.pose", "subject": { "alias": "spikes" }, "pose": "lowered" }`.

### The nearest one, or else one of yours

```json
"skull": { "kind": "location", "anchor": "nearest",
  "nearest": { "kind": "block", "what": [ "Deco_Bone_Skulls", "Deco_Bone_Skulls_Wall" ], "radius": 64 },
  "otherwise": { "anchor": "player", "offset": [ 4, 0, 0 ] } }
```

The place is the block itself, so a verb, a condition or another mod's command acts on it. (For an ore, a creature or a spawner it's the open floor beside it.) **A spawner needs Hal's Mapper 1.0.2 or later:** older ones only find spawners an operator has had read in, so a quest that needs one isn't offered with them. The search is a straight line in every direction: what it finds may be in a cave under the player.

`otherwise` is used when nothing is found, and the condition `{ "type": "filled", "alias": "skull", "by": "otherwise" }` tells you so: put it on the `place_block` that sets a stand-in there.

### Worlds

From QuestGenerator 1.2.2, a quest belongs to the world it was started in: the player's, or the default world for a quest shared by the whole server. Everything it names is there: `world-spawn`, offsets, blocks, spawns, markers and searches. **So name no world,** and the same quest runs in any.

To send players to a place in another world, name the world on a place that another mod registered there:

```json
"bakery": { "kind": "location", "anchor": "place", "place": "Hledjolf:CalendarSeasons/bakery", "world": "backlot" }
```

Without `world`, a registered place is the one in the quest's own world, and a player in a world without one can't start the quest. With it, the quest can be started anywhere, and is dormant until the place stands in that world. Older versions refuse the field, so ask for QuestGenerator 1.2.2 in your manifest if you use it.

### A quest offered in a Hearsay conversation

From QuestGenerator 1.2.2. A choice in a conversation of Hearsay's (a mod that isn't out yet) can open a quest's offer: its title, its summary, and Accept or Not now. The talk goes on when the offer closes.

```json
"do": [ { "handoff": "Hledjolf:QuestGenerator/offer", "args": { "quest": "<mod id>/<quest id>" }, "return": true } ]
```

- **Any quest for one player can be offered this way,** whatever its `start` is, as a giver can offer it. One that can't be taken now says why, and has no Accept.
- **To hide the choice instead,** put a condition on it: `{ "type": "questgenerator.quest", "quest": "<mod id>/<quest id>", "is": "available" }`.
- **A quest with `modes`** has an Accept for each.
- **An alias with `fill: giver`** is filled by the first NPC of its role the player goes to, when the one talking is a character on Hearsay's stage.

### Which way a placed block faces

`place_block` takes `facing`: `north`, `east`, `south`, `west`, `up` or `down` turns the block's front that way, so a standing coffin stands with `"facing": "up"`. Or give Hytale's own rotation number, 0 to 63: yaw + 4 × pitch + 16 × roll, each in quarter turns. 0 is the block as it's drawn, its front facing south (+z); 1, 2 and 3 turn it round to face east, north and west. Left out, the block is placed as it's drawn. A block that can't turn that way (most only turn round, not up or down) is placed its own way, and `quests.log` says so.

### Quest drops

`"engines": [ "loot" ]` (CommandDeck 1.4.1). On a step:

```json
"drops": [ { "from": { "mobs": "skeleton" }, "item": "bone_dust", "count": [ 1, 2 ], "chance": 0.5 } ]
```

- **Only a player on that step gets them.** Count them with a `collect`: the drop itself isn't progress.
- **An item of your own mod may not drop** until the server's operator lists it in CommandDeck's `LootApprovedItems`. Tell them so on your page. `quests.log` says it too.
