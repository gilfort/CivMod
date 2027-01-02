# CivMod addon API – getting started

CivMod's addon API is the package `com.gilfort.civmod.api`. CivMod registers its own Jobs and JobBlocks through it, so an addon Job behaves exactly like a built-in one. Everything in the package is `@ApiStatus.Experimental` until the first release: breaking changes are allowed and listed in the pull request that makes them.

The example addon in [`example-addon/`](../../example-addon) compiles against this package only (its build fails on any other CivMod class) and is loaded into CivMod's dev runs (`./gradlew runClient`, GameTests).

## Concepts

- **Job** – a kind of work a settler holds, identified by a namespaced id (`examplemod:scout`). Every Job belongs to one **Job Category**, which owns the work loop; the Job fills in its specifics through the category's **profile**.
- **Job Category** – `RESOURCE_COLLECTION`, `PRODUCING`, `MISSION`, `SERVICE` and `GUARD` (public profiles per category) and `LOGISTICS` (internal to CivMod).
- **Profiles** – [Resource Collection](resource-collection.md) (`ResourceCollectionProfile`, `SimpleCollectionProfile`), [Producing](producing.md) (`ProducingProfile`), [Service](service.md) (`ServiceProfile`, with its acts and effects), [Guard](guard.md) (`GuardProfile`, no hook yet), Mission (`MissionProfile`, below).
- **Base Job / Specialization** – a Base Job is offered by its own JobBlock. A Job with a `parent` is a Specialization: its unlock item (`unlockItem`) in a Station Types slot of the parent's JobBlock unlocks it there (see below); Mission Jobs are offered by the Mission Board from level 2.
- **JobBlock** – the block that offers a Base Job to settlers and anchors the settlement. Its window shows the tabs of the Job's category.

## Setup

Declare the dependency in your `neoforge.mods.toml`:

```toml
[[dependencies.examplemod]]
    modId="civmod"
    type="required"
    versionRange="[0.1.0,)"
    ordering="AFTER"
    side="BOTH"
```

## Register a Job

```java
public static final DeferredRegister<Job> JOBS = CivModApi.jobs("examplemod");

public static final DeferredHolder<Job, Job> SCOUT = JOBS.register("scout", () -> Job.builder(JobCategory.MISSION)
        .parent(CivModJobs.ADVENTURER)
        .icon(() -> Items.SPYGLASS)
        .baseExp(8)
        .profile(ScoutProfile::new)
        .build());

public ExampleMod(IEventBus modEventBus) {
    JOBS.register(modEventBus);
}
```

Builder values:

| Method | Meaning | Default |
|---|---|---|
| `icon` | item shown in GUIs (usually the JobBlock) | required |
| `parent` | parent Base Job; makes the Job a Specialization | none |
| `unlockItem` | the item that unlocks the Specialization in a Station Types slot of its parent's JobBlock; for a Base Job its station, which is no unlock item at its own JobBlock | none (a Specialization without one is never unlocked) |
| `hungerFactor` | how much hungrier work makes than standing around | 1.0 |
| `baseExp` | base EXP per produced resource (per mission for Mission Jobs) | 1 |
| `jobFactor` | factor on the shared speed formula | 1.0 |
| `profile` | the category profile, created on first use; must belong to the Job's category | Mission: `MissionProfile.NEUTRAL` |
| `bubbleIcon` | item in the thought bubble when the settler switches to the Job | the icon |
| `displayItem` | item held while working, for Jobs without a real tool | none |
| `station` | block tag of the Job's work places (Scroll of Assignment) | none |

Producing Jobs: see [producing.md](producing.md) (the profile is required).

## Job improvements

A job improvement is something a settler learns for one Job in tiers: the player picks it in the settler window, and the EXP of the Job then goes into it instead of the skill. An add-on registers its own in the `civmod:improvement` registry (static, synced to clients) and gives it tiers (EXP cost and the skill level needed) and the Jobs it is for, by category or by id:

