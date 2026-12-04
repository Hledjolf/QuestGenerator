---
contract: questgenerator.templates
version: 1.0
status: stable
compatibility: minor-adds
owner: QuestGenerator
---

# The constructor's template format (`questgenerator.templates` 1.0)

A template is the starting point for a quest made in the constructor (`/quest construct`). It holds a starting draft, plus the fields each kind of step starts with when an author adds one.

**Templates are content.** Any mod ships them as sidecars, and they're idle without QuestGenerator. QuestGenerator's own (Scavenge, Errand, Epic) are read the same way, as `Hledjolf:QuestGenerator`'s. A template whose quest needs another mod (Hal's Mapper's Treasure Map, say) belongs in that mod, because the template is only there when the mod is.

**Stable since QuestGenerator 1.0.1.** The rule is `minor-adds`: a 1.x version only adds things (new step kinds, fields, values). Nothing in 1.0 changes meaning or goes away before 2.0.

This file is the format. What the constructor compiles a draft into is a quest, in the quest format (`quest-format.md`).

## 1. Where they go

- **Any `.json` file under the mod's `questgenerator/` folder** whose `format` is `questgenerator.templates`. Templates sit beside a mod's quests, and the quest loader skips them. By convention they go in `questgenerator/templates/<id>.json`.
- **They're read at boot and on `/quest reload`,** from every loaded mod: jars and data-only `.zip` packs alike.
- **A template is offered only while its mod is loaded.**
  - A draft saved from a template whose mod has gone is kept, and listed as "needs <mod>".
  - It opens again once the mod is back.
  - Nothing is ever deleted because a mod is missing.
- **Order in the window:** QuestGenerator's own first (Scavenge, Errand, Epic), then every other mod's, by full id.

## 2. The file

| Field | Type | Required | Meaning |
| --- | --- | --- | --- |
| `format` | `"questgenerator.templates"` | yes | |
| `format_version` | `"1.0"` | yes | Any 1.x is read. A newer minor that uses fields this reader doesn't know is refused, as below. Another major version is logged and the file skipped |
| `kind` | `"template"` | yes | |
| `id` | local id: lower case, digits, `_`, `-`; at most 64 characters | yes | The full id is `<mod id>/<id>`. A second template with the same full id is a load error: it's logged, and the first is kept |
| `title` | text key | no (the id is shown) | The template's name in the window |
| `summary` | text key | no | One line under its name |
| `name` | text key | no (the title) | A new draft's default name ("My Treasure Map") |
| `zone_kits` | `"<mod id>/<kit id prefix>"` | no | **The reward follows the zone.** While the draft's reward is `<prefix><n>` (n a whole number), setting the zone to z makes it `<prefix><m>`, where m is the largest n with a kit that exists and n ≤ z. Use it for a template whose kits are sized per zone (`Hledjolf:HalsMapper/treasure-z`) |
| `draft` | a draft (section 3) | yes | Where a new draft starts. It has no `id` and no `name`: the constructor gives those |
| `defaults` | `{ "<step kind>": { ...fields } }` | no | The fields a step of that kind starts with when the author adds one. A kind with no entry takes QuestGenerator's own defaults for it |

**Refused:** the file is skipped, with a log line naming the file, the template id and the field. A file is refused when it:
- isn't JSON;
- has the wrong `format` or `kind`;
- has a `format_version` that isn't 1.x;
- has no `id`, or an `id` that isn't a local id;
- has no `draft`;
- has a step or `defaults` entry naming a kind that doesn't exist;
- has a `zone_kits` without a `/`;
- has any field this format doesn't define, at any level.

The last rule is the quest format's rule too: a template never half-works on an older QuestGenerator.

## 3. The draft

The draft is what the window edits. QuestGenerator saves it beside each quest it writes (format `questgenerator.draft`, internal to QuestGenerator).

| Field | Values | Default | Meaning |
| --- | --- | --- | --- |
| `scope` | `personal`, `shared` | `personal` | Each player on their own, or everyone together |
| `repeat` | `once`, `daily`, `always` | `once` | |
| `gate` | `none`, `night`, `day`, `rain`, `underground`, `occasion` | `none` | When it can start |
| `occasion` | an occasion id | | With `gate: occasion` |
| `zone` | 1 to 10 | 1 | The zone, for reward sizing |
| `band` | `errand`, `standard`, `hard` | `errand` | The difficulty band |
| `reward` | a kit id, or `boon:<effect id>` | none | The final reward. When the last step is a treasure with no reward of its own, this kit fills its chest instead |
| `time_limit` | seconds, 0 to 86400 | 0 (none) | |
| `modes` | `{ "easy": bool, "medium": bool, "hard": bool }` | none | Which modes the quest has |
| `default_mode` | a mode that's on | the first that's on | |
| `mode_requires` | `{ "<mode>": "<mod id>" }` | none | Without that mod, the mode starts off and can't be switched on. The compiled quest's mode gets `requires: installed <mod id>` |
| `modes_later` | list of modes | none | Shown but never switched on. Compiled as `available: false`, with the note "For future release" |
| `places` | `{ "<name>": { "at": [x, y, z], "world": "<world>" } }` | none | The places the author marked with "here" (4.3), by name. A template may ship none, or ones its steps name |
| `steps` | list of steps (section 4) | | At most 20. May be empty (Epic): a draft with no steps is not yet a quest |

