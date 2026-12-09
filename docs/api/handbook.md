# CivMod addon API: the Settler's Handbook

The Settler's Handbook is a Modonomicon book with the id `civmod:handbook`. An addon adds its own entries to it with data files: an entry is a JSON file in CivMod's namespace, so no CivMod class is involved. The example addon ships one, the Scout under the Adventurer (`example-addon/src/main/resources/data/civmod/modonomicon/books/handbook/entries/jobs/civmod_example_scout.json`); `HandbookGameTests.loads` checks that it loads.

## Modonomicon stays optional

CivMod and the addon both run without Modonomicon; the player then has no book. Without the mod nothing reads the entry files, so they do no harm. An addon that only ships JSON needs no dependency on Modonomicon. An addon that generates its entries with Modonomicon's data generator needs it as a compile dependency (CivMod compiles against 2.23.2) and declares it as `type="optional"` in its `neoforge.mods.toml`, as CivMod does. Keep every Modonomicon class in code that runs only when `ModList.get().isLoaded("modonomicon")`.

## Ids

| What | Id |
|---|---|
| Book | `civmod:handbook` |
| Chapters | `civmod:getting_started`, `civmod:settlers`, `civmod:jobs`, `civmod:logistics`, `civmod:defence` |
| Entry | `civmod:<chapter>/<name>`, e.g. `civmod:jobs/adventurer`, `civmod:jobs/basics` (the core node of the Jobs map) |

The chapters appear as tabs in this order. Getting Started is open from the start; the other four open together once the player has read its last entry, `civmod:getting_started/assign_settlers`. CivMod's entry ids are saved with each player's reading progress and stay as they are.

The chapters and their entries (the entries of the Jobs and Settlers chapters are listed in the files under `src/generated/resources/data/civmod/modonomicon/books/handbook/entries/`):

- `getting_started`: `about`, `found_settlement`, `assign_settlers`
- `settlers`: `overview` and the entries behind it
- `jobs`: `basics`, one entry per Job, `to_logistics` and `to_defence` (jump nodes)
- `logistics`: `overview`, `clerk`, `deliveryman` and the entries behind them
- `defence`: `overview` and the Guard and health entries behind it

## Where the files go

The book id comes from the namespace and the first path segment of a file, so an addon writes into CivMod's namespace, not into its own:

```
data/civmod/modonomicon/books/handbook/entries/<chapter>/<entry>.json
data/civmod/modonomicon/books/handbook/entries/<chapter>/<entry>/pages/<page>.json
```

Prefix the entry name with the addon id (`examplemod_scout`) so two addons never claim the same id. Do not write `book.json` or a category file; CivMod ships them. An entry whose `category` does not exist is skipped, and Modonomicon logs a book error.

An entry file needs `type`, `id` (the entry id, the same as its path), `category`, `x`, `y`, `name` and `icon`. `parents` draws a line to another entry; give a CivMod entry as `civmod:<chapter>/<name>`. Pick a free spot on the chapter's map: two entries on one spot hide each other (the Jobs map has room around `(5, -1)`; CivMod's own test fails when two entries share a spot).

```json
{
  "type": "modonomicon:content",
  "id": "civmod:jobs/civmod_example_scout",
  "category": "civmod:jobs",
  "x": 5,
  "y": -1,
  "name": "book.civmod.handbook.jobs.civmod_example_scout.name",
  "icon": { "id": "minecraft:spyglass" },
  "background": {
    "height": 26,
    "sprite": "modonomicon:modonomicon/themes/default/node/entry_backgrounds/square_gray",
    "width": 26
  },
  "parents": [ { "entry": "civmod:jobs/adventurer" } ]
}
```

A page is a second file; `sort_number` orders several pages, and `title` and `text` are lang keys:

```json
{
  "type": "modonomicon:text",
  "id": "job",
  "title": "book.civmod.handbook.jobs.civmod_example_scout.job.title",
  "text": "book.civmod.handbook.jobs.civmod_example_scout.job.text",
  "show_title_separator": true
}
```

The texts go into the addon's own lang file (`assets/<namespace>/lang/en_us.json`), not into CivMod's. They are Markdown; a blank line starts a paragraph. Minecraft formats every lang value, so a literal `%` is written `%%`. A lone `%` makes the page show "Format error".

## Locks

An entry with no `condition` is open as soon as its chapter is. The chapter lock of CivMod covers it: until the player has read `assign_settlers`, the tab is hidden and so is the entry. CivMod's own entries open one after the other because it generates a lock per entry from its parents. An addon entry that should wait for its parent needs a research bundle of its own, under its own namespace.

An addon must not generate research that way through Modonomicon's data generator. The generated research of the Handbook sits in `data/civmod/modonomicon/research/generated/handbook/` (`facts.json`, `hooks.json`, `nodes.json`). An addon that turns on `withGenerateEntryHierarchyResearch` or uses `entryViewedOnce` in an add-to provider writes files of the same path, and they replace CivMod's, which removes every lock of the book.

The Shift-click on the book's "mark as viewed" button opens every lock that rests on reading an entry. An addon entry with no lock is open anyway.

## With the data generator

The same entry can be generated. Add to the book with `AddToBookSubProvider` and to a chapter with `AddToCategoryProvider`; both write the entries only, no `book.json` and no category file. Lang keys are `book.civmod.handbook.<chapter>.<entry>.<page>.title` and `.text`, and the addon's own language provider (mod id of the addon) writes them.

```java
final class HandbookAddition extends AddToBookSubProvider {
    HandbookAddition() {
        super(Identifier.fromNamespaceAndPath("civmod", "handbook"));
    }

    @Override
    protected void registerDefaultMacros() {
    }

    @Override
    protected void generateCategories() {
        add(new JobsAddition(this).generate());
    }
}

final class JobsAddition extends AddToCategoryProvider {
    JobsAddition(AddToBookSubProvider book) {
        super(book);
    }

    @Override
    public String targetCategoryId() {
        return "jobs";
    }

    @Override
    protected void generateEntries() {
        new ScoutEntry(this).generate().withLocation(5, -1)
                .withParent(BookEntryParentModel.create(Identifier.fromNamespaceAndPath("civmod", "jobs/adventurer")));
    }
}
```

`ScoutEntry` is an `EntryProvider` like CivMod's `HandbookEntry`. Wire it into the data run with `NeoBookProvider.of(event, texts, new ResearchCache(), new HandbookAddition())` and an `AddToModonomiconLanguageProvider(output, "examplemod", "en_us", texts)`, and add no `NeoResearchProvider`: the addon generates no research.

## Numbers

CivMod's pages take their numbers from the code and from the shipped data files. A page of an addon states its own numbers, so check it against the addon's Job when the Job changes.