```java
public static final DeferredRegister<JobImprovement> IMPROVEMENTS = CivModApi.improvements("examplemod");

public static final DeferredHolder<JobImprovement, JobImprovement> SHARP_EYES = IMPROVEMENTS.register("sharp_eyes",
        () -> new JobImprovement(List.of(new JobImprovement.Tier(200, 0), new JobImprovement.Tier(500, 20)),
                List.of(JobCategory.MISSION), List.of()));

// in the mod constructor
IMPROVEMENTS.register(modEventBus);
```

CivMod handles a registered improvement like its own, but applies no effect for it. The add-on asks for the tier where its code does the work:

```java
int tier = CivModApi.improvementTier(settler, SCOUT.get(), SHARP_EYES.getId());
```

The result is 0 for a settler that does not hold the Job, so a helping Laborer gets nothing. It is read on the server.

Name and tooltip are the lang keys `civmod_improvement.<namespace>.<name>` and `….description`. A data pack replaces the whole registration with `data/<namespace>/civmod_improvements/<name>.json` (the fields of CivMod's own files; `percent_per_tier` is required there and means nothing for an add-on's effect). The example add-on's Long Ringing makes the Haste of the Bell Ringer last longer.

## Station Types

Every JobBlock whose Base Job has Specializations (the Mission Board too) gets a **Station Types** tab with 5 slots. The Base Job holds no slot, the JobBlock always offers it; each JobBlock level opens one slot (level 1: the first, level 5: all 5), so a JobBlock has up to 5 Specializations. A player puts an unlock item into an open slot: it is consumed and unlocks **every** Specialization of that Base Job naming the item, at this JobBlock only. Items that unlock nothing (or nothing new) are refused. An item put into a filled slot replaces the old one: settlers working a Job that is no longer unlocked fall back to the Base Job, and its pattern library stays (greyed out) until the Job is unlocked again.