## 4. Steps

Each step is `{ "kind": ..., ...its fields..., ...the common fields }`.

### 4.1 The ten kinds

| Kind | Fields |
| --- | --- |
| `goto` | `place` (a place, 4.3); `within` 1 to 64 |
| `route` | `from` and `to` (places); `checkpoints` (bool: reached in order); `query` (Hal's Mapper's route keys, passed through, plus `by_mode`); `light` (bool: light the way, section 5). Needs the `places` engine |
| `find` | `item` (game id); `count` 1 to 64; `area` (`{ "centre": place, "radius": 2 to 128 }`) |
| `gather` | `item`; `count` 1 to 999 |
| `hand_in` | `item`; `count` 1 to 999; `npc` (a role); `place` |
| `talk` | `npc`; `place` |
| `use` | `block`; `place`; `within` 1 to 64 |
| `defeat` | `npc`; `count` 1 to 999 |
| `treasure` | `place`; `hidden` (`open` or `buried`); `chest` (a block id) |
| `wait` | `seconds` 5 to 86400 |

### 4.2 Fields every step has

- `journal` and `hint`: words, at most 300 characters each.
- `time_limit`: seconds. The quest fails when it runs out.
- `reward`: a kit, or `boon:<effect>`. A treasure's kit fills its chest, and isn't given again.

### 4.3 Places

| Place | Meaning |
| --- | --- |
| `{ "from": "start" }` | Where the quest starts (the world spawn, in a shared quest) |
| `{ "from": "spawn" }` | The world spawn |
| `{ "from": "here", "place": "<name>" }` | A place the author marked. It's kept in the draft's `places` as `{ "at": [x, y, z], "world": ... }` |
| `{ "from": "site", "site": {...} }`, `{ "from": "prefab", "prefab": "<kind>" }`, `{ "from": "nearest", "nearest": {...} }` | Found by Hal's Mapper. Its query keys are passed through, plus QuestGenerator's own `by_mode` and `away_from_spawn` (quest format 6.2) |
| `{ "from": "route" }` | The end of the nearest route step before this one |

Any place takes `offset: [x, y, z]`.

### 4.4 Only in a template's `draft.steps`

- **`needs: "<mod id>"`:** the step is left out unless that mod is installed.
- **`unless: "<mod id>"`:** the step is left out when it is.
- **`by_mode: { "<mode>": { "<field>": value } }`:** this step's mode overrides (section 5).

## 5. Modes

A mode can change four step fields. In a template step they're given as `by_mode`; in a saved draft, as `overrides.<mode>."<step number>.<field>"`.

| Field | On | Values | Compiles to |
| --- | --- | --- | --- |
| `skip` | any step | `"true"` | The step doesn't start in that mode, and the next step doesn't wait for it |
| `hidden` | a treasure | `open`, `buried` | One `place_block` for each way the modes differ, each with `if` on the mode |
| `reward` | any step | a kit, or `boon:<effect>` | **On a treasure:** one `place_block` per mode, each filled with that mode's kit. **On any other step:** the rewards are given `to: who` in that mode |
| `light` | a route | `"true"`, `"false"` | A `highlight` and an `exact` `marker` on `<route>.next`, with `if` on the modes that light it. There's no `if` when every mode does |

An override equal to the step's own value is removed.

## 6. An example: a Treasure Map

As Hal's Mapper ships it, in `questgenerator/templates/treasure-map.json`:

```json
{ "format": "questgenerator.templates", "format_version": "1.0", "kind": "template",
  "id": "treasure-map",
  "title": "halsmapper.template.treasure-map",
  "summary": "halsmapper.template.treasure-map.summary",
  "name": "halsmapper.template.treasure-map.name",
  "draft": {
    "scope": "personal", "repeat": "once", "gate": "none", "zone": 1, "band": "standard", "time_limit": 0,
    "modes": { "easy": true, "medium": true, "hard": false }, "default_mode": "easy",
    "modes_later": ["hard"],
    "steps": [
      { "kind": "route", "from": { "from": "start" },
        "to": { "from": "site", "site": { "kind": ["chamber", "deadEnd"], "radius": 128, "minDistance": 48,
                "orSurface": true, "away_from_spawn": 48, "by_mode": { "medium": { "minDistance": 80 } } } },
        "query": { "outward": "prefer", "checkpoints": 4, "end": "placement" },
        "checkpoints": true, "light": true, "by_mode": { "medium": { "skip": "true" } } },
      { "kind": "treasure", "place": { "from": "route" }, "hidden": "open", "chest": "Furniture_Crude_Chest_Small",
        "reward": "Hledjolf:HalsMapper/treasure-easy",
        "by_mode": { "medium": { "reward": "Hledjolf:HalsMapper/treasure-medium" } } } ] } }
```

Without Hal's Mapper this file isn't there, so the constructor has nothing to hide.

## 7. Versions

- **1.0** is what's above. Write `"format_version": "1.0"`.
- **A template that uses a later 1.x addition says that version,** so an older QuestGenerator refuses it by name.
- **Reserved, defined later:** a route's `light` style (an effect id), when Hal's Mapper's routes carry a trail; more step kinds as other mods ship templates for dialogue (Hearsay) and collections (KnowItAll).
