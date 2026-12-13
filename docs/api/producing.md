# CivMod addon API – Producing Jobs

A Producing Job makes items on request: a Clerk's stock rule (or another source) posts a request, the Job takes the highest-priority one it has a checked pattern for, resolves intermediates with its own patterns, fetches the inputs (or waits for input deliveries on "Delivery: Deliveryman"), works the recipes at its station and delivers the result. CivMod runs this loop for every Producing Job; the Job only fills in a `ProducingProfile`. Read [getting-started.md](getting-started.md) first.

## Recipes come from recipe types

A profile names one or more vanilla or modded `RecipeType`s (`crafting`, `stonecutting`, `smelting`, `campfire_cooking`, a modded type, …). There is no CivMod recipe format: the player makes patterns from those recipes in the JobBlock's Patterns tab (output only: the first matching recipe; exact inputs: the recipe they match), and recipe viewers show the same recipes. Crafting recipes keep their shape in the 3×3 grid; recipes of other types fill the cells in order with their ingredients.

### Recipe viewer transfer (JEI / REI)

The transfer button of JEI and REI fills a pattern (the open one, else the first empty library slot) from a recipe of every recipe type a registered Producing profile names, vanilla or modded; nothing to register in the addon. The transfer fills the library of the Patterns tab shown (or looked at last). A recipe of a type that library's Job does not follow gets a disabled button with "Not a recipe this Job follows" (the server refuses it as well). Checkmark, filter and limit rules are the same as for any new pattern.

The viewers have to recognise the category of the recipe type:

