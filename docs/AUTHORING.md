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
- **Givers** (`kind: giver`) make an NPC offer quests, with a dialogue tree (`kind: dialogue`). They're in sections 9 and 10 of the reference, and the Guide in Hal's Kweebec Tutorial (mod id `Hledjolf:HytaleTutorial`) is a working example.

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

- **The format is `questgenerator.quests` 1.1, and it's stable.** A 1.x version only adds things. Nothing in 1.0 changes meaning or goes away before 2.0.
- **Write `"format_version": "1.0"`,** or `"1.1"` if the quest uses something 1.1 added: the `cast` objective (SpellCrafter), the `near` condition, `showcase` or `retired`. A quest that uses something added in a later 1.x says that version, so an older QuestGenerator refuses it by name rather than half-running it.
- **What's planned but not yet defined** is listed in `quest-format.md` section 13. Don't use those names.
- **Ids are forever.** To stop offering a quest you've shipped, give it `"retired": true` (`quest-format.md` 3.9): players in the middle of it finish, and other quests can still ask about it. Deleting its file loses their progress.

**A showcase quest** is a short quest through your mod's own features, with `"showcase": { "kind": "first" }`, or `{ "kind": "whats_new", "version": "1.1.0" }` for a new version's, or `{ "kind": "integration", "with": ["<mod id>"] }` for what your mod does together with another (`quest-format.md` 3.8). An integration quest can't be started until every mod in `with` is installed. Players find every mod's in the Quest Log's Showcase tab, when the server's "Showcase quests" setting is on; it's off by default, and a server can turn it on for your mod alone. Give each objective a hint, leave nothing in the world when it ends (`despawn` what you spawn, in `cleanup`), and keep its rewards small.

**For mods with code:** QuestGenerator tells CommandDeck's event bus (CommandDeck 1.4) when a step or a quest ends for a player: `questgenerator.step_completed`, `step_failed`, `quest_completed` and `quest_failed`. And any mod's conditions can ask where a player stands: `{ "type": "questgenerator.quest", "quest": "<mod id>/<quest id>", "is": "active" }` and `{ "type": "questgenerator.step", "quest": "<mod id>/<quest id>", "step": "<step id>", "is": "complete" }`.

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