The unlock item is not the work place: the Job still needs its station in the world (its station tag, the Scroll of Assignment's work points). Several addons may name the same item; the tab's "?" lists every unlock item with all Jobs it unlocks, one line each, using the lang key `job.<namespace>.<job>.description` (optional) as the Job's one-line description.

`CivModJobs` holds CivMod's built-in Jobs (`LUMBERJACK`, `MINER`, `FISHERMAN`, `ADVENTURER`, `CLERK`, `DELIVERYMAN`, `CRAFTSPERSON`, `MECHANIC`) for parents and data.

Lang keys (in `assets/<namespace>/lang/en_us.json`):

```json
"job.examplemod.scout": "Scout",
"job.examplemod.scout.indefinite": "a Scout",
"examplemod.scroll.work_place.scout": "no work place (missions are chosen on the board)"
```

## Mission Jobs

Mission Jobs have no JobBlock: they are Specializations of `CivModJobs.ADVENTURER`, offered by the Mission Board from level 2. A mission names the Jobs that may take it in its datapack file `data/<namespace>/civmod/mission/<name>.json`:

```json
{
  "title": { "translate": "mission.examplemod.scouting_trip" },
  "description": { "translate": "mission.examplemod.scouting_trip.description" },
  "icon": "minecraft:spyglass",
  "loot_tables": ["minecraft:chests/village/village_cartographer"],
  "days": 1,
  "recommended_level": 1,
  "rolls": 2,
  "jobs": ["examplemod:scout"]
}
```

Optional fields: `weight` (draw weight in the daily offer, default 1), `max_per_offer` (default 1), `rolls_max` (at least `rolls`; each success then draws the number of loot rolls from `rolls` to `rolls_max`) and `upgrade` (a board upgrade id).

A mission has exactly one result: `loot_tables`, `villagers` or `map`. The other two are left out, and `rolls` only counts for loot.

A `villagers` block brings new Villagers home:

```json
"villagers": { "count": 1, "type": "minecraft:desert" }
```

`count` is at least 1 and `type` is a Villager type id. The chance that a Villager is a Nitwit is `nitwit_base` (0.25) at the mission's recommended level. Each skill level above it lowers the chance by `nitwit_per_level` (0.01), each level below raises it by the same, and the result stays between `nitwit_min` (0) and `nitwit_max` (0.6). All four fields are optional, and `nitwit_min` must not be above `nitwit_max`.

A `map` block makes the settler search while it is away and bring back a map to the place it found:

```json
"map": {
  "structures": "#minecraft:village",
  "decoration": "minecraft:red_x",
  "dimension": "minecraft:overworld"
}
```

Give either `biomes` or `structures`, each an id or a `#tag`. `decoration` is the map marker (a map decoration type id, default `minecraft:red_x`). `dimension` is the searched dimension (default `minecraft:overworld`). In the Nether the search starts at the board's x and z divided by 8, in the End at 0/0, in any other dimension at the board. A map mission has no success roll: it succeeds if the search found a place. The death chance is rolled as usual.

A board upgrade keeps missions back until a Mission Board got it. CivMod ships `civmod:nether` and `civmod:end`. To add your own, write `data/<namespace>/civmod/board_upgrade/<name>.json`, here for an item of the addon:

```json
{ "item": "examplemod:twilight_upgrade" }
```

A right click with that item on a Mission Board installs it for good, and the block keeps it when it is moved. Missions with `"upgrade": "examplemod:twilight"` (for `board_upgrade/twilight.json`) are offered by such a board from the next day on. A mission naming an unknown upgrade stops the datapack from loading. The upgrade needs no Java code beyond registering the item, and any existing item works too.

`MissionProfile` hooks are neutral by default. `successChance` and `deathChance` receive the chance of CivMod's outcome formula, the mission's recommended level and the settler's skill; the results are clamped to 0..1, and death never exceeds 1 − success:

```java
final class ScoutProfile implements MissionProfile {
    @Override
    public double deathChance(double chance, int recommendedLevel, int skill) {
        return chance / 2.0;
    }
}
```

## JobBlock factory

A Base Job other than a Mission Job needs a JobBlock. The factory returns a fully wired block and item: level 1–5, settlement registration on placement, the JobBlock window with the category's tabs, a 27-slot inventory reachable by hoppers and pipes, the starter tool and immunity to pistons.

```java
public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks("examplemod");
public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems("examplemod");

public static final DeferredBlock<Block> DIGGER_BLOCK = BLOCKS.registerBlock("digger_block",
        properties -> CivModApi.jobBlock(DIGGER, properties),
        properties -> properties.mapColor(MapColor.WOOD).strength(2.5F).sound(SoundType.WOOD));

public static final DeferredItem<BlockItem> DIGGER_BLOCK_ITEM = ITEMS.registerItem("digger_block",
        properties -> CivModApi.jobBlockItem(DIGGER_BLOCK.get(), () -> Items.STONE_SHOVEL, properties));
```

Use `CivModApi.jobBlockItem(block, properties)` for a JobBlock without a starter tool. Specializations have no block of their own.

The window's tabs follow the category: Resource Collection → Storage, Info, Found; Producing → Storage, Info, Patterns; Mission → Storage, Info, Missions; other categories → Storage, Info.

### What the addon ships

- blockstate, block and item model, texture, recipe, creative tab entry, `block.<namespace>.<name>` lang key. Every JobBlock has a `facing` property and is placed facing the player, so the blockstate lists a variant per direction (`facing=north`, `facing=east` with `"y": 90`, `facing=south` with `"y": 180`, `facing=west` with `"y": 270`). The shape of the block (collision and outline) is the boxes of `assets/<namespace>/models/block/<block name>.json`; a block without that file, or a model that is a plain cube, is a full block. An element's rotation is ignored, it counts as its box;
- optional: the contents of the container as a prop model, `assets/<namespace>/models/prop/<job name>.json` (a block-model file in the same pixel grid as the container). The JobBlock draws the prop of its Base Job (same namespace and name as the Job) on top of the container, and the client option `propRenderDistance` (default 32 blocks) limits how far away props are drawn. A server operator can show any other prop with `/civmod prop set <id>` while looking at the block;
- loot table `data/<namespace>/loot_table/blocks/<name>.json` that keeps the level and removes the starter tool:

```json
{
  "type": "minecraft:block",
  "pools": [
    {
      "condition": { "type": "minecraft:survives_explosion" },
      "entries": [
        {
          "type": "minecraft:item",
          "modifier": [
            { "type": "minecraft:copy_components", "include": ["civmod:job_level"], "source": "block_entity" },
            { "type": "minecraft:set_components", "components": { "!civmod:starter_tool": {} } }
          ],
          "name": "examplemod:digger_block"
        }
      ],
      "rolls": 1
    }
  ]
}
```

- settlers per level in `data/<namespace>/civmod_job_blocks/<job>.json`: `"settlers": [1, 1, 2, 2, 3]` (one number per JobBlock level 1–5, each 1–10). That many settlers hold the Base Job and its Specializations at the JobBlock, each in any Job unlocked there. Without the file or list the Job has 1 place on every level; other entries in the file are ignored. CivMod's values: Producing 1 / 1 / 2 / 2 / 3, Resource Collection 1, Mission Board (`adventurer`) 1 / 2 / 4 / 6 / 10, Clerk 1, Deliveryman (own places on the Clerk JobBlock) 1 / 2 / 4 / 6 / 8.
- Laborers in the same file: `"laborers": 2` (0–10, default 2) is how many settlers without work help at a Resource Collection JobBlock of this Base Job, at a quarter of an employee's speed; 0 switches the help off at these blocks. See [Resource Collection](resource-collection.md#laborers).

Your JobBlock needs no upgrade costs: every JobBlock, addon ones included, is upgraded with CivMod's four JobBlock Upgrade items (Lv 2–5, crafted around the Scroll of Assignment; their recipes `civmod:job_block_upgrade_2` … `_5` can be replaced by datapack). An Upgrade item works only when a settler at the block has reached its skill cap.

Settlers linked to a JobBlock switch between the Jobs unlocked there in their settler window (job switcher): the JobBlock link and the priority stay, a running Producing round is released like on any job switch, and the skill stays per Job.

## Datapack overrides

Packs can override a Job's balancing values per job id in `data/<namespace>/civmod_jobs/<job>.json`:

```json
{ "hunger_factor": 0.8, "base_exp": 10, "job_factor": 1.2, "unlock_item": "minecraft:stonecutter" }
```

`unlock_item` overrides the builder's `unlockItem`. A Service Job's acts take `service_acts` ([service.md](service.md#datapack-numbers)). All values are optional; later packs override earlier ones per value. In `civmod_job_blocks`, a later `settlers` list or `laborers` value replaces an earlier one.

`xp` sets the XP (vanilla-style experience, independent of EXP) of the Job's actions. It replaces the Job's whole default, and a later file replaces the whole list:

```json
{ "xp": [
  { "items": "#minecraft:logs", "amount": [1, 3], "chance": 0.5 },
  { "amount": 1 }
] }
```

`items` (an item id, a list or a `#tag`, optional) is matched against what the action produced; an entry without `items` counts for every action (a roll or a recipe execution). All matching entries add up, each one once per action. `amount` is `n` or `[min, max]`, `chance` defaults to 1. A mission file takes `"xp": { "amount": n | [min, max], "chance": 0–1 }` too, given only on success.

## Settler skins

The skins a settler can wear are a datapack list, one file per skin at `data/<namespace>/civmod_skins/<name>.json`. A skin needs no code: this file and a texture are all.

```json
{ "type": "civmod:plains", "gender": "female", "beard": false, "elder": false, "race": "civmod:human" }
```

| Field | Meaning | Default |
|---|---|---|
| `type` | skin type; a child takes the type of one parent, and a skin type of your own is any new id | required |
| `gender` | `male`, `female` or `neutral` (fits both) | `neutral` |
| `beard` | the skin shows a beard; no child draws it | `false` |
| `elder` | the skin shows grey hair; no child and no boy growing up draws it | `false` |
| `race` | the race whose settlers draw it | required |

The id of the skin is `<namespace>:<name>`, and the name is free. Its texture is `assets/<namespace>/textures/entity/settler/<name>.png` in a resource pack or the add-on, 64 × 64 in the layout of the vanilla villager. A later pack replaces a file of the same id.

A settler draws its skin once, from the skins of its race that fit its gender, and saves the id. If none fits, it takes another skin and the log says so. A saved id that no pack defines is kept: the settler is drawn with `civmod:plains` until the pack is back.

## Job clothing

A settler wears a villager profession layer over its skin, for the Job it worked last: a vanilla one, or a layer of its own where no vanilla profession fits. Which one is a client asset, one file per Job at `assets/<namespace>/civmod_job_looks/<path>.json`, where `<namespace>:<path>` is the Job id. An add-on ships it for its own Jobs, and a resource pack replaces the file of any Job.

```json
{
  "profession": "minecraft:toolsmith",
  "hat": false,
  "tint": "#8c94a0"
}
```

| Field | Meaning | Default |
|---|---|---|
| `profession` | villager profession; the layer is `textures/entity/zombie_villager/profession/<path>.png` of its namespace, so a name in your own namespace brings your own layer | required |
| `hat` | whether the layer is drawn with its hat; a helmet hides the hat either way | `true` |
| `tint` | colour the profession layer is multiplied with, as `"#rrggbb"`; it can only darken a pixel | none |

A Job without a file shows no clothing.

### Own layer

A Job that no vanilla profession fits gets a full layer of its own: name it in the job look file, for example `"profession": "jeweler:jeweler"`, and put the texture at `assets/jeweler/textures/entity/zombie_villager/profession/jeweler.png`. It is 64 x 64 in the layout of the zombie villager, like the overlay below, and there is nothing else to register. The mod does this for the Adventurer, Archaeologian, Bard, Administrator and Deliveryman, so a resource pack restyles those at `assets/civmod/textures/entity/zombie_villager/profession/<path>.png`.

### Overlay

To tell a Job apart from others with the same profession, put a texture at `assets/<namespace>/textures/entity/settler/profession/<path>.png` for the Job `<namespace>:<path>`. There is nothing to register: the mod looks for the file when the resource packs load. It is drawn over the profession layer, is not tinted, and needs the job look file above.

The texture is 64 x 64 in the layout of the zombie villager, transparent where the layer below should show. The settler's arms are split at the elbow, so the upper half of the arm area (rows 26 to 31) is the upper arm and the lower half (rows 32 to 37) the forearm. Anything worn on the head belongs on the hat areas (the hat cube at `32,0` and its rim at `30,47`), which are left out under a helmet and with `"hat": false`.

## Biome bonuses

Biomes give Jobs bonuses, one datapack file per bonus at `data/<namespace>/civmod_biome_bonuses/<name>.json`:

```json
{
  "jobs": ["civmod:fisherman"],
  "biomes": "#c:is_cold",
  "speed": 1.0,
  "rare_chance": 1.0,
  "walk_speed": 1.0,
  "double_drop": [ { "items": "minecraft:salmon", "chance": 0.5 } ]
}
```

- `jobs` is an exact list: a bonus for a Base Job does not reach its Specializations unless they are listed.
- `biomes` is a biome id, a list or a `#tag`; `items` an item id, a list or an `#item tag`.
- `speed`, `walk_speed` and `rare_chance` are factors 0.1–10, `chance` is −1 … 10. Every effect is optional.
- The factors of all matching files multiply (1.1 × 1.1 = 1.21); the `double_drop` chances matching a produced item add up to S. S ≥ 0 gives ⌊S⌋ extra copies of the stack plus one more with probability S − ⌊S⌋; S < 0 loses the drop with probability |S| (the roll still counts as work).
- `walk_speed` makes a settler walk faster while a listed Job is its active one, on top of its other walk speed bonuses. It also shortens the Deliveryman's trips in catch-up.
- Add bonuses with your own files; change or remove one by shipping a file with the same id. An invalid file is logged and ignored.

The biome is read at the Job's biome position: `CategoryProfile.biomePosition()` defaults to the work place of the day for Resource Collection and Producing Jobs (the station of the day), the JobBlock for other categories and none for Mission Jobs. It is read once per day when the work place is chosen.

`CivModApi.biomeBonus(settler, jobBlock)` returns the `BiomeBonus` acting on a settler's Job today (factors, double drop entries, the source file of each); `CivModApi.biomeBonusAt(level, job, pos)` previews a position.

## Tavern seats and jukeboxes

In the evening settlers spend time in a Tavern: a Pantry whose Tavern Host is on shift. Three tags tell the Tavern what counts as a seat and a jukebox, so furniture and music mods can join without code:

- `civmod:seat_entities` (entity type tag): entities settlers sit on. Default: `minecraft:cushion`. A seat entity counts within 12 blocks of the Pantry; the settler sits on top of its hitbox and looks the way of its yaw.
- `civmod:seat_blocks` (block tag): blocks settlers sit on. Empty by default. The settler sits at the height of the block's collision shape, looks the way of its `facing` property (south, yaw 0, without one) and walks to the block above it.
- `civmod:jukeboxes` (block tag): blocks that count as a jukebox within 8 blocks of the Pantry. Default: `minecraft:jukebox`. A block holds a disc when its `has_record` block state property is true; a block without that property counts when its block entity is a vanilla jukebox that holds an item.

A seat is taken while another settler has booked it for the evening or an entity (a player) rides it; settlers never ride a seat. The numbers of the evening (crowd of 4 settlers, 2 points, factor 1.5 when the crowd and a jukebox with a disc both hold, the radii of 12 and 8 blocks) are datapack values in `data/<namespace>/civmod_entertainment/rules.json`: `tavern_points`, `tavern_factor`, `crowd_size`, `tavern_radius`, `jukebox_radius`. Later packs override earlier ones per value.

### Drinks

A seated guest fetches a drink at the counter of the Pantry, sips it at its seat and gets a little Entertainment for it. The item tag `civmod:tavern_drinks` (default: `civmod:beer`) lists the drinks, so another mod's drink joins by a tag file and no code. A Pantry takes these items like food, but a drink is never food for a settler. The drink's `use_remainder` (a glass bottle for beer) is what the guest keeps and puts back into the Pantry with its next order.

The numbers are datapack values in the same `rules.json`: `drink_points` (0.5, plus 1 % per skill level of the Tavern Host), `sips_min` and `sips_max` (3 and 5), `sip_ticks` (60), `pause_min_ticks` and `pause_max_ticks` (100 and 200), `max_drinks_per_evening` (3), `refill_limit_ticks` (1000: no new drink when fewer ticks are left until 20:00) and `catchup_drinks` (2 for a missed evening).

## Handbook entries

The Settler's Handbook (book `civmod:handbook`, chapters `getting_started`, `settlers`, `jobs`, `logistics`, `defence`) takes entries from addons as data files: see [handbook.md](handbook.md). Modonomicon stays optional for the addon.

## Social life

Settlers greet each other and the players near them. In its normal 5 second decision step a settler that can be interrupted (awake and visible; not away on a Mission, leading Villagers, serving a customer at a counter, eating or playing as a Bard) looks for other settlers of its settlement and for players within the radius and rolls once for each: a conversation (20 %, settlers only), a greeting (30 %) or nothing. A greeting is a head turn and a gesture of 2.2 seconds (a raised hand with a short wave, during which a held item is hidden), needs line of sight and gives no points; the same pair greets again after 60 seconds at the earliest. In a conversation the settler whose roll succeeded walks up to the other, who stops and turns; they talk for 6 seconds with a speech bubble above both and each gets 0.5 Entertainment. A settler talks again after 2000 ticks and at most twice per day, and the walk gives up after 5 seconds without a way. The numbers are datapack values in `data/<namespace>/civmod_social/rules.json`: `conversation_chance`, `greeting_chance`, `radius` (blocks), `greeting_cooldown_ticks`, `conversation_ticks`, `walk_give_up_ticks`, `conversation_cooldown_ticks`, `daily_limit` and `points`. Later packs override earlier ones per value. The server config `socialLife` (default `true`) switches the whole check off.

## Diary entries

Every settler keeps a diary of at most 20 entries, shown in the Chronicle tab of its window. An entry saves only the id of its type, a list of text parameters and the settlement day; the words are built from the type when somebody reads it, in the reader's language. The settlement day counts from the founding of the settlement the settler last joined (founding = Day 1) and is set when the entry is written. A settler that was never in a settlement gets entries without a day number. The registry is `civmod:diary_entry_type` (static, synced to clients).

```java
public static final DeferredRegister<DiaryEntryType> TYPES = CivModApi.diaryEntryTypes("examplemod");
public static final DeferredHolder<DiaryEntryType, DiaryEntryType> FIRST_CATCH =
        TYPES.register("first_catch", () -> DiaryEntryType.of("diary.examplemod.first_catch"));

// somewhere on the server, with a loaded settler:
CivModApi.addDiaryEntry(settler, FIRST_CATCH, List.of("pike"));
```

`DiaryEntryType.of(langKey)` builds the text from a language key with the parameters as its arguments; write the text in the first person ("I caught a %s."). `asBeforeArrival()` lists the type under "Before day X" in the tab, and `asPermanent()` keeps its entries when the diary is full. Without it the oldest entry that is not permanent drops out; the arrival entry is permanent. For words that need more than one key, build the type with its constructor, which takes a function from the parameters to a `Component`. That function runs on the client and must not touch the world.

`addDiaryEntry` returns `false` for anything but a settler on the server, and it writes into the diary of a loaded settler only.

## Settlement Chronicle lines

Every settlement keeps a Settlement Chronicle, the list of its milestones, which the player reads in the Administrator window, 20 lines at a time. A line saves only the id of its type, a list of text parameters and the settlement day (founding = Day 1); the words are built from the type when somebody reads it. The registry is `civmod:settlement_entry_type` (static, synced to clients), separate from the diary's.

```java
public static final DeferredRegister<SettlementEntryType> LINES = CivModApi.settlementEntryTypes("examplemod");
public static final DeferredHolder<SettlementEntryType, SettlementEntryType> FIRST_WHALE =
        LINES.register("first_whale", () -> SettlementEntryType.of("settlement_chronicle.examplemod.first_whale"));

// somewhere on the server, with a loaded settler of the settlement:
CivModApi.addSettlementEntry(settler, FIRST_WHALE, List.of("Kim"));
```

`SettlementEntryType.of(langKey)` builds the line from a language key with the parameters as its arguments; write it in the third person ("%s caught the first whale."). For words that need more than one key, build the type with its constructor, whose function runs on the client and must not touch the world. The chronicle keeps every line it gets, so write milestones, not routine events, and remember what you already wrote if a line belongs there only once. `addSettlementEntry` returns `false` for anything but a settler on the server that belongs to a settlement.