- **JEI:** the category's recipe type must be `IRecipeType.create(yourRecipeType)` (an `IRecipeHolderType`, uid = the recipe type's id), as JEI's own vanilla categories are.
- **REI:** the display's category id must be the recipe type's id or `<namespace>:plugins/<path>` (REI's vanilla convention; `stone_cutting` and `campfire` are mapped too). A display naming its recipe id (`getDisplayLocation()`) makes a pattern following that recipe; without one the pattern uses exactly the shown items.

Recipes in other categories (custom recipe classes, other category ids) get no button; the player drags the output from the viewer onto a pattern slot instead.

## Register a Producing Job

```java
public static final DeferredHolder<Job, Job> STONECUTTER = JOBS.register("stonecutter", () -> Job.builder(JobCategory.PRODUCING)
        .parent(CivModJobs.CRAFTSPERSON)
        .unlockItem(() -> Items.STONECUTTER)
        .icon(() -> Items.STONECUTTER)
        .hungerFactor(0.5)
        .baseExp(2)
        .jobFactor(1.2)
        .profile(StonecutterProfile::new)
        .build());

final class StonecutterProfile implements ProducingProfile {

    static final TagKey<Block> STATION = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("examplemod", "stations/stonecutter"));

    @Override
    public List<RecipeType<?>> recipeTypes() {
        return List.of(RecipeType.STONECUTTING);
    }

    @Override
    public TagKey<Block> station(RecipeType<?> type) {
        return STATION;
    }
}
```

A Producing Job needs a profile (`build()` fails without one). As a Specialization (`parent`) it works at its parent's JobBlock once its `unlockItem` is in a Station Types slot there ([getting-started.md](getting-started.md#station-types)); as a Base Job it needs a JobBlock from `CivModApi.jobBlock` (its window gets the Storage, Info, Patterns and, with Specializations, Station Types tabs).

Every Producing Job unlocked at a JobBlock has its **own pattern library** and Patterns tab (the Base Job's on top, one per Specialization below the window); a settler works only its Job's library. The library of a Job that is no longer unlocked (its Station Type was replaced) is kept, greyed out and not editable, and works again once the Job is unlocked again.

Ship the station tag, e.g. `data/examplemod/tags/block/stations/stonecutter.json`:

```json
{ "values": ["minecraft:stonecutter"] }
```

and the lang keys `job.<namespace>.<job>`, `job.<namespace>.<job>.indefinite` and `<namespace>.scroll.work_place.<job>` (the station's name, shown by the Scroll of Assignment).

## Profile hooks

| Method | Meaning | Default |
|---|---|---|
| `recipeTypes()` | the recipe types the patterns follow; the first is the main type | required |
| `station(type)` | block tag of the station for a recipe type. The main type's station is the work place of the day (Scroll of Assignment, up to 8; else the nearest within 16 blocks of the JobBlock); other types use the nearest station of their tag | required |
| `inputFilter()` | `ItemFilter` for inputs: an input whose alternatives it all rejects blocks the pattern, rejected alternatives of a tag input are skipped | every item |
| `outputFilter()` | `ItemFilter` for outputs: a rejected output blocks the pattern | every item |
| `domain()` | item tag of a crafting Specialization's domain (see [Domains](#domains)) | none: every recipe |
| `filteredLine()` | state line of a pattern the filters or the domain block, in the Patterns tab | "Outside this Job's domain" with a domain, else "Not allowed for this Job" |
| `checkLimit(skill)` | how many patterns can be checked at the settler's effective skill | 6 + 1 per 5 levels |
| `workTime(recipe)` | operations one execution of a recipe takes (an operation lasts as long as the shared speed formula × job factor says) | 1 |
| `execute(level, recipe, result, consumed)` | what one execution puts into the settler's buffer; the inputs are already taken out | the result plus the inputs' remainders (empty buckets, …), which are delivered to the Clerk with the result; a `smithing_transform` result keeps the base item's components |
| `execute(level, recipe, result, consumed, rest)` | the same for a Job that keeps points between executions: `rest` (`RestPoints`, saved with the JobBlock, in hundredths) is read and set by the Job. The Composter adds a compost chance to it and makes a bone meal per 7 points | calls the four-argument `execute` |
| `toolWear(produced)` | the durability an innate recipe's tool loses for one execution, given what the execution put into the buffer | 1 (the Composter: 1 per bone meal made) |
| `xp(level, recipe)` | the XP one execution earns (`XpGain`, independent of EXP); it repairs Mending tools on the belt, the rest goes into the settler's counter; a pack's `xp` list replaces it | none |
| `ownStep()` | a work step of the Job's own for requests no pattern serves (see [Own work step](#own-work-step)) | none: patterns only |

`ItemFilter.allow(tag)`, `ItemFilter.deny(tag)` and `ItemFilter.ANY` build filters. The Craftsperson is a profile with `crafting` and its crafting-table station, without filters: it crafts everything, slowly (job factor 0.3).

**Occupied stations:** the station of the day and every station of another type a settler crafts at are occupied by it for the day; other settlers of the same or another JobBlock take the next free one ("No free work place" if none). While the settler crafts at a station, players cannot open its GUI (action bar "In use by <name>"). Your Job needs no code for this.

## Own work step

A Job that does not craft from a pattern for some of its requests returns an `OwnStep` from `ownStep()`. It is for work a recipe cannot describe, such as enchanting. The Job keeps its recipe types and its station: the step is worked at the station of the day.

```java
final class EnchantingStep implements OwnStep {
    @Override
    public boolean claims(ServerLevel level, Request request) {
        return request.item().is(Items.ENCHANTED_BOOK);
    }

    @Override
    public Plan plan(Context context, Request request, Map<ItemKey, Integer> have) {
        // two inputs per execution, as many executions as asked for; an execution takes 3 operations
        return new Plan(stack -> stack.is(Items.ENCHANTED_BOOK), List.of(ItemKey.of(Items.BOOK), ItemKey.of(Items.LAPIS_LAZULI)), request.amount(), 3.0);
    }

    @Override
    public List<ItemStack> execute(Context context, Plan plan, BlockPos station, List<ItemStack> consumed) {
        return List.of(enchantedBook(context));
    }
}
```

| Method | Meaning | Default |
|---|---|---|
| `claims(level, request)` | whether the step makes the request. A claimed request is never crafted from a pattern, even if the library holds one for the item | required |
| `plan(context, request, have)` | what to make for a claimed request: a `Plan` with the `product` (what counts as the made thing), the `inputs` of one execution, the number of `executions` at most, and the `workTime` of one execution in operations. `have` counts what the settler can reach (its buffer and the stock) | required |
| `idle(context, have)` | the same without a request, taken up when no request is open that the Job can serve (like [Always produce](#always-produce)); the result goes to the Home Clerk. When its inputs are not in stock the status is "Missing inputs" with the first missing input, and the settlement is asked for the missing inputs that a producer can make (a request at the Home Clerk without a parent request; an item nobody makes, such as an XP item, is not asked for) | no idle work |
| `execute(context, plan, station, consumed)` | what one execution puts into the buffer; the inputs are already taken out, `plan` is the plan the execution was made for. What does not match the plan's `product` (inputs the step did not use up) is delivered with the product | required |
| `xp(context, produced)` | the XP one execution earns, replaced by a pack's `xp` list | none |

`Context` holds the level, the settler's effective skill in the Job, its random source, whether this is catch-up (take the mean instead of rolling), the position of the JobBlock and the station of the day (in `idle` and `plan` the station the work will be done at). One execution makes one item of the request. A `Plan` carries a `seed` (0 by default): a step that rolls something when it plans, such as a price, draws it from `context.random()`, puts it into the plan and rolls the same result again in `execute` from `plan.seed()`.

A Job that works only its own step returns `false` from `craftsFromPatterns()`; its JobBlock window then has no Patterns tab for it.

What the loop does for the step, as for a pattern: it picks the request by priority, limits the executions to what the inputs cover and the buffer holds, claims them, fetches the inputs (or waits for input deliveries on "Delivery: Deliveryman"), works them over the shared work time (the speed formula, the Job factor, fatigue), gives EXP and XP, delivers the product to the posting Clerk and runs the same in catch-up. If not even one execution is covered, the request shows "Missing: ..." with the inputs one execution lacks, the settlement is asked for them with [sub-requests](#not-part-of-the-profile) and the Job works its next priority; the status "Missing inputs" shows as the thought bubble. A step runs no Mastery roll, burns no fuel and has no tool.

## Domains

A crafting Specialization trades the Craftsperson's "everything, slowly" for "its domain, fast": its profile names a domain item tag, and its Job uses job factor **1.2** (four times the Craftsperson's 0.3; set it with `.jobFactor(1.2)` and let datapacks override it through `job_factor` in `civmod_jobs/<job>.json`).

```java
@Override
public Optional<TagKey<Item>> domain() {
    return Optional.of(TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath("examplemod", "domains/wood")));
}
```

- A recipe belongs to the domain if **any input** has an alternative in the tag, so a mixed recipe fits several domains (a piston – planks, cobblestone, iron, redstone – is in a wood, a stone, a metal and a redstone domain).
- A pattern outside the domain is greyed out with "Outside this Job's domain" and cannot be checked (like a filtered pattern; it loses a checkmark it had, e.g. after the tag changed).
- Intermediates follow the same rule: the specialist crafts only intermediates inside its domain. One outside it must be in stock, otherwise the request shows "Missing: …" (a Mechanic making repeaters needs sticks from a Craftsperson or the Clerk's storage).
- Domains are item tags, so datapacks change them. CivMod's built-in Mechanic (unlocked by and working at a Crafter, `crafting`) uses `civmod:domains/redstone`, its Smith (unlocked by and working at a smithing table, `crafting` and `smithing`) uses `civmod:metals`, its Fletcher (fletching table, `crafting`) `civmod:domains/fletching`, its Stonemason (stonecutter; `stonecutting` at the stonecutter, `crafting` at a crafting table nearby) `civmod:domains/stone` and its Dyer (loom, `crafting`) `civmod:domains/dye`.

## Station extras

Blocks near a Job's station of the day can **replace** its base job factor: the Smith works at 0.3 without and at 1.2 with an anvil near its smithing table. Station extras are datapack data in the Job's `civmod_jobs/<job>.json`, so they work for every Job, CivMod's and yours, without code:

```json
{
  "station_extras": [
    { "blocks": "#minecraft:anvil", "radius": 4, "job_factor": 1.2 },
    { "blocks": ["create:mechanical_press", "minecraft:grindstone"], "radius": 2, "job_factor": 1.5 }
  ]
}
```

- `blocks`: a block id, a `#tag` or a list of both. `radius`: 1–8 blocks around the station in every direction (a cube). `job_factor`: the base job factor while a matching block stands there.
- Several entries match: the **highest** `job_factor` counts (no adding). None matches: the Job's own `job_factor`.
- Read once when the station of the day is chosen and kept for that day; a block placed or removed later counts from the next day (or when the settler has to choose a new station, e.g. its station was broken). After loading a world it is read again.
- Not a bonus multiplier: biome bonuses (and later other speed multipliers) act on the result.
- A later pack's file replaces the whole list. Station extras take effect where the job factor counts: the station of the day of a Producing Job (Resource Collection and Mission Jobs have no job factor in their speed).
- Ask for the factor acting on a settler today with `SettlerWork.jobFactor(level, jobBlock)`.

## Smithing recipes

A profile with `smithing` works `smithing_transform` recipes (netherite upgrades): the result keeps the base item's components like at a vanilla smithing table (enchantments, damage, name). Armor trims (`smithing_trim`) keep their base item and are no patterns.

## Parallel stations and fuel

A furnace Job (CivMod's Smelter, its Cook and Founder, or a modded smeltery) works several stations at once and burns fuel. Two optional hooks turn this on; the loop does the rest.

| Method | Meaning | Default |
|---|---|---|
| `parallelStations(jobBlockLevel)` | how many stations of the main recipe type a settler works at once, each with its own charge | 1 |
| `fuel()` | the default fuel list in priority order (at most 6 items); present = the Job burns fuel | empty: no fuel |

```java
@Override
public int parallelStations(int jobBlockLevel) {
    return jobBlockLevel; // 1 furnace at level 1 … 5 at level 5
}

@Override
public Optional<List<Item>> fuel() {
    return Optional.of(List.of(Items.COAL, Items.CHARCOAL));
}
```

**Parallel stations.** Datapacks override the number per JobBlock level with `parallel_stations` in `civmod_jobs/<job>.json` (a list from level 1; levels beyond the list use its last value; at most 8):

```json
{ "parallel_stations": [1, 2, 3, 4, 5] }
```

- The station of the day comes first; the further ones come from the JobBlock's scroll work points if it has valid ones, else from the stations of the main type nearest to the JobBlock (within 16 blocks, inside the border). Each one is occupied for the day, so several settlers of one JobBlock never share a station. While a settler is short of stations it looks for more at most every 30 s.
- Every station smelts its own charge (one execution at a time) at the full speed of the speed formula; the biome bonus of the station of the day applies to all of them. Steps of another recipe type run only at their own station.
- A station that holds items or burns on its own (a furnace a player uses) is never chosen: it is free only while its inventory is empty and it is not lit by vanilla. Hoppers are not blocked.
- While a charge runs, the station shows its lit state (if its block has one) and players cannot open it.
- A station broken during a charge loses that charge: the inputs never left the buffer and are worked at the next station.

**Fuel.** With `fuel()` present the JobBlock gets a Fuel tab: up to 6 ghost slots shared by all settlers of the block, the order is the priority, the profile's list is the default until the player changes it. Only items with a vanilla burn time (`minecraft:cooking_fuel` component) are taken.

- Every execution needs heat: the recipe's cooking time for a cooking recipe (`AbstractCookingRecipe.cookingTime()`) divided by the station's vanilla cooking speed (2 for a smoker or blast furnace, any block of the `minecraft:block/fast_cooking` predicate), 200 ticks otherwise. Fuel per item therefore stays vanilla, whatever the settler's speed.
- A cooking recipe's work time (`workTime`) is divided by the same cooking speed: CivMod's Cook and Founder are twice as fast as the Smelter on the same 200-tick recipes.
- Each station keeps the *Remaining Heat* of the fuel it burnt, on its block entity, for its next charge: one coal (1600 ticks) smelts 8 items, also over 8 single-item rounds. A broken station loses it.
- A round fetches its fuel with its inputs (from the collect inventory and the requesting Clerk, or as input deliveries on "Delivery: Deliveryman"): the heat its charges need minus the stations' Remaining Heat, burning the highest-priority listed fuel in the buffer or in stock first. It claims only as much as the fuel covers.
- No listed fuel in stock: with exactly one fuel listed, job status and request name it ("Missing: 1× Coal"); with several (any will do) or none listed, both say "Missing: Fuel" (`Request.Missing.ANY_FUEL`). A listed item that does not burn is skipped for the next listed fuel.
- Fuel rests stay in the settler's buffer for the next rounds; they never go to the drop-off. A burnt lava bucket leaves its bucket.

## Innate recipes

Job-only recipes the player cannot craft anywhere: CivMod's recipe type `civmod:job_crafting` (`JobCraftingRecipe`). Every Producing Job named in `jobs` knows them, CivMod's and yours, without code: a profile does not list the type in `recipeTypes()`. Put them in `data/<namespace>/recipe/` like any recipe:

```json
{
  "type": "civmod:job_crafting",
  "jobs": ["civmod:fletcher"],
  "ingredients": ["#minecraft:wool"],
  "result": { "id": "minecraft:string", "count": 2 },
  "tool": "#c:tools/shear",
  "station": "#civmod:stations/fletcher"
}
```

- `jobs`: Job ids. A Job that is neither Producing nor Resource Collection (or not registered) is ignored with a log warning. Resource Collection Jobs use innate recipes differently (`requires`, `weight`): see [Resource Collection Jobs](resource-collection.md#innate-recipes).
- `ingredients`: 1–9 entries, shapeless. An entry is an item id, `#tag` or list (like vanilla recipes) that uses up one item, or an object `{ "ingredient": ..., "count": 8 }` that uses up `count` items. `count` is 1 to 64 and defaults to 1; a recipe with a `count` of 0, a negative one or one above 64 is rejected when the datapack loads, with a log message. The items in total may exceed 9 (a chestplate of 8 wool and 2 string is `[{ "ingredient": "#minecraft:wool", "count": 8 }, { "ingredient": "minecraft:string", "count": 2 }]`), but there are at most 9 entries. A tag entry with a `count` takes any mix of the tag's items. A Resource Collection recipe (with `requires`) takes no `count` above 1. The Patterns tab and the recipe viewers show one slot per entry (the tooltip and the viewer slot name the count); the settler fetches all the items before it starts, and the chain resolution asks the Clerk's stock, or a sub-request, for all of them.
- `result`: the item stack one execution makes. Optional if the recipe has `drops`; a recipe with neither is rejected when the datapack loads, with a log message.
- `drops` (optional): random results, see [Drops](#drops) below.
- `tool` (optional): an item id or `#tag`. The settler takes the tool from its collect inventory onto its belt at the start of a round (like a Resource Collection tool) and wears it by 1 durability per execution; Unbreaking works. Without the tool on the belt or in the collect inventory only this recipe is skipped, and the Patterns tab marks it ("Needs Shears"); the Job keeps working its other recipes.
- `station` (optional): a block `#tag`. The settler works the recipe at the nearest such station within 16 blocks of the JobBlock (like a step of another recipe type); without `station` the station of the Job's main recipe type counts. A missing station skips and marks the recipe ("Needs a Water Cauldron nearby"); the search runs at most every 30 s per settler and tag.
- `station_after` (optional): a block state that replaces the station block after every execution, for a station the work uses up. It is a block id for the default state (`"minecraft:cauldron"`) or `{ "id": "minecraft:cauldron", "properties": { ... } }`. The block replaced is the one the recipe was worked at: the recipe's own `station`, else the Job's main station. The replaced block is no station any more (unless the new state is in the tag again), so the next pick skips the recipe and marks it ("Needs a station nearby: Lava Cauldron") until a new station stands; the cached search is forgotten at once. Without `station_after` the station stays as it is. A recipe with `requires` (Resource Collection) takes none. The JEI and REI category "Job Recipes" adds "Afterwards the station turns into: Cauldron" to the tooltip of the station slot.

```json
{
  "type": "civmod:job_crafting",
  "jobs": ["civmod:bottler"],
  "ingredients": ["minecraft:bucket"],
  "result": { "id": "minecraft:lava_bucket" },
  "station": "#civmod:stations/lava_cauldron",
  "station_after": "minecraft:cauldron"
}
```

In the library innate recipes sit in the first slots, ordered by recipe id, with a lock (tooltip "Innate recipe of the Fletcher"). They count towards the checkmark limit and are checked automatically like every new pattern while the limit has room; the player can only check and uncheck them and set "Always produce" (no edit, clear, overwrite or recipe viewer transfer). Your profile's `domain()` and filters do not apply to them: naming the Job in `jobs` is the opt-in. When a datapack adds an innate recipe later, a player pattern on a slot it needs moves to the next free slot (lost if all 54 are used: patterns are ghost items); a removed innate recipe frees its slot; the check state is kept per recipe id. JEI and REI show innate recipes in a display-only "Job Recipes" category (inputs, result, tool, station, the Jobs' icons as catalysts). The example addon's Stonecutter has one (`data/civmod_example/recipe/stonecutter/mossy_cobblestone.json`).

**A Job with innate recipes only.** CivMod's Crusher (grindstone) and Concrete Mixer (water cauldron) work nothing but innate recipes. Their profile lists `crafting` as its only recipe type, names the one station, and returns a `domain()` whose item tag (`civmod:domains/none`) is empty, so no crafting pattern a player makes passes the domain and every library slot beyond the innate recipes stays unusable. Copy that shape for your own Job: the Crusher's nine recipes are plain files in `data/civmod/recipe/crusher/`, and the Mixer reuses the water cauldron tag the Dyer bleaches at. The recipes carry no `station`, so the main station is the work place; without it the Job reports "No work place". The Mixer's 16 recipes are not written by hand: `./gradlew runData` generates them (`ConcreteMixerRecipes`, output in `src/generated/resources/data/civmod/recipe/concrete_mixer/`, committed).

### Drops

`drops` makes an innate recipe draw its result. Each execution draws one outcome among weighted outcomes and makes its stacks, so the settler of a Sifter finds a dye, an ore or, with a high skill, a gem in a block of sand. The outcomes are either written into the recipe or named as a shared pool by id:

```json
{
  "type": "civmod:job_crafting",
  "jobs": ["civmod:sifter"],
  "ingredients": ["minecraft:sand"],
  "drops": "civmod:sifter",
  "tool": "#minecraft:shovels"
}
```

```json
"drops": [
  { "weight": 3, "results": [] },
  { "weight": 1, "min_level": 10, "results": [{ "id": "minecraft:flint", "count": 2 }] }
]
```

An outcome has these fields (`DropOutcome`):

- `weight`: at least 1. The chance of an outcome is its weight divided by the total weight of the outcomes in the draw.
- `min_level` (optional, default 1): the settler's skill level in the Job from which the outcome is in the draw. The outcome stays in the draw at every higher level, so cheap finds never go away. The level counts as the settler's effective skill, which the JobBlock's level caps (20 per level): a skill of 100 needs a level 5 JobBlock.
- `results`: the stacks the outcome gives. The list may be empty (the settler finds nothing) or hold several stacks. Items, counts and components are validated when the datapack loads; an unknown item rejects the recipe.

A pool is the file `data/<namespace>/civmod_drop_pools/<name>.json`, named `<namespace>:<name>` in `drops`:

```json
{
  "outcomes": [
    { "weight": 200, "results": [{ "id": "minecraft:bone_meal" }] },
    { "weight": 100, "min_level": 21, "results": [{ "id": "minecraft:redstone" }] }
  ]
}
```

The pool files of all packs with the same id are merged: their outcomes are added, lowest pack first. A pack that ships `civmod_drop_pools/sifter.json` in the `civmod` namespace adds finds to the Sifter. A file that does not parse is skipped with a log warning and the other files of the pool still count. A recipe that names a pool nobody ships finds nothing; the log says so once per datapack load. A recipe with `drops` and `requires` is rejected (a Resource Collection recipe makes one product).

How a recipe with `drops` runs:

- **Only through "Always produce".** The result of a draw is not known beforehand, so such a recipe cannot serve a request: the request pick leaves it out and it does not hold an always-produce round back. The player checks the pattern, sets the box and the amount per round. The finds go to the Home Clerk, or to the own drop-off without one. A Max rule does not apply to it, because the pattern's icon is only one of the possible finds; without a Max rule it runs until Clerk and drop-off are full.
- **The Patterns tab icon** is the `result` if the recipe has one, else the first stack any outcome gives. A recipe with both `result` and `drops` makes the result on every execution and draws on top of it.
- **One draw per execution.** The tool wears by 1 durability per execution as usual, whatever the draw gives.
- **JEI and REI** show the possible stacks in the result slot of the "Job Recipes" category; the tooltip of a stack names its chance in percent and the level it needs (the chance counts the outcomes in the draw at that level).
- **Tests** can script the draw: `DropPools.script(RandomSource)` replaces the random source of every draw until it is called with `null`, and `DropDraw.draw(outcomes, level, random)` is a pure function over any `RandomSource`. The draw asks the source once for a number below the total weight of the outcomes in the draw; the outcomes take turns in file order.

## Relevant components

All potions are the one item `minecraft:potion`, and an enchanted book is `minecraft:enchanted_book`; what they are is in a data component (and an enchanted pickaxe differs from a plain one by its enchantments). Patterns, requests, stock, stock rules, Delivery tasks and the filter of a Delivery Slip therefore name a thing by its item plus its **relevant components** (the internal value type `ItemKey`). Two stacks are the same thing when the item and those components are equal. Every other component (custom name, damage, lore) is ignored, so a renamed Potion of Healing is still a Potion of Healing, and a water bottle is not.

The base mod registers three components: `potion_contents`, `enchantments` and `stored_enchantments`. An enchanted pickaxe and a plain pickaxe are two things, a Sharpness book and a Protection book are two things, and two books with the same enchantment and rank are one thing. Damage, a custom name, lore and the masterwork components stay ignored. An addon does not register the enchantment components. An addon whose items differ by another component adds it once while it loads, before any pattern is read:

```java
RelevantComponents.register(MyComponents.TIER.get());
```

What this changes for an addon Job: a pattern for a potion stays apart from a pattern for another potion; an exact pattern with a Potion of Healing in its grid takes that potion only (recipe patterns still take whatever the recipe's ingredients accept, except an enchanted piece or book: those are a kind of their own and only an exact pattern takes them); the recipe viewer transfer copies the relevant components of the shown stacks into the pattern; and an innate recipe with a `result` that has components (`{"id": "minecraft:potion", "components": {...}}`) makes a pattern for exactly that thing. The profile needs no code for any of this. Ingredient entries of an innate recipe stay item or tag based.

`RelevantComponents` is experimental like the rest of the API.

## Enchanting table offers

The Enchanter makes enchanted books at an enchanting table (a block of the tag `civmod:stations/enchanter`, next to the JobBlock). It does not calculate the offers itself: it asks for them, so the strength of a book follows the table. For a vanilla table or a table of a mod that changes shelves, costs or the choice of enchantments through NeoForge's usual ways (`getEnchantPowerBonus`, `EnchantmentLevelSetEvent`), the base mod rebuilds the vanilla menu's calculation and nothing has to be registered. A table block with a **menu of its own** cannot be read that way. Its addon registers a provider for the tables that are its own:

```java
public final class StudyTableOffers implements TableOfferProvider {

    @Override
    public boolean declares(ServerLevel level, BlockPos table) {
        return level.getBlockState(table).is(MyBlocks.STUDY_TABLE.get());
    }

    @Override
    public List<TableOffer> offers(ServerLevel level, BlockPos table, long seed) {
        // three offers, lowest slot first; the Enchanter takes the topmost one that enchants something
        return List.of(offer(5, 1), offer(10, 2), offer(15, 3));
    }
}

// once while the addon loads, e.g. in the mod constructor:
CivModApi.registerOfferProvider(new StudyTableOffers());
```

- `declares` says whether the provider answers for the table at a position. The Enchanter asks the registered providers in the order they were registered and uses the first one that declares the table; a table no provider declares gets the base mod's offers. Registering a provider twice does nothing. The base mod has no code for any particular mod.
- `offers` returns the three offers of the table to a plain book, lowest slot first (`new TableOffer(level, enchantments)`; `level` 0 and no enchantments for a slot that offers nothing). `seed` is the number the table rolls with: the same seed has to give the same offers, because the Enchanter plans a book with a seed and makes it with the same seed.
- The Enchanter takes the topmost offer that enchants something. It pays XP points for the offered `level` (the vanilla points of three levels counted down from it: level 8 costs 57, level 30 costs 306) and puts the offer's enchantments on a book. It pays no lapis and takes no enchantment the provider does not offer.
- Both methods run on the server thread, once per book, never per tick. A provider that throws is logged and skipped for that call; the next provider or the base mod answers.
- The addon puts its table block into the block tag `civmod:stations/enchanter` (`data/civmod/tags/block/stations/enchanter.json`) so the Enchanter works at it. The example addon's Study Table shows both parts (`StudyTableOffers`).

`TableOfferProvider`, `OfferProvider` and `TableOffer` are experimental like the rest of the API. GameTests fix the offers with `TableOffers.use(provider)` (replaces the base mod's calculation for tables no addon declares) and take an addon provider out again with `TableOffers.unregister`.

## Checkmarks

Only checked patterns are worked. Each library has its own checkmark limit; only checked patterns the Job can use count against it. A new pattern is checked automatically if it makes something, the profile can use it and a checkmark is free. At the limit it stays unchecked, and the Patterns tab shows "A Stonecutter masters only 6 recipes at once – choose which to check." until the player's next edit of the library. A pattern the filters reject stays unchecked without that line, and loses a checkmark it had. Replacing a pattern keeps its checkmark. Several settlers working the same Job at one JobBlock share its library; its limit is the one of the highest effective skill among them (`checkLimit` of the best settler). When the limit drops (the best settler leaves or switches Job), the last checked patterns the Job can use lose theirs.

## Always produce

A checked pattern set to "Always produce" in the pattern editor is worked without a request, for every Producing Job and without a profile hook. It is the lowest priority: only while the Job has no request it has a checked pattern for. Such patterns take turns, each round with its own "Produce at once" (crafts per round, as far as materials, buffer and fuel allow); the result goes to the Home Clerk (no Home Clerk: the own drop-off). A pattern without inputs, or whose output reached an active Max rule of the Home Clerk, passes its turn without an error status; without a Max rule it runs until Clerk and drop-off are full ("Drop-off full"). Nothing is reserved: inputs stay usable for everyone until they are taken. The turn is not saved. Setting the box checks the pattern, so the checkmark limit applies. Innate recipes can be set as well. A recipe with [`drops`](#drops) runs only here.

## Mastery

A Producing Job has Mastery when it has a parent: the Job you register with `.parent(...)` (see [Register a Producing Job](#register-a-producing-job)). Nothing else is needed, there is no profile hook or flag. The Craftsperson and the Smelter have no parent and never roll; the Specializations of CivMod and every addon Job with a parent do.

On every finished craft the settler rolls. The chance is its effective skill in the Job times `chance_per_level`, at most `max_chance` (by default skill ÷ 10 %: 0.1 % at level 1, 10 % at level 100). After a hit it rolls again with the same chance, up to `max_hits` hits (3). What the hits do depends on the recipe:

- **A recipe with at least `saving_min_ingredients` ingredient items (3), counts included.** The hits save material: ingredient items × `saving_share` (0.13) × hits, rounded down, at least `saving_minimum` (1), and never all of them. The saved items are picked at random among the ingredient items. They are not used up, so they stay in the buffer and leave no remainder (a saved milk bucket makes no empty bucket).
- **A smaller recipe** (a furnace, smoker or stonecutting recipe, a brewing step, a small innate recipe). Every hit adds the recipe's result once more. The extra items go into the buffer and are delivered with the rest; the buffer takes them even when it is full, a craft overshoots its capacity by at most three results.
- **A recipe whose result has durability** (`MAX_DAMAGE` above 0: tools, weapons, armour, clothing, bows, shields) makes a [masterwork](#masterworks) instead of a saving. Reversible recipes do not matter here, only the result does.
- **Reversible recipes** get neither saving nor extra output. A recipe is reversible when its result is an ingredient of another recipe whose result is one of its own ingredients (nine iron ingots make an iron block, an iron block makes nine ingots). The mod finds them once per datapack reload, over every recipe it can lay out in a pattern, innate recipes included. There is no tag to mark more by hand. A pattern that names no recipe never rolls.
- **A recipe that only draws** (an innate recipe with `drops` and no `result`, like the Sifter's) has no result to improve and is left out.

Live play shows a saving or extra output as a few particles at the settler, with no message. A masterwork also gets a sound and a message (see below). Catch-up rolls the same way through the same code and shows nothing.

The values are the file `data/<namespace>/civmod_mastery/rules.json`; the files of all packs are merged, later values override single fields, and a missing field keeps its default. A file with a value out of range is rejected as a whole with a log error and the defaults stay:

```json
{
  "chance_per_level": 0.001,
  "max_chance": 0.1,
  "max_hits": 3,
  "saving_share": 0.13,
  "saving_minimum": 1,
  "saving_min_ingredients": 3
}
```

| Field | Range | Default |
|---|---|---|
| `chance_per_level` | 0 to 1 | 0.001 |
| `max_chance` | 0 to 1 | 0.1 |
| `max_hits` | 0 to 16 | 3 |
| `saving_share` | 0 to 1 | 0.13 |
| `saving_minimum` | 0 to 64 | 1 |
| `saving_min_ingredients` | 1 to 64 | 3 |

The skill is the effective level the JobBlock's level caps (see [Drops](#drops)), the same one the Sifter's draw uses. Mastery changes no item identity: an item made with a saving or extra output is a plain item.

### Masterworks

Every hit on a craft whose result has durability is one effect of a masterwork. A hit draws freely: the pool `all` and the pool of the item's kind are one list, and each effect in it has the same chance. Nothing is guaranteed, so with the default file a pickaxe's hit is as likely mining speed as durability, and every combination of effects can come up. The same effect drawn twice adds up, but an effect listed in both `all` and a kind counts as one entry in the list, so it is no more likely than the others. A kind is an item tag; the first kind in the list whose tag holds the item counts, so list an item that is in two tags (an axe is a tool and a weapon) in the kind you want it to have. An item of no kind, and a kind with no effects, draw from `all` alone, so a bow with three hits has durability +75 %.

The pools are the file `data/<namespace>/civmod_mastery/masterworks.json`: `all` holds the effects every item can get, each kind the effects only its items can get on top. The files of all packs are merged, a later file replaces `all` or `kinds` as a whole when it sets them, and a file that does not parse is rejected with a log error (the fallback is durability +25 % for all items and no kinds). The default file:

```json
{
  "all": [
    { "parts": [ { "type": "durability", "amount": 0.25 } ] }
  ],
  "kinds": [
    {
      "tag": "civmod:masterwork/tools",
      "effects": [ { "parts": [ { "type": "mining_speed", "amount": 0.1 } ] } ]
    },
    {
      "tag": "civmod:masterwork/weapons",
      "effects": [ { "parts": [ { "type": "attribute", "attribute": "minecraft:attack_damage", "amount": 1.0 } ] } ]
    },
    {
      "tag": "civmod:masterwork/armour",
      "effects": [
        {
          "parts": [
            { "type": "attribute", "attribute": "minecraft:armor", "amount": 1.0 },
            { "type": "attribute", "attribute": "minecraft:armor_toughness", "amount": 0.5 }
          ]
        }
      ]
    }
  ]
}
```

An effect is a list of parts that come together (armour +1 and toughness +0.5 are one effect). A part is one of:

| `type` | Fields | What it does |
|---|---|---|
| `durability` | `amount`, above 0 | The item's own durability times 1 + sum of the amounts (0.25 and 0.25 make +50 %), rounded down. |
| `mining_speed` | `amount`, above 0 | Raises the speed of every `tool` rule of the item by the same share. The blocks and drops of the rules stay, so the tool tier stays. The default mining speed of the tool is not changed. |
| `attribute` | `attribute`, `amount` | Adds the sum of the amounts as one modifier (add value) to the item's own attribute modifiers, which stay. The modifier counts in the slot of the item's own modifier of that attribute, else in the slot the item is worn in, else in the main hand. |

The tags of the default kinds are `civmod:masterwork/tools` (pickaxes, axes, shovels, hoes), `civmod:masterwork/weapons` (swords, spears) and `civmod:masterwork/armour` (all armour and the clothing tags of CivMod). Replace or extend them with an item tag file like any other tag.

A masterwork carries its effects and the name of its maker in one data component, `civmod:masterwork`. The durability, the tool speed, the attribute modifiers, the name, the rarity and the lore are worked out from that component and the item's own defaults, never from what the stack carries, so the bonuses always sit on top of the item's own stats. A smithing upgrade (a netherite upgrade of a masterwork diamond pickaxe) keeps the component, and the new item gets the same bonuses on top of its own durability, mining speeds and attributes. A hit on the upgrade adds its effect to the stored ones and the first maker stays. A craft still has at most three hits, but the effects add up over the upgrades, and the rarity follows the total number of effects. A settler works the bonuses out over the new item on every craft it finishes. For a player at the vanilla smithing table NeoForge has no event while the result is offered, so the bonuses are worked out when the player takes the result (a click or a shift click); until then the table's preview shows the old item's durability and name. Its look is fixed: the name "Masterwork" plus the item name through `ITEM_NAME` (a rename in the anvil goes to `CUSTOM_NAME` and keeps the prefix underneath), the rarity by the number of effects (one is yellow, two aqua, three or more light purple) and the lore "Made by" plus the maker's name, then one line each for the durability and the mining speed, which vanilla does not show. Attribute bonuses show through vanilla's own tooltip.

In live play a masterwork plays a sound and particles at the settler and sends an action bar message to every player within 24 blocks ("Jacob made a Masterwork Iron Pickaxe!"). Catch-up makes the masterwork but shows nothing and sends no message.

None of the masterwork components, the `civmod:masterwork` component included, is a [relevant component](#relevant-components), so the Clerk, stock rules, requests, patterns, the tool tier and recipe ingredients treat a masterwork as the plain item. Settlers do not prefer masterworks when they choose a tool: the choice looks at the tier and at enchantments only. Anvil, Mending and enchanting leave the components alone.

## Not part of the profile

Request picking, chain resolution, reservations, input and result deliveries, catch-up, "Always produce", the Patterns tab and the Fuel tab are CivMod's loop and work the same for every Producing Job.
