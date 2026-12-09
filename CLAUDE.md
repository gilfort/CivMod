# CLAUDE.md

Guidance for Claude Code when working on CivMod.

## Project

NeoForge mod for Minecraft 26.3 (Java 25, ModDevGradle). Settlement/NPC management mod: NPCs with jobs, skill levels, needs, JobBlocks, missions.

- Code: `C:\Users\jangi\Programming\CivMod` (package `com.gilfort.civmod`, mod id `civmod`)
- Design docs (Obsidian vault): `C:\Users\jangi\Nextcloud\CivMod\CivMod`
  - `Overview.md` – entry point, links all systems
  - `Systems/` – core systems (Jobs, JobBlock, JobSkill Level, Needs, Settlement, NPC Population, ...)
  - `Jobs/` – one file per job
  - `Story.md` – narrative play-through describing the intended experience

```bash
./gradlew build          # JAR in build/libs/
./gradlew runClient      # dev client
./gradlew runData        # data generation
scripts/gradle-quiet.sh build     # build or runData (or any task): prints only compile errors, warnings in files you changed, failures, and the generated-file changes; log in build/gradle-<task>.log
scripts/gametest.sh      # build + all GameTests, prints only the summary and the 10 slowest tests (log in build/gametest.log)
scripts/gametest.sh -t 'civmod:deliveryman_*'  # only matching GameTests (namespaced ID with wildcards)
scripts/bench-compare.sh # benchmark median: main vs HEAD (rule 2 evidence); only on the user's request
```

**GameTests:** while working on a story, run only the tests it touches (`-t`, several runs as needed). The full suite takes ~20 min and runs in CI on every PR; run it locally only on the user's request. Per-test run times: `build/gametest-report.xml`. Background: vault `Systems/GameTest Runtime.md`.

**Minecraft and NeoForge sources:** `build/moddev/artifacts/*-sources.jar` (e.g. `minecraft-patched-26.3.0.102-sources.jar`). Read a class with `unzip -p <jar> net/minecraft/world/item/SpawnEggItem.java`. Never search the disk for them.

**Gradle:** run `build` and `runData` through `scripts/gradle-quiet.sh` (it adds `-PnoDevMods` for `runData`), not `./gradlew` directly; this includes subagents. Read the log only for lines the summary points to.

**Large output** (logs, build and GameTest output, test reports, JSON, session logs): filter it first (`grep`, `tail`, `--jq`) or write it to a file in the scratchpad, then read only the lines you need.

**Coding standards** (English-only output, GUI look, state handling, clean code, review checks): `CODING_STANDARDS.md`. Read it before writing code, commits, issues or PRs.

## Workflow skills

The chain from idea to merged PR lives in the `gilfort` plugin; `/gilfort:workflow` lists which skill fits which step. Use the `gilfort:` skills for deciding, specs, implementing, code review and TDD, not the `mattpocock-skills:` versions of the same steps.

## Skills for every session

The `gilfort` plugin loads `i-have-adhd` into every session; it shapes all chat with the user. Invoke `/humanizer` at the start of every session, before the first reply, and apply it to every text other people will read: code comments, wiki and vault pages, in-game texts, issues, PR descriptions, commit messages and any other published source.

## Working Rules

### 1. One user story per session
- One story per session and branch; stories that don't depend on each other may run in parallel sessions, each in its own worktree.
- For every user story the user proposes, run the `/gilfort:decider` skill to interview the user **before** creating it on GitHub.
- Only after grilling is complete: create the GitHub issue (English, with acceptance criteria derived from the grilling).

### 2. Performance impact
When a request or user story will have a significant performance impact (e.g. per-tick scanning, pathfinding for many NPCs, large area searches, chunk loading, frequent network sync, large saved data), explain **before implementing**:
- what the impact is (server tick time, memory, network, client FPS) and how it scales (per NPC, per settlement, per chunk),
- options to reduce it (e.g. tick throttling/staggering, caching, event-driven updates instead of polling, spatial indexing, batching, limits/config values),
- a recommendation. Let the user choose.

Run performance tests (`scripts/bench-compare.sh` and other benchmarks) **only when the user asks**: they take very long and cost a lot of time and tokens. This also applies to subagents and reviews; pass the rule on in their prompts.

### 3. Design docs are the source of truth
- The Obsidian vault (`C:\Users\jangi\Nextcloud\CivMod\CivMod`) is the basis for everything we build. Read the relevant files before designing or implementing a feature.
- If code and docs disagree, point it out and ask instead of guessing.
- Every decision made in chat (during grilling or otherwise) is written into the matching `.md` file(s) in the vault, using a `## Decisions` section at the end of the file:

  ```markdown
  ## Decisions

  - **2026-10-11** – <decision>. *Reason:* <rationale>.
  ```

- A decision or open topic that puts something off until later (another module, spec, compat release, "revisit later") ends with the tag `#on-hold`. Drop the tag when it gets built or decided. `grep -rn "#on-hold"` over the vault is the full on-hold list; `Wishlist.md` stays the separate list of wishes.

- Use Obsidian wiki links (`[[Jobs]]`, `[[JobBlock|JobBlocks]]`) to link related files. Create a new file in `Systems/` or `Jobs/` if no fitting one exists and link it from `Overview.md`.

