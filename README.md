# Sunny's Ages

Sunny's Ages adds server-authoritative age progression to Minecraft. Define ordered ages in datapacks, assign mod content and world-generation resources to those ages, then change the world's current age without restarting or regenerating the world.

## Requirements

- Minecraft 1.21.1
- NeoForge 21.1.268 or a compatible NeoForge 21.1 release
- Java 21
- Mod ID and built-in data namespace: `sunnysages`

JEI, Lootr, Create, and Open Parties and Claims are optional integrations. The mod works without them; features specific to an integration are enabled when the corresponding mod is present.

## Features

- Stores one current age for the whole world, shared across dimensions and saved with the world.
- Provides `/age get` and `/age set <age_id>`; changing age updates online players and triggers eligible retro-generation work. Setting the age requires permission level 2.
- Locks player block breaking, block placement, and item or block use by mod namespace. Individual items can be unlocked earlier.
- Restricts configured mod namespaces or individual entities during natural and chunk-generation mob spawns.
- Gates recipes in recipe lookup, vanilla crafting, and the vanilla recipe book. Includes optional integrations for Create sequenced assembly and live JEI visibility updates.
- Gates configured structures and placed features in newly generated chunks, and restricts travel to configured dimensions.
- Retro-generates opted-in structures and features in already-loaded chunks without force-loading chunks. Open Parties and Claims can protect claimed areas.
- Provides an age-aware loot condition and a global loot modifier that removes locked items from generated loot. Lootr inventories are refreshed on age transitions when Lootr is installed.

The server is authoritative for progression checks. Client-side prediction and JEI visibility improve presentation but do not replace server enforcement.

## Commands

| Command | Description | Permission |
| --- | --- | --- |
| `/age get` | Show the current age ID and display name. | Any player |
| `/age set <age_id>` | Change the world's current age. | Level 2 or higher |

## Age Datapacks

The mod loads JSON age definitions from `data/<namespace>/ages/<file>.json`. Its bundled definitions use the `sunnysages` namespace. Add definitions to a datapack or override a bundled definition by using the same resource ID in a higher-priority datapack. Run `/reload` to apply datapack changes.

The JSON `id` is the stable age ID used by commands and saved worlds. It is separate from the resource namespace and filename. The age with the lowest `order` is the default for new worlds and is used if a saved age is no longer defined.

```json
{
  "id": "bronze",
  "name": "Bronze Age",
  "order": 1,
  "locked_mod_ids": ["examplemod"],
  "unlock_recipe_ids": ["minecraft:diamond_pickaxe"],
  "unlock_item_ids": ["examplemod:bronze_ingot"]
}
```

| Field | Description |
| --- | --- |
| `id` | Required stable lowercase age ID. |
| `name` | Required player-facing name. |
| `order` | Required unique, nonnegative progression position. |
| `locked_mod_ids` | Mod namespaces that unlock at this age. Unlisted namespaces are always unlocked by this rule. |
| `wild_spawn_mod_ids` | Namespaces allowed to spawn naturally or during chunk generation in this age. |
| `wild_spawn_entity_ids` | Specific entity IDs allowed to spawn. Once a namespace has entity-specific rules, unlisted entities in that namespace are blocked. |
| `unlock_recipe_ids` | Recipe IDs that unlock at this age, overriding the owning namespace's lock for those recipes. |
| `unlock_item_ids` | Item IDs that unlock at this age, overriding the owning namespace's lock for those items. |
| `unlock_structure_ids` | Structure IDs that can generate normally and become eligible for retro-generation at this age. |
| `unlock_placed_feature_ids` | Placed-feature IDs that can generate in new chunks from this age onward. |
| `retro_generate_placed_features` | Opt-in rules for replaying unlocked placed features in old chunks. Rules specify `id`, `radius_chunks` (0-8), and optional `dimensions`. |
| `retro_generate_biome_features` | Opt-in grouped biome-feature replay rules, with a biome tag, radius, dimensions, and optional placement/structure ordering constraints. |
| `unlock_dimension_ids` | Dimension IDs players may enter starting at this age. |

Orders must be unique but do not need to start at zero. Each mod namespace, recipe ID, and item ID can have only one assigned unlock age. Explicit recipe and item unlocks allow selected content to be available before the rest of its namespace.

### Age Loot

Use the `sunnysages:age` condition in a loot table or predicate. At least one condition field is required; all supplied fields must match.

```json
{ "condition": "sunnysages:age", "min_age": "bronze" }
```

Supported fields are `min_age`, `max_age`, and `ages`. The `sunnysages:age_item_unlock` global loot modifier removes items that are still locked according to the active age rules. It affects newly generated loot, not items already stored in existing containers.

## Retro-Generation and Integrations

Retro-generation only processes chunks that are already loaded; it never force-loads chunks. Work is queued near players after an age change and discovered as other chunks load. Standard Minecraft structure sets can be handled automatically. Nonstandard structure or feature generation may require a dedicated handler. When Open Parties and Claims is installed, candidate footprints are skipped if any covered chunk is claimed. This does not protect unclaimed builds.

Age restrictions are intentionally scoped to supported game paths. They do not universally block commands, every mod's internal automation, existing mobs, or non-natural mob spawns. Recipe operations already in progress may complete after an age transition. JEI hiding is presentation only, and items already present in containers are not removed by the loot modifier.

## Build

Build with Java 21:

```powershell
.\gradlew.bat build
```

The output jar is written to `build/libs/`. For implementation details and API notes, see the [developer guide](docs/DEVELOPER_GUIDE.md).

The mod and datapack namespace is `sunnysages`. Older datapacks must update their resource paths and custom IDs to this namespace when migrating.