- **Keep the plain-English section in sync with the code.** Every vault article of a job or system has a plain-English section (`## Behaviour in Plain English (from code)` in `Jobs/`, `(plain English, from code)` in the title of the `Systems/` pages). Whenever a change touches a job or a system, update that section in the matching article in the same story:
  - Rewrite the changed part so it states the new behaviour. Do not append a "now also ..." note and do not keep the old wording next to it.
  - The section describes only code that exists and runs. Never describe comments, TODOs, plans or intended behaviour there; those belong in the other chapters of the article (`## Decisions`, design text).
  - Check it against the code before you finish the story. The user reads these sections and leaves tagged comments in them to define changes directly, so a wrong sentence there leads to wrong instructions.

- **Keep The Settler's Handbook in sync with the game.** The in-game book (Modonomicon, generated by datagen in `src/main/java/com/gilfort/civmod/datagen/handbook/`) states rules and default numbers. Whenever a story changes a Job, a system or a number the book states, update the affected pages in the same pull request:
  - Edit the chapter or Job class that holds the page, run `./gradlew runData -PnoDevMods` and commit the regenerated files; never hand-edit generated files.
  - Take numbers from the code (`getDefault()`, public constants), so a changed default changes the page on its own.
  - A new Job gets a short entry on the Jobs map; a new system gets an entry in the chapter it belongs to. Entry ids stay stable (they hold reading progress). Nothing about unbuilt features.
  - The review checks of `CODING_STANDARDS.md` flag a diff that changes a book-relevant rule without touching the book.

### Versioning
`mod_version` in `gradle.properties`, bumped once, in the last commit of the PR that delivers the work, right after merging `origin/main` into the branch (parallel branches would otherwise conflict on it):
- **Finished spec:** minor +1, fix version back to 0 (e.g. 0.16.3 → 0.17.0). Stories of a spec do not bump on their own.
- **Issue without a spec:** fix version +1 (e.g. 0.16.0 → 0.16.1).
- **Major version:** only on the user's command.

### Git workflow
- One branch per story: `story/<issue-nr>-<short-name>`; Conventional Commits in English.
- Each story ends with a pull request referencing the issue (`Closes #<nr>`); CI (build + GameTests) runs on every PR.
- Issues: user story, acceptance criteria from grilling, reference to vault file *names* only (vault and PRD stay local); milestone and labels per `docs/agents/issue-tracker.md`.
- **Branch protection:** `main` is protected by the repository ruleset `main`: the CI check `build` must pass on a branch that is up to date with `main` (strict status checks) before a PR merges, and force pushes and deleting the branch are blocked. Repository settings: auto-merge allowed, head branches deleted automatically after merge.
- **Merging:** Claude enables auto-merge with a merge commit (`gh pr merge <nr> --auto --merge`). GitHub merges once `build` is green and deletes the remote story branch itself. If GitHub refuses auto-merge because the PR is already "clean" (`build` already green), merge directly with `gh pr merge <nr> --merge`. If the PR is `BEHIND` `main` (`gh pr view <nr> --json mergeStateStatus`), auto-merge sits even with `build` green: run `gh pr update-branch <nr>`, which reruns `build`; auto-merge stays on. Claude does not wait for CI or poll it. A red check blocks the merge; report it to the user. After the merge, Claude cleans up locally: `git switch main`, `git pull`, `git branch -d story/<…>`.
- **Auto-cleanup and auto-hibernate:** the Usage panel has two switches under "After merge", handled by the `hibernate-timer` plugin. With **Auto-cleanup** on, the plugin takes over everything after the push: it checks the session's PR with `gh` every 5 minutes, runs `gh pr update-branch` when the PR is `BEHIND`, does the local cleanup above once the PR is merged (a worktree session parks on `origin/main` instead of switching to `main`), and puts "(✔️)" in front of the session title. **Auto-hibernate** does the same and also sets the hibernate timer to 60 minutes once no session is working; any new turn in any session cancels it. With either switch on, Claude does not clean up after the merge and does not call `hibernate_timer` itself. A red check still wakes the session through Auto-fix: fix it and push, and the plugin takes over again when the turn ends.

### 4. Completing a user story
When a user story is finished (builds, implemented, docs updated), write its **client test checklist** into the vault's `Playtest.md`, under a heading with the issue number and title, as Obsidian tasks (`- [ ] …`): concrete steps the user must verify in `runClient` (what to place/click/open, expected result, edge cases to try, multiplayer/server aspects if relevant). Post the same list in chat. The user ticks the items off before a release.

### 5. Subagents
If a skill's instructions or the user's direct message call for a subagent (e.g. the two review agents of `/gilfort:code-review`), spawn it. Both count as the user's explicit request; never replace it with an inline substitute, whatever the size of the change.

## Agent skills

### Issue tracker

Issues live in GitHub Issues (`gilfort/CivMod`, via `gh`), with CivMod's story conventions. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default labels (`needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, `wontfix`). See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: the Obsidian vault is the source of truth and holds all decisions; `CONTEXT.md` at the repo root is a code-facing glossary only; no ADRs. See `docs/agents/domain.md`.

## graphify

This project has a knowledge graph at graphify-out/ with god nodes, community structure, and cross-file relationships.

Rules:
- When graphify-out/graph.json exists, run `graphify query "<question>"` before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. Read raw files only for lines the graph or an earlier read already located. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).
- `graphify-out/` is gitignored and never committed. New worktrees get `graph.json` through `.worktreeinclude`; the git hooks rebuild it after commits and merges.
