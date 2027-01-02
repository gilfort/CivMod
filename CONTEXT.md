# CivMod

Code-facing glossary: maps the domain terms of the design vault to their names in code. Behaviour and decisions live in the vault, not here.

## Jobs

**Job**:
A kind of work a settler can hold in its job list, e.g. Lumberjack. Code: `Job` (addon API, `com.gilfort.civmod.api`), registered in the `civmod:job` registry (`CivModApi.JOB_REGISTRY`, CivMod's own Jobs in `ModJobs`) by namespaced id (`civmod:lumberjack`); per-job datapack overrides in `JobBalancing` (`civmod_jobs/<job>.json`).
_Avoid_: Profession, occupation

**Job Category**:
The behaviour template a Job is built on (Resource Collection, Producing, Mission, Guard, Logistics, Service); it owns the work loop, the Job only fills in its specifics through its profile. Code: `JobCategory` (fixed enum, addon API), work loop `CategoryLoop`; the JobBlock window's tabs follow it (`JobBlockTabs`).
_Avoid_: Role, meta type, archetype

**Addon API**:
The public package `com.gilfort.civmod.api` (all `@ApiStatus.Experimental` until the first release) that addons compile against and CivMod uses for its own Jobs: Job definition and registration (`Job`, `CivModApi.jobs`), category profiles, the JobBlock factory (`CivModApi.jobBlock`, `CivModApi.jobBlockItem`) and the built-in Jobs (`CivModJobs`). Category loops stay internal. Guide: `docs/api/getting-started.md`; example: `example-addon/` (mod id `civmod_example`).
_Avoid_: Plugin API, SDK

**Profile**:
The specifics a Job fills into its category's work loop; must belong to the Job's category. Code: `CategoryProfile`, read with `Job.profile(Class)`; `MissionProfile` (public, neutral hooks for success / death chances, `MissionProfile.NEUTRAL` when a Mission Job declares none), `ProducingProfile` (public, required for a Producing Job: recipe types, station tag per recipe type, input / output `ItemFilter`s, checkmark limit, work time per recipe, "execute recipe" hook; guide `docs/api/producing.md`), `ResourceCollectionProfile` (public; CivMod's Lumberjack, Miner, Fisherman, Veggy Farmer, Animal Farmer and Beekeeper implement it, the Gatherer and Plantation Farmer use the builder below, job-specific options such as the Lumberjack's leaves stay in their Job: the internal `SecondaryToolProfile` gives the Lumberjack its shears), `ServiceProfile` (public: the Job's Service acts; guide `docs/api/service.md`), `SimpleCollectionProfile` (public builder: block tag, optional tool tag (without one bare-handed), radius rule, minimum count, productivity curve; ripe plants only (`PlantStates`); output = drops of the found blocks weighted by count; guide `docs/api/resource-collection.md`); a farming Job's **farm curve** (`FarmCurve`, `Job.farmCurve()`, `Job.productivity(scan, jobBlockLevel)`) speeds it up with the farm size, capped per JobBlock level.
_Avoid_: Job type, behaviour

**XP**:
A settler's vanilla-style experience, independent of EXP (skill progress per Job): collected per action from the Job's source (the profile's default, `XpGain`: `ResourceCollectionProfile.Produced.xp`, `ProducingProfile.xp`; or the `xp` list of `civmod_jobs/<job>.json`, `XpEntry`, `JobBalancing.xp`, which replaces it) or on a successful Mission (`Mission.xp`), expected instead of rolled in catch-up. New XP repairs Mending tools on the belt, then a shield in the offhand slot (`SettlerTools.mend`), the rest goes into the settler's counter (`SettlerXp`, saved with the settler; a mission's XP goes straight there and repairs nothing). Every whole **XP item** the counter then holds leaves it (`SettlerXp.takeItems`) into the buffer of the job that earned the XP, in catch-up into the drop-off; only the remainder below one item stays, lost with the settler. Stored XP never repairs. Code: `SettlerWork.collectXp`, `SettlerWork.storeXp`, and `SettlerWork.earnXp`, the one entry point for every source (`SettlerExp.earnXp`: Mending, counter, items).
_Avoid_: EXP for this (EXP is per Job), Settler EXP, orbs, levels

**XP item**:
An item of the tag `civmod:xp_items` (`XpItems.TAG`) that carries XP points: the **Experience Nugget** (`ModItems.EXPERIENCE_NUGGET`, 20 points) in the base mod, a placeholder texture. The folder `civmod_xp_items` (`rules.json`, `XpItemRules`; files of all packs merge) names the item settlers hand in (`xp_item`; an item that does not exist, is not in the tag or has no points falls back to the Nugget, `XpItems.handIn`) and the points one item carries (`points`; an item of the tag without a value counts for nothing). A right click on any item of the tag gives the player its points at once, without orbs (`XpItemUse`). The Enchanter pays for a book with XP items (`XpPayment`: biggest first, what an item carries above the price is lost).
_Avoid_: XP orb, experience bottle, XP stone

**Kill XP**:
The XP a Guard, Knight or Archer earns when its own hit, arrow, Thorns or Fire Aspect burn kills a mob: the mob's vanilla reward (`Mob.getExperienceReward`), or the value a pack sets per mob type in the folder `civmod_kill_xp` (`rules.json`, `KillXpRules`); a mob that vanilla pays nothing for is worth nothing. It goes through `SettlerWork.earnXp` like every XP, so Mending weapons on the belt are repaired first and armor never. There are no kills in catch-up. Code: `GuardKills.killXp`, `GuardKills.onDeath`.
_Avoid_: Guard XP, kill EXP (that is the Guard's job EXP per kill, `GuardCombat.killExp`)

**Settler Shell**:
The part of a settler's behaviour shared by every Job Category (acting on the Schedule, walking, food, sleep, job priorities, EXP, needs, catch-up, the social life, thought bubbles, the work speed). Code: `SettlerWork`. Its parts: meals and rest in `SettlerMeals` and `SettlerRest`, which answer with Body steps; needs in `SettlerNeeds`; the Tavern booking in `SettlerTavern`; the social life in `SettlerSocial`; thought bubbles in `SettlerThoughts`; the bonuses to the work speed in `SettlerWork.speedFactor`. It hands control to the `CategoryLoop` of the active Job's category (`ResourceCollectionLoop`, `ProducingLoop`, `MissionLoop`, `ClerkLoop`, `DeliverymanLoop`, `PriestLoop`, `ServiceLoop`). Shared parts the loops use: the job's Workplace, delivery and EXP in the shell, the Work rules, tools in `SettlerTools`, `Fatigue`.

**EXP**:
Skill progress of a settler in one Job; fills the JobSkill Level. Separate from XP.
_Avoid_: XP, experience

**Improvement**:
Something a settler learns for one Job in tiers, e.g. Quick Work. Defined by `data/<namespace>/civmod_improvements/<name>.json` or registered by an add-on (`api.JobImprovement`; a file of the same id replaces it), merged into one map (`Improvement`, loaded by `Improvements`: value per tier, cost and skill minimum per tier, the Job categories and Jobs it is for). What a settler has is its `SettlerImprovements` (tier and progress per improvement, one chosen research, per Job). `Improvements.share` is what an effect asks: it counts only while the settler holds that job at that JobBlock.
_Avoid_: Perk, upgrade (that is the JobBlock Upgrade)

**Skin pool**:
The skins settlers can wear, one datapack file each (`civmod_skins/<name>.json`, `SkinEntry`): skin type, gender, beard, elder, race. Code: `SettlerSkins` (the pool, and the base skin shown for an id without an entry), `SkinDraw` (who draws what on arrival, birth and growing up). A settler saves the id (`Settler.getSkin`) and syncs the one to show (`Settler.shownSkin`).
_Avoid_: player skin, variant (as the name of a pool entry)

**Shown job**:
The Job a settler worked last and still holds as its own, whose clothing it wears (`Settler.shownJob`, marked by `Settler.showJob`). How each Job looks is the client asset `JobLook` (`civmod_job_looks/<job id>.json`): the profession, hat and tint; an overlay texture found by the Job id (`JobLook.overlayTexture`) tells it apart from Jobs of the same profession.

**Research**:
The EXP of a Job going into the chosen Improvement instead of the skill. The EXP of work passes `Talent.gainExp`, which offers it to `Research.absorb` first; the EXP of a studied item passes `Talent.gainStudyExp`, which does not. On top a study action pays the **Study share** (`StudyShare`): 50 % of the material EXP (75 % at level 100) into one Improvement, chosen ones at random, else a drawn one kept for one tier. **Joint research**: +20 % while another loaded settler of the settlement researches the same tier for that Job.

**Study material**:
What a Researcher studies, one item every 20 s: an item with its Researcher EXP, the chance to keep it at skill 1 and 100, and its place in the order. One file each in `data/<namespace>/civmod_study_materials/` (`StudyMaterial`, loaded by `StudyMaterials`). Only an item without changed components counts. A desk keeps `stock` of each, and each can be switched off there. Code: `ResearcherLoop`, `ResearcherStudy`, `ResearcherSupply`, `StudyMaterialSwitch`.
_Avoid_: Research item, fuel

**Surprise**:
A Researcher's rare find: after a studied item (1 % unless the study material says otherwise), 500 EXP without bonuses into one open improvement of one of its jobs that the settler did not choose. Code: `StudyShare.surprise`.
_Avoid_: Lucky research, critical study

**Book of Knowledge**:
The item a settler writes its Improvement tiers into (all Jobs, `Knowledge`) and another reads. Writing and reading are a `BookTask`, worked on at the JobBlock of the first Job (`SettlerBookStudy`). Every tier gained is added to the written books the settler carries.
_Avoid_: Research book, skill book

**Lesson**:
What a settler was taught of an Improvement and does not have yet (`SettlerImprovements.Lesson`, rules in `Learning`): one tier at once, higher ones with the EXP of the Job alongside skill or Research. It waits for the tier's skill level. The one tier at once comes once per improvement and settler, ever. Books and apprenticeship teach through `Learning.teach`.
_Avoid_: Waiting knowledge (in code; the window may say it)

**Apprentice**:
A settler on an apprentice place of a JobBlock of level 4 or higher (`settlement.Apprentice`, `SettlerJob.apprentice`). It holds the Job but does not work it; it gets a share of its Master's EXP and is taught the Master's tiers (`job.Apprenticeship`). It leaves the place once no worker of the Job there can teach it more.
_Avoid_: Trainee, student (that is school)

**Master**:
Of the workers of the Job at the apprentice's JobBlock who can still teach it something, the one with the highest skill (`Apprentices.master`). Two apprentices of one block may have different masters.
_Avoid_: Mentor, teacher (that is the Teacher)

**Job step**:
What a category loop tells the Settler Shell its job wants next: walk to a target (and work there), deliver, wait, blocked (a status or a Blocking reason), skip, pause / hold the decision, worked this tick, done. Only the shell changes the settler's activity, walking target and active job, and it applies the status a step carries after the loop returned; a status outside a step goes through the job's Workplace (`SettlerWork.setStatus` passes it on). Besides returning a step and using the shared parts of the shell (EXP, delivery, tools), a loop makes three calls that reach beyond a step: `hold` (a display copy of a tool or an item in the settler's hand: `ResourceCollectionLoop`, `ProducingLoop`), `setStatus` (the status of its own job: `MissionLoop`, `ProducingLoop`) and `setAway` (`MissionLoop`, when the settler leaves for or returns from a Mission, and `NetherTrips`, when a Netherminer steps through its portal or comes back). Code: `JobStep`, applied in `SettlerWork.apply`.
_Avoid_: Loops calling the shell to steer it beyond those calls (set the active job, start a walk, end a step)

**Body step**:
What the meal or rest module tells the Settler Shell a meal or rest intent wants next: stay, stop, eat from the pockets, work, done, walk to a target for an activity. Only the shell walks or teleports the settler and sets its activity. Code: `BodyStep`, applied in `SettlerWork.go`.
_Avoid_: Meal or rest code starting walks or setting the activity

**Need tier**:
Lv 1–20 / 21–40 / 41–60 / 61–80 / 81+. A settler's tier follows the highest capped target level of its current jobs; an unmet tier gives one grace day, then the settler works at the top of the lower tier in every job, and it climbs back at once when the needs are met. Code: `NeedState` (rules), `SettlerNeeds` (per settler); a new need is a `Need` listed in `Needs.ALL`.
_Avoid_: Reading `SettlerSkills.effectiveLevel` for the level a settler works at (`SettlerWork.effectiveLevel` includes the need limit)

**Entertainment**:
A value from 0 to 10 per settler, starting at 0 and losing 1 point per in-game day (the decay is taken at the first need check of a day, so live play and catch-up take it the same way). It is a need of tier 2 (at least 5) and tier 3 (at least 8) and it speeds up work by 2 % per point at every tier, added to the Priest blessing's share (full Entertainment and a blessing: 1.4). Numbers come from `civmod_entertainment/rules.json`. A talk with a player gives 0.5 once per day and settler (`Entertainment.talkedToPlayer`, the day in `playerTalkDay`). A conversation gives 0.5 (`Entertainment.talked`), and its marks (day count, cooldown tick, the day's points for the Needs tooltip) are one nested record `Entertainment.Talk`. Code: `Entertainment` (saved with the settler), `EntertainmentRules` (plain rules and datapack values), one `Need` per tier in `Needs.ALL`, `SettlerWork.speedFactor` (the one place where speed bonuses add up).
_Avoid_: Multiplying the blessing factor with the Entertainment bonus; reading `blessingFactor` for a work speed

**Clothing**:
What a settler wears in the four armour slots of its inventory (head, chest, legs, feet). A piece has a rank by its item tag: 1 `civmod:simple_clothing` (cloth set `SIMPLE`), 2 `civmod:better_clothing` (`MEDIUM`), 3 `civmod:highest_clothing` (`HIGH`), 0 for anything else; tier 2 needs rank 1, tiers 3 and 4 rank 2, tier 5 rank 3, and a higher rank satisfies a lower tier. A piece below 20 % durability is worn out: it still counts, but the settler wants a replacement of the same or a higher rank. Wear is one step per day, taken at the first need check of a day for the days since the last one (2 % per day, 5 % on a day of a mission trip, configs); a piece that reaches 0 is gone. Code: `ClothingRules` (plain rules: ranks, slots, worn out, replacement), `SettlerClothing` (what a settler wears, `wants(tier)`, putting on, wear; saved with the settler), `ClothingNeed` (one `Need` per tier in `Needs.ALL`).
_Avoid_: Reading the armour slots of the inventory without `SettlerClothing`; checking a clothing tag directly (`ClothingRules.rank` knows the ranks)

**Gear tier**:
The tier 0 to 4 of a tool, a weapon or a piece of armor, one rule in `ToolTiers.tier`: (1) the item tag `civmod:gear_tier/0` to `/4`, (2) for a tool the `#incorrect_for_*_tool` tag of its tool component, (3) the repair material of its `repairable` component in the **Material tier** tags, (4) otherwise tier 1. Ships tagged: vanilla swords, axes, spears and armor (wood / gold / leather 0, stone / copper / chain 1, iron 2, diamond 3, netherite 4). The tool staircase (`ToolStaircase`) judges tools, a Guard's weapon (`GuardWeapons`) and a Guard's armor (`GuardArmor`) with it.
_Avoid_: Reading the mining level of a tool component for a tier (`ToolTiers.tier` knows all steps)

**Efficiency**:
The vanilla enchantment on the tool of a Resource Collection Job: +20 % work speed per level on top of the tool's gear tier, and the higher level goes first among tools of one tier when one is fetched. Guard weapons ignore it. Code: `ToolEfficiency`, `ToolStaircase.Rule.Efficiency`.

**Material tier**:
The item tags `civmod:material_tier/0` to `/4` that sort repair materials (a pack puts `#c:ingots/steel` into `/3`): an item whose `repairable` component lists a material of a tier, and no item tag or mining level that says otherwise, has that tier. The highest tier wins when an item lists materials of several.

**Luxury**:
A settler's score from 0 to 10, a need from tier 3 on (3 / 6 / 10 for tiers 3 / 4 / 5), Guards included. It has two parts, each at most 6. The **home** is what stands in a box of 7 by 7 blocks around the foot of the settler's own bed, from one block below to two above: carpet (tag `civmod:luxury_carpet`), light (`civmod:luxury_light`, a candle only while lit), picture (a painting or a filled item frame) and flower (`civmod:luxury_flower`) give 1 point each, once per kind, and at most one other bed in the box gives 2. It is looked at once a day at wake-up (`HomeSurvey`), also in catch-up, and keeps its last value while the box is not loaded. The **possessions** part comes from the three **luxury slots** of the settler (`Settler.LUXURY_START`) and counts at once: a `LuxuryGroup` (by default good food, book, ornament; item tags `civmod:luxury_*`) gives its points once. A slot takes one item of the tag `civmod:luxury_goods`. An item of a group that runs out carries its `LuxuryLife` (data component) and loses days only in a slot (`LuxuryPossessions.age`). Numbers come from `civmod_luxury/rules.json`. Code: `Luxury` (saved with the settler), `LuxuryRules`, `HomePart`, one `LuxuryNeed` per tier in `Needs.ALL`.
_Avoid_: Searching the home in a need check (the check reads the stored parts)

**Outfit**:
What counts as a settler's clothing in its four armour slots: cloth (`ClothOutfit`) for most settlers, armor (`GuardArmor`) while it holds a Guard job. Both rank a piece, ask a minimum rank per need tier and are ordered the same way through `ClothingOrders`; armor ranks tier + 1, asks the tier of the staircase band of the need tier (T1 from tier 2 on, enchanted from tier 4) and does not wear in step 1.
_Avoid_: Asking `ClothingRules` for what a Guard wears (ask `SettlerClothing.outfit()`)

**Meeting check**:
A settler's look for company in its staggered 5 second decision step: other settlers of its settlement and players within 6 blocks, nearest first, one roll each (20 % conversation, 30 % greeting, 50 % nothing; a player never takes part in a conversation). It runs only live, only for a settler that can be interrupted (awake and visible; not away on a Mission or walking out to one, leading Villagers, serving a customer at a Clerk or Tavern Host counter, treating a patient or waiting at an Infirmary, eating, playing as a Bard, or Threatened) and only with the server config `socialLife` on. A settler already in a conversation is not interruptible. A seated Tavern guest is interruptible. A Threatened settler is not greeted either. Numbers come from `civmod_social/rules.json`. Code: `SettlerSocial.meet` (called in `SettlerWork.decideStep` before `Schedule.next`), `SocialRules` (roll bands, cooldown, radius, `Situation`/`interruptible`), `SettlerWork.interruptible` (the Bard counts as playing while its job status is `PLAYING`: a round stop or the stage act). The first greeting or conversation ends the check for that step.
_Avoid_: Running the check in catch-up; a second place that decides who can be interrupted

**Greeting**:
The 30 % share of the meeting check: a head turn towards the other (about 1.5 seconds) and the greeting gesture (`GreetGesture`, 2.2 seconds); the settler keeps walking or working. It needs line of sight and works at the full 6 blocks. The same pair (settler and settler, or settler and player) greets again after 1200 ticks at the earliest; the cooldown is written on both settlers and not saved. A greeting gives no points. Code: `SettlerSocial` (`greet`, `tickLook`, the pair map), `SettlerWork.socialTick`.
_Avoid_: Saving the pair cooldown; giving Entertainment for a greeting

**Threatened**:
A settler a threat has: a civilian whose flight holds it (`SettlerFlight.holdsSettler`), or a Guard that fights, retreats, recovers or answers a help call (`GuardLoop.threatened`). It takes no part in the Meeting check, and a running Conversation ends when a mob picks or hurts a side or a help call reaches it (`SettlerWork.breakOffTalk`). Code: `SettlerWork.threatened`.
_Avoid_: a scan for enemies to decide it

**Conversation**:
The 20 % share of the meeting check, between two settlers (never a player): both stop, the one whose roll succeeded walks up to 1.5 blocks from the other (2.5 once its path is over), they talk for 120 ticks with arm swings in turn and a speech bubble above both (`ThoughtBubble.CONVERSATION`, three dots in the sprite and no item icon, an activity bubble without the red mark, sent again every 60 ticks), then each gets 0.5 Entertainment and both take up their previous step again. The work time is lost. A walk that has not arrived after 100 ticks is dropped without points and without cooldown; so is a conversation whose partner falls asleep, leaves or is removed, or in which one side becomes Threatened. A settler talks again after 2000 ticks and at most twice per day (the 06:00 day of `DayClock`), the partner's cooldown and limit count too. The conversation is reserved on both settlers at the start (`Schedule.Activity.TALK`, `SettlerSocial.Conversation`); the roller drives it every tick, the partner stands and faces it. A seated Tavern guest keeps its seat and activity, can be the partner and never starts one. A Bard on its walk is an ordinary settler; a playing Bard takes no part. None starts while a Guard that stands at a stop (`SettlerWork.standsAtGuardStop`) is within the meeting radius of either side, the Guard itself included (`SettlerSocial.guardNear`, from the one lookup of the meeting check, twice the radius wide); greetings and a running Conversation go on. Nothing is simulated in catch-up or saved. Numbers come from `civmod_social/rules.json`. Code: `SettlerSocial` (`begin`, `tick`, `finish`, `breakOff`), `SettlerWork` (`interruptForTalk`, `resumeAfterTalk`, the decision hold in `decideStep`), `SocialRules` (`mayConverse`), `Entertainment.Talk`.
_Avoid_: `stop()` to end a conversation (the held item would not come back); a second activity value for the standing partner; saving the reservation

**Tavern**:
A Pantry whose Tavern Host is on shift (until 20:00), in the evening from 17:30. Every 17 server ticks it counts the settlers within 12 blocks (a Bard on its way to its Stage or playing there, see **Bard**, is not counted) and pays each of them who was not paid that day 2 points (times 1.5 with both conditions) if 4 are present or a jukebox with a disc stands within 8 blocks. Code: `Tavern` (count, jukebox check, the condition a drink needs, catch-up), `TavernSeats` (finds seats), `SettlerTavern` (a settler's booking, walk and sitting), `SettlerDrinks` (a seated guest's trips to the counter and its sips), the intent `GO_TO_TAVERN` of `Schedule`.
_Avoid_: Paying outside `Tavern`; a second place that decides who sits where

**Seat**:
A vanilla Cushion or another entity of `civmod:seat_entities`, or a block of `civmod:seat_blocks`, within 12 blocks of a Pantry (Tavern evening, visitors) or 8 of a Teacher's Desk (**School**). A settler books one seat for an evening in its `SettlerTavern`, a child one for the school day in its `SettlerSchool` (nothing saved), sits on it in the sitting pose and never rides it; a seat is taken while another settler has booked it or an entity rides it.
_Avoid_: Saving seat reservations; letting settlers ride the seat entity

**Clerk upgrade**:
An item used on a Clerk JobBlock that unlocks part of its storage terminal: once per block, used up, kept by the block item. The Crafting Upgrade and the Recipe Upgrade. Code: `ClerkUpgrade`, `ClerkUpgrades`, component `civmod:clerk_upgrades`.
_Avoid_: Ledger (it adds stock rules and is counted up to 3); JobBlock Upgrade (raises the level)

**Recipe tab**:
The "Recipes" tab of a Clerk's settler window, with the Recipe Upgrade: every producing JobBlock of the settlement. Choosing one opens its Patterns tabs only, which stay open while the player is at the Clerk and the Clerk is on shift. Code: `RecipeTerminal`, `RemotePatterns`, `RecipeTabView`.
_Avoid_: terminal (that is the Storage tab).

**Crafting grid**:
The 3 x 3 grid of a Clerk JobBlock with the Crafting Upgrade, shown in the Storage tab. Its items stay in the block, drop when it breaks and are not stock. After a craft the Clerk's storage refills the used slots. Code: `CraftingGrid`, `TerminalCrafting`, `CraftingFill`.
_Avoid_: Counting the grid as storage

**Till**:
The one slot behind a Pantry's storage that holds the emeralds visitors pay, one payment per evening on which they ate or drank (`InnRules.eveningPrice`, saved as `Visit.paidDay`). Players and hoppers take from it, nothing is put in, and it is no stock: `JobBlockEntity.itemHandler(null)` shows the storage only. Code: `JobBlockEntity` (`tillSlot`, `payIntoTill`), `TillSlot`, `VisitorDay`.
_Avoid_: Counting the till as storage or Clerk stock

**Drink**:
An item of the tag `civmod:tavern_drinks` (beer by default) that a Pantry holds next to its food. A seated Tavern guest fetches one at the counter (the queue and service time of a meal, the Tavern Host gains EXP), carries it to its seat and sips it in 3 to 5 sips; a finished drink gives `drink_points` while the Tavern condition holds. A drink is never food (`SettlerFood.isEdible`). Code: `TavernDrinks` (the tag), `SettlerDrinks` (one guest's trip, sips and catch-up), `Entertainment.DrinkMarks` (the drinks taken and their points per day, saved).
_Avoid_: Counting a drink as food; a tick or a scan per guest for the sips

**Food variety**:
The tier 2 need of at least 3 distinct food items in the window: the last days (config, today included), but always at least the last 6 items eaten. Short of it, a settler at a food point prefers a food outside the window. Code: `FoodVariety` (the rule and the bounded list of meals, saved in `SettlerFood`), recorded by `SettlerMeals` with the simulated day in catch-up.

**Hearth**:
A block of the tag `civmod:hearth` inside a settlement's border, a block with a `lit` state only while lit. The settlement keeps them, saved and updated on block changes; one scan of the loaded border chunks follows a border change, none is periodic. Code: `Hearths`, `Settlement.hearths`.
_Avoid_: Area scans for fire; reading `Settlement.hearths` directly (`Hearths.of` keeps it up to date)

**Camp**:
Where settlers sleep without a real bed near a hearth: a ring of straw beds around the hearth nearest to their JobBlock, feet to the fire, then the bare ground around it. The first settler going to bed in a settlement without a hearth places a campfire. A settler with a bed too far from any hearth keeps the bed but sleeps here; `SettlerRest.sleepsInOwnBed` tells the two apart. Code: `SettlerRest`, `SettlerBeds.reserveCampSpot`.
_Avoid_: "Assigned bed" as "sleeps in a real bed" (`Settlement.bedOf` also holds a far bed)

**Homeless / bedless**:
Homeless: no settlement (`Settler.isHomeless`); needs are not checked. Bedless: in a settlement without a real bed; sleeps at the camp and takes every check.
_Avoid_: "Homeless" for a settler without a bed

**Couple**:
A man and a woman of one settlement whose own beds stand side by side: long sides touching, heads in the same direction. A settler is in at most one. A standing couple is kept before new ones form; where several could form at once, chance decides; a new one needs both settlers loaded and with a gender (an origin). Saved with the settlement, worked out again when a bed gets or loses its owner and at 06:00, and checked against the blocks when read. A **Child** is never part of one, and relatives never pair. Code: `Couple`, `Couples` (`update`, `partnerOf`), `Settlement.couples()`.
_Avoid_: Marriage; a per-tick scan for neighbouring beds; reading `Settlement.couples()` for the partner (`Couples.partnerOf` checks the blocks)

**Child**:
A settler born to a **Couple** that has not grown up: it takes part in the needs only (see **Participation**) and has a childhood of counted mornings (default 7). A morning counts when the child is a loaded member of a settlement at 06:00, never in catch-up and once per day; a settlement's births are rolled once per day too (`SettlementData.claimBirthDay`). A parent with a growing child has no further one; a dead child does not hold its parents back. It needs food and a hearth only, when not in class keeps within 5 blocks of its bed by day, never forages and cannot be dressed. It is drawn in vanilla's baby proportions with its own skin, and its hitbox is `Settler.CHILD_SCALE` of an adult's (**Child model**: `SettlerModel` with vanilla's baby transform, which `SettlerRenderer` puts in for a child). Code: `Settler.isChild` (synced), `Children` (`morning`: ageing, couples, births; `makeChild`), `ChildRules` (`civmod_children/rules.json`: `birth_chance`, `childhood_days` and the school numbers), server config `births`.
_Avoid_: Baby, vanilla's baby flag (`isBaby`)

**Birth record**:
Who a child's parents are and how many mornings of childhood are left, kept for every settler ever born, also after it grew up, so parents, siblings (also half) and relatives can be answered while they are unloaded. Code: `SettlementData.births()` (`Births`: `of`, `isChild`, `childrenOf`, `hasGrowingChild`, `died`, `revived`; the entry is `Birth`).

**Dues**:
What came to a settler while it was not loaded, saved with the dimension by its UUID: diary entries (a parent's death, for a **Child**) and, for a **Teacher**, school days it has not been paid for. A loaded settler takes its own in its membership check (every 10 seconds); a dead or dismissed one is owed nothing. Code: `SettlementData.dues()` (`Dues`), `SettlerDues.collect`.
_Avoid_: Writing to an unloaded settler's save; a per-tick look for dues

**School**:
What a **Child** does in the **School hours** when its settlement has a **Teacher**: it books a seat within 8 blocks of the Teacher's Desk (booked until school ends; the Tavern and visitors skip it), sits there and counts the time in which the Teacher is at the desk. Code: `SettlerSchool` (booking, counting, judging), `SchoolRecord` (saved), `SettlerWork.endSchoolDay`.
_Avoid_: Saving the seat; counting per tick; school in catch-up

**School hours**:
When **School** is held, in whole hours: 08:00 to 15:00, from `school_start` and `school_end` of `civmod_children/rules.json`. Outside them a child has no seat and the **Teacher** works its next Job. Code: `ChildRules.SchoolHours` (`includes`, `ticks`).
_Avoid_: Work day, time window (that is a Job's)

**School day**:
One day of **School**, judged once at the end of the child's work day. It counts when the child sat in class with the Teacher for at least half of the **School hours** and misses nothing (food, hearth). What a counted day gives happens in `SettlerSchool.counted`; the lesson (`SchoolRecord.Lesson`) names the Teacher, its level and the desk.

**Teacher**:
A Service Base Job without parent (`civmod:teacher`) on the **Teacher's Desk** (`ModBlocks.TEACHERS_DESK`, one Teacher per desk at every level), with its own loop (`TeacherLoop`): it stands at the desk for the **School hours**. It teaches at most `seats_per_teacher` children (8), the oldest (fewest mornings left) first, and earns `teacher_exp` (40) times the desk level once per day with at least one counted **School day** (`civmod_children/rules.json`).
_Avoid_: Teacher as a Producing or per-act Job; a profile or `civmod_jobs` base EXP for it

**Blackboard**:
A decoration block that hangs on a wall (`BlackboardBlock`); no JobBlock, nothing reads it.

**Lineage**:
What a settler born in a settlement has from its birth, kept in its origin: the settlement's and the parents' names as they were then, the generation (1 for a settler from outside, a child one above the higher of its parents), the natural disposition and the inherited talent. Code: `SettlerOrigin.lineage()` and `generation()`, the record `Lineage`; decided at the birth by `Inheritance` (`Origins.assignBorn`).
_Avoid_: Reading parents' names from the **Birth record** (it holds UUIDs); family tree

**Natural disposition**:
A number from 1 to 5 a born settler is given at birth, better the higher its parents' need tiers. Code: `Lineage.disposition()`; a settler from outside has none.
_Avoid_: Talent, aptitude

**Education level**:
A number from 0 to 5 every settler has, kept for good and saved with its past. A recruit (hired visitor, pilgrim, converted Villager) arrives with 0 to 2, starting settlers and spawn eggs with 0, and a counted **School day** may raise a child's by 1 (chance from the Teacher's level and the child's **Natural disposition**; a child without one counts as 1). Each level adds 10 % skill EXP, on top of the **Talent**. Code: `Education` (`schoolDay`, `arrive`), `SettlerPast.education`, the bonus in `Talent.gainExp`; the numbers of the roll are `ChildRules.SchoolRoll` (`civmod_children/rules.json`: `education_percent_per_point`, `education_min_percent`).
_Avoid_: School level, intelligence; adding the bonus outside `Talent.gainExp`

**Corpse**:
What a settlement member leaves when it dies of damage or `/kill`: an entity of its own (`civmod:corpse`, no `Settler`) that lies on its back, keeps the gear and cannot be harmed or moved. A homeless settler, a visitor, a void death and a mission death leave none. A player aiming at it reads its name and the days left (its custom name, written by the server only when the number changes). It ends by **Settler revival**, when its **Revival window** is over, or when an **Undertaker** picks it up: the entity is removed then and the dead settler is carried (`CorpseCarry.pickUp`), until it is revived, buried or put down as a corpse again. Code: `Corpse`, `SettlerDeath.afterDeath`, `CorpseSpot` (where it lies).
_Avoid_: Body; grave for a corpse (a grave is a **Gravestone** that holds the dead settler)

**Fallen settler**:
What a **Corpse** keeps of its dead settler: the settler as saved right after the release (`savedSettler`; saved alive with `ThreatRules.REVIVED_HEALTH`, without effects, fire or catch-up time), its settlement, its old jobs in priority order with their library limits, its bed, the day of death, what the body shows and the cause of death (the vanilla death message of the killing damage; empty for a corpse made before it was kept). It is what a **Settler revival** reads (spec #393; the settlement revival of **Center grace** is another thing), and what an Undertaker carries (saved with it as `CarriedDead`) and a **Gravestone** holds, there without its gear (`withoutGear`). Code: `FallenSettler`, `FallenSettler.OldJob`, built in `SettlerDeath`.
_Avoid_: Snapshot, dead settler data

**Revival window**:
How long a **Corpse** lies before it ends: `window_days` (7, datapack `civmod_corpse/rules.json`, `CorpseRules`) whole days after the day of death, so it ends on the morning of death day + 8 (the count of the **Center grace**); the days left read 8 on the day of death and 1 on the last day. The corpse compares the day every `Corpse.EXPIRY_CHECK_TICKS` and, when over, drops its gear, tells the players who heard of the death and goes; a corpse in an unloaded chunk ends soon after the chunk loads. The same window runs for a carried settler (the Undertaker checks it at its decisions) and for a **Gravestone**: the morning it ends, `Graves.endMemorials` removes the row from the **Record of the dead**, sends one line and turns the stone into a memorial. Code: `CorpseWindow` (`endDay`, `daysLeft`, `isOver`), `Corpse.tick`, `Graves.daysLeft`.
_Avoid_: Timer, despawn

**Settler revival**:
A player brings the settler of a **Corpse** or of a **Gravestone** back with a right click with an item of the tag `civmod:revival_items` (the Totem of Undying; used up unless the player is in creative mode). An **Undertaker** does the same for the dead settler it carries to its **Mortuary** and for the graves of its settlement; it takes the Totem from the Mortuary storage and keeps it by its keep chance. The settler is loaded from its **Fallen settler** data, stands where the corpse lay (beside the Mortuary, or where the stone stood) with 1 health, becomes a member again even in a full settlement (homeless when its settlement is gone), takes back the old jobs and the bed that are still free and writes a near-death entry into its diary that names who brought it back. A settler from a grave has no gear. Not the revival of a settlement: that is **Center grace** (`Outcome.REVIVED`), so in prose and code say "settler revival" and "settlement revival". Code: `SettlerRevival.revive` (player, corpse), `SettlerRevival.reviveCarried` (Undertaker and grave, which takes no item), `Corpse.interact`, `Graves.revive`, `Diary.nearDeath`, `SettlerBeds.reclaim`.
_Avoid_: Resurrection, respawn, "revived" alone; "revived settlement" for a settler

**Sitting**:
A settler state shown by pose: vanilla `Pose.SITTING` (synced like `Pose.SLEEPING`), drawn as the vanilla passenger pose lowered to the seat, hitbox about 1.3 blocks high (eye height, name tag and thought bubble follow), not pushable; the body keeps its facing, the head looks around, a held tool stays in the hand. A settler sits exactly while its job step is a work break (`JobStep.Pause` with `JobStatus.PAUSING`), on the ground at its own position, if it is on the ground and out of fluids when the break starts (decided once; neither the pose nor the decision is saved, the next decision after loading sets it again); any other step, a job step ended outside a decision (job removed, JobBlock broken) and damage stand it up. No seat entity. Code: `Settler.sitDown(seat, facing)` / `Settler.standUp()` (internal hook for later Tavern seats), decided in `SettlerWork.endDecision`, drawn by `SettlerRenderer`.
_Avoid_: Seat entity, riding; a timer or cancel list of its own for the sitting

**Schedule (intent)**:
The settler's daily rules (sleep and wake, skipped night, morning plan, hunger, evening delivery and meal, rest, bed in the going-to-bed window 20:00–20:30, homeless, foraging) as one pure decision: a snapshot of plain values (time, day, food level, provisions, food point food, a Pantry to wait at, homeless, sleeping, foraging day, night skipped, current activity, per-day marks, the settler's day times) goes in, an intent comes out (sleep, wake, eat from pockets, fetch food with a purpose, wait for food, forage, end foraging, deliver, go to bed, rest, work a job, idle; complaining is a flag). The day times are the settler's Daily offsets inside the Schedule windows (`Schedule.dayTimes`, `Schedule.DayTimes`, `SettlerWork.dayTimes`): it wakes 06:00–06:30 (awake earlier, it idles until then; a Clerk or Tavern Host wakes early, 05:30–06:00), work ends 17:30–18:00 (the Settler Shell replaces it: a Clerk's or Tavern Host's at 18:30, the end of its shift; a settler back from a Mission ends its work day on its return), it goes to bed 20:00–20:30. An early riser's day begins at its waking time before 06:00: from then on the clock counts as its next day with a negative day time (`Schedule.moment`). Hungry with nothing to eat in the morning, a settler waits at the nearest Pantry's queue for 2 hours (`Schedule.FOOD_WAIT_TICKS`; the morning stays open, so food that arrives is fetched as usual; a Tavern Host waits at its own counter, at work) and only then forages; without a Pantry it forages right away. Foraging ends at its end of work or on a later day, with the day's food; whether a food point visit is a meal (not the morning provisions trip unless hungry) is a Schedule rule too (`Schedule.eatsAtFoodPoint`). It never touches the world; the Settler Shell builds the snapshot every decision and acts on the intent. Code: `Schedule` (`wakeUp`, `next`, `Schedule.Snapshot`, `Schedule.Intent`, `Schedule.Decision`, `Schedule.morningPlan`), acted on in `SettlerWork.decide`. Catch-up asks the same Schedule per simulated hour and simulates the intent on the spot (`SettlerWork.decideCatchUp`; every day starts at 06:00 at the earliest, so a Clerk's early start is not simulated and every Clerk is on shift from hour 0; waiting for food idles the hour). The per-day marks (morning handled, evening meal eaten, foraging day, start of waiting for food) are one set for live play and catch-up, saved with the settler in `SettlerFood`.
_Avoid_: Daily routine, AI tree; putting schedule rules into movement code; separate per-day marks for catch-up

**Time window**:
The hours a player gives one job of a settler (06:00 to 20:00, whole hours): outside them the job is skipped, and a counter job's counter is closed. It limits the work day and never extends it. Code: `TimeWindow`, on `SettlerJob` and on the JobBlock's `Assignee`; the work decision asks `SettlerJob.openAt`, `JobHours` ends the work of a job whose window closed.
_Avoid_: Shift (the fixed working time of a counter job), Schedule window

**Schedule window**:
The span a point of the daily schedule falls into for every settler: waking 06:00–06:30 (the early waking window 05:30–06:00 for a Clerk: it has a stall to take care of), end of work 17:30–18:00, going to bed 20:00–20:30.
_Avoid_: Time slot, shift (a shift is the Clerk's working time)

**Daily offset**:
Where one settler's point lies inside a Schedule window on one day; computed from the settler and the day, the same in live play and catch-up, never saved. Code: `Schedule.dayTimes`, built on `SettlerDay.pick` (a value from a settler and a day, reusable for other per-night choices).
_Avoid_: Random delay, jitter

**Workplace**:
Everything a settler keeps for one job at its JobBlock: the buffer, the status shown in the job tab, the blocked-until time, the work place of the day, the scan (requested, scanning, ready, rescanned per day or per centre / radius change), the fractional production of the Work rules and, for a Producing Job, the current Round, the requests skipped for a while and a pending trip to the drop-off. One per JobBlock the settler works for; forgetting the job drops it whole (the buffer is dropped at the settler). Code: `Workplace`, held by `SettlerWork` (`workplace(jobBlock)`), saved through `SettlerWork.BuffersSnapshot`.
_Avoid_: Work place (that is the block worked at, below); per-job maps beside it

**Work rules**:
How a Resource Collection job turns work time into output: speed × productivity, tool choice (best tool on the belt, refill from the collect inventory, secondary tool of an internal `SecondaryToolProfile`, the Lumberjack's shears), tool wear and EXP; a level-up speeds up the rest of the batch. Advances a job by a number of work ticks and reports rolls, items, tool wear, EXP, a level-up and why the job ended (no tool, output full, no resources). Live play calls it every work tick (output into the buffer, effects in the caller), catch-up per simulated hour (output into the drop-off first, then the buffer). Which tool a settler still has to fetch before it can work (and whether the collect inventory has it) is decided here as well. Code: `WorkRules.work`, `WorkRules.missingTool`, fractional production kept in the job's Workplace.
_Avoid_: A second production loop for catch-up; a "quiet" flag in the rules

**Work place of the day**:
The block a Resource Collection settler works at today (a tree, a stone face, water), chosen each day among the JobBlock's work points or by the job's auto search; part of the Workplace, not the same thing. Code: `Workplace.workPlaceOfDay`, saved as `SettlerWork.WorkPlaceEntry` (`poi`).
_Avoid_: Workplace (the whole per-job state), POI in prose

**Work point**:
A block a JobBlock's settlers work at or stand on, set with the Scroll of Assignment, together with the facing of the click (the reverse of the player's look direction). Up to 8 per JobBlock (`SettlementBlock.workPoints`); a Clerk's or Pantry's stand spots are their own list of the same record (`SettlementBlock.standSpots`). Code: `WorkPoint(pos, facing)`; jobs that only need the positions read `SettlementBlock.workPositions`. At a Guard Post the work points are the **Guard points**.
_Avoid_: POI in code (vault and issues say POI), a second record for stand spots

**Biome bonus**:
An effect a biome gives the Jobs a datapack file names: `speed`, `walk_speed`, `rare_chance` (the chance of a roll's **rare group**: the Miner's ores, the Fisherman's treasure) and `double_drop`. Read at the Job's **biome position** (work place / station of the day, JobBlock, or none for Mission Jobs) once per day. Code: files and combining rules in `BiomeBonuses` (`civmod_biome_bonuses/<name>.json`), the resolved effects `BiomeBonus` (addon API, with the source file of each effect), position `BiomePosition` / `CategoryProfile.biomePosition()`, rare group `ResourceCollectionProfile.rareGroup()`, cached per day in the `Workplace`, query `CivModApi.biomeBonus`.
_Avoid_: Building bonus, biome boost

**Good week / bad week**:
A stretch of days in which a Job of a settlement gathers more or less: in a good week each gathered stack may be doubled, in a bad week lost, a chance added to the biome's `double_drop`. Every Job of `civmod_weeks/rules.json` draws on its own; a week starts and ends at 06:00 and runs with or without a settler. Code: `JobWeek` (one week, its signed chance fixed when drawn), `JobWeeks` (the schedule, rolled forward up to the asked day, writes the Settlement Chronicle line; `running` answers for today and for a missed day), `WeekRules` (datapack), applied in `WorkRules`.

**Found tab**:
The JobBlock tab of a Resource Collection Job listing what its scan found (Lumberjack wood types, Miner stone and ore types, Fisherman the fish of the fishing fish loot table), with "Needs a better tool" and the treasure chance computed for the settler working there, the water info, and "Not scanned yet" before the first scan. It shows the working settler's scan, else the last scan the JobBlock kept. The settler's job tab shows none of it. Code: tab `FoundTab`, data `FoundTabData` (payloads `Sync` / `Toggle`), `FoundTabView`; entries from `ResourceCollectionProfile.found` / `foundLines`, the kept scan in `SettlementBlock.foundScan()` (set through `JobAssignments.rememberScan`); fish list `FishTable`.
_Avoid_: Scan tab, resource list in the settler window

**Excluded resource**:
A found type the player clicked off in the Found tab; the job no longer produces it. Stored per JobBlock and Job in the settlement data (survives a settler change, applies in catch-up, kept when a scan no longer finds it); the Found tab shows a section per Job of the JobBlock's settlers (`FoundTabData.Section`). Inside the rolled group (Miner stone / ore, Lumberjack logs vs rare drops, Fisherman fish vs treasure) the weights spread over the rest; a fully excluded group gives an empty roll (EXP and tool wear, no item). Every main resource excluded (`ResourceCollectionProfile.mainResources`), and every innate recipe the scan offers too, pauses the job with "All resources excluded" (`JobStatus.ALL_EXCLUDED`, retried after 30 s, at once when one is included). Code: `SettlementBlock.excluded(job)`, toggled through `SettlementWorld.toggleExcluded` / `JobAssignments.toggleExcluded`; `WorkRules.allExcluded`, `MinerOutput.Roll`.
_Avoid_: Blacklist, filter

**Base Job**:
A Job a Level 1 JobBlock offers; root of a specialization tree.

**Specialization**:
A Job with a parent Base Job, unlocked per JobBlock by its unlock item in a Station Types slot of the parent's JobBlock (Mission Jobs: in a Station Types slot of the Mission Board); it may belong to a different Job Category than its parent. Code: `Job.parent`, `Job.unlockItem` (`unlock_item` in `civmod_jobs/<job>.json`), `StationTypes.specializations`.
_Avoid_: Advanced job, sub-job

**Mastery**:
The chance of a Producing Job with a parent (a Specialization) to do better than usual on a finished craft. What a hit gives depends on the recipe: saved inputs, extra output, or a **Masterwork** for gear. Code: `Mastery`.

**Masterwork**:
A piece of gear (a result with durability) that a hit of Mastery gave bonus effects. It stays the plain item for the Clerk, stock rules, requests and recipes. Code: `Masterwork`.

**Station Types**:
The 5 slots of a JobBlock whose Base Job has Specializations (the Mission Board too): one open slot per level (level 1: the first), the Base Job holds none and is always offered; its own station is no unlock item. An unlock item put into an open slot is consumed and unlocks every Specialization naming it at this JobBlock; put into a filled slot it replaces the old one, settlers of a Job no longer unlocked fall back to the Base Job (its library is kept, locked). Not the work place: the Job still needs its station in the world. Code: `StationTypes` (`put`, `unlocked`, `overview`), saved in `SettlementBlock.stationTypes()`; tab `StationTypesTab` (button `StationTypesTab.slotButtonId`, data `StationTypesTabData`), `StationTypesTabView`; offered Jobs `JobPlaces.offered(SettlementBlock)`.
_Avoid_: Upgrade slot, unlock slot

**Gatherer**:
The Resource Collection Base Job of the Gatherer JobBlock: bare-handed, it collects the loot of the ripe wild plants of `#civmod:gatherables` (bushes, grass, ferns, mushrooms, leaf litter) around its work place, never changing them; parent of the farming Specializations below. Code: `FarmingProfiles.gatherer` (a `SimpleCollectionProfile`), `ModJobs.GATHERER`, `ModBlocks.GATHERER_BLOCK`.
_Avoid_: Forager, harvester

**Plantation Farmer**:
A Specialization of the Gatherer (unlocked by bamboo) that collects with an axe from the plants of `#civmod:plantations` (sugar cane, bamboo, cactus, cocoa, vines, melons, pumpkins, kelp, sea pickles), each block of a stacked plant counted. Code: `FarmingProfiles.plantationFarmer`, `ModJobs.PLANTATION_FARMER`.

**Veggy Farmer**:
A Specialization of the Gatherer (unlocked by a composter) that works the crop field around a **Scarecrow**: with a hoe it collects the loot of the mature crops of `#minecraft:crops` and mature nether wart within 5 × JobBlock level of the scarecrow of the day; without a scarecrow "Blocked", "No scarecrow". Code: `VeggyFarmerProfile`, `ModJobs.VEGGY_FARMER`.

**Animal Farmer**:
A Specialization of the Gatherer (unlocked by a hay bale) that collects the loot of the adult animals of `#civmod:farm_animals` around an exposed hay bale (5 × JobBlock level) without killing them, and eggs from chickens; with an axe, whose Looting counts. Every roll on an animal costs Animal Feed. An animal type is at its Max only when every item its loot can give is. Innate recipes: milk, mushroom stew. Code: `AnimalFarmerProfile`, `AnimalScan`, `LootItems`, `ModJobs.ANIMAL_FARMER`.
_Avoid_: Rancher, butcher (no animal is killed)

**Animal Feed**:
The item `civmod:animal_feed` the Animal Farmer pays each roll with: 3 different items of the tag `civmod:animal_feed_ingredients` make 3, by a recipe of type `civmod:distinct_shapeless` (shapeless, every item different). The Baker is its specialist (`recipe_allow`), the Craftsperson the slower fallback; no settler eats it. Code: `ModItems.ANIMAL_FEED`, `DistinctShapelessRecipe`.
_Avoid_: Fodder, animal food (that is what breeds an animal and pays no roll)

**Beekeeper**:
A Specialization of the Gatherer (unlocked by a beehive) that collects honeycomb with shears from the beehives and bee nests holding honey around its work place (5 × JobBlock level), never changing their honey level; a full hive (honey level 5) offers honey bottles. Code: `BeekeeperProfile` (a `BlockCountScan` per block and honey level), `ModJobs.BEEKEEPER`.

**Scarecrow**:
The Veggy Farmer's work place: a two-block-high block that may stand on farmland and keeps it farmland; its lower half is the work point (up to 8 set with the Scroll of Assignment, one a day, else a random one within 20 blocks of the JobBlock). Code: `ScarecrowBlock`, `ModBlocks.SCARECROW`.

**Farm curve**:
How a farming Resource Collection Job speeds up with the size of its farm: productivity `0.2 × (1 + k × count)`, at most 2.0, where the count (plants, animals, hives; `ResourceCollectionProfile.farmCount`) is capped per JobBlock level (plants: `k` 0.005, caps 100 / 350 / 750 / 1350 / 2000; animals: 0.1, 20–100; hives: 0.2, 10–50); a datapack overrides it in `civmod_jobs/<job>.json` under `farm_curve`. Code: `FarmCurve`, `Job.farmCurve()`, `Job.productivity(scan, jobBlockLevel)`, `FarmingProfiles`.
_Avoid_: Growth bonus, farm bonus

**Laborer**:
The implicit lowest-priority fallback Job of every settler; not a Job Category and never stored. A settler none of whose Jobs can work helps at a Resource Collection JobBlock at 1/4 of an employee's speed, as the Job the block's employee does (else the Base Job). Code: `Laborer` (one per settler, the choice and the work place), `Laborers` (the **Crew** of Laborers per JobBlock kept in the `Settlement`, not saved), limit `"laborers"` in `civmod_job_blocks/<job>.json` (`JobBlockSettlers.laborers`).

**JobBlock**:
The block that offers a Base Job (and its Specializations) to one settler. Code: `JobBlock`, `JobBlockEntity`, created by the addon API's factory (`CivModApi.jobBlock`); upgraded one level at a time with the JobBlock Upgrade items (see below). Its window (`JobBlockMenu` / `JobBlockScreen`) is a list of tabs chosen by `JobBlockTabs`; each tab is one module: `JobBlockTab` (tab bar entry, menu buttons, synced `TabData`) and its client view `JobBlockTabView` (`StorageTab`, `WorkersTab` / `WorkersTabView`, `FoundTab`, `MissionsTab`, `StockTab` / `TasksTab`, `PatternsTab`, `StationTypesTab`, `FuelTab`). Every tab with changing content syncs through its own `TabData` (`WorkersTabData`, `MissionsTabData`, `FoundTabData`, `PatternsTabData`, ...): the server changes the block, `JobBlockMenu.resend()` sends what changed, and the client only renders and asks; there is no client prediction. The one-shot `JobBlockInfo` holds only the header (the Job, the level and the Job's biome bonus overview). Times in the data (blessing end, mission return) are absolute overworld clock values the client counts down itself. Clicks name what they mean by a stable key (a settler UUID, a Job; a mission offer entry also names the mission the client saw there), so two players at one block never act on a stale list.

**Extension Block**:
A block that widens a settlement's border and carries its chain without holding a job. Code: `ExtensionBlock` (the record, no entry in `Settlement.blocks()`), `BorderBlock` (JobBlocks and Extension Blocks together; `Settlement.border()` is the connected ones, the union of whose join circles is the border), `ExtensionIndex` (by chunk, for the spawn check).
_Avoid_: Calling it a JobBlock; walking `Settlement.blocks()` for the border

**Settlement Lantern**:
The first and only Extension Block: a vanilla lantern in shape and behaviour that also stops natural monster spawns while connected. Code: `ModBlocks.SETTLEMENT_LANTERN`, `SettlementLanternBlock` (extends `LanternBlock`), `SpawnProtection`, config `lanternJoinRadius` and `lanternSpawnProtectionRadius`.

**Center Block**:
The JobBlock of one race that founds a settlement and is its center: only it founds, outside every exclusion zone (`Outcome.FOUNDED`); a settlement holds at most one per race, a second one is refused (`Outcome.REFUSED`, `SettlementManager.wouldRefuse`). Its join radius 25 and exclusion radius 75 are fixed at every level; an upgrade has no effect yet and needs no settler at the skill cap, although the Administrator gains skill there. Code: `CenterBlock`, `ModBlocks.HUMAN_CENTER_BLOCK`, `SettlementBlock.centerRace()`, `SettlementManager.placeCenter`, radii through `SettlementRules.joinRadius(SettlementBlock)` / `exclusionRadius(SettlementBlock)`.
_Avoid_: Town hall, founding block, shrine, reading `joinRadius(block.level())` for a block of a settlement

**Administrator**:
The Job of the Center Block (`civmod:administrator`), of the Service category. It has no `ServiceProfile` but a loop of its own: during its **Shift** (06:00 to 18:00, narrowed by a time window) the settler stays at the Center Block, takes fatigue breaks there and earns EXP for every whole hour on duty. Holding the Job makes the settler window offer the **Administrator window**. Code: `ModJobs.ADMINISTRATOR`, `AdministratorLoop`, `AdministratorDuty`.

**Administrator bonus**:
The percent of work EXP the Administrator adds for every member during its shift: skill level / 10, the best one only. It is off while that Administrator is not administering (another Job, a patient, foraging, a Book of Knowledge, idle because it starves or is blocked); breaks, meals and conversations count. Code: `AdministratorBonus`, the post kept in the **Roster** (`RosterEntry.Administration`).

**Administrator window**:
The window of a settlement (tabs Chronicle, Settlement, Roster), opened with a button on the Overview tab of a settler that holds the Administrator Job; it closes when that settler loses the Job, dies or is out of reach. The Chronicle tab pages through the **Settlement Chronicle**; the Settlement tab shows the numbers of the settlement, the **Administrator bonus** and the running weeks, changes its name (1 to `SettlementNaming.MAX_LENGTH` characters, a longer name is refused) and its colour (`SettlementColors.selectable`) for every player at the window, and has "Try again" for every loaded settler (`SettlementRetry`); the Roster tab lists the **Roster**. Code: `AdministratorMenu`, `AdministratorScreen`, `ChronicleTabData` (pages of 20), `SettlementChronicleTabView`, `SettlementTabData`, `SettlementTabView`, `RosterTabData`, `RosterTabView`.
_Avoid_: Center Block window (that is the JobBlock's), settlement menu

**Roster**:
The settlers of a settlement as the Roster tab of the **Administrator window** lists them, and every Job with the places taken and offered. A settler's line holds its name, its Jobs with its skill level in each, and the names of the needs it misses: those of its tier and below, each name once, and its tool needs ("Tool (Miner)"). The line of an Administrator also keeps its post (`RosterEntry.Administration`: the Job's time window and whether it was last seen away from it), so the **Administrator bonus** counts an unloaded one as last seen; losing the Job drops the post, also while the settler is unloaded. The settlement keeps the line (`RosterEntry`, saved with the settlement) and writes it on events only: joining, a change of the settler's Jobs, a level-up, and the morning check or tier change of its needs; a settler that is not loaded is listed as it was last seen, also after a restart. Opening the tab looks at every loaded settler again and writes the result back. A member never seen since the change is left out until it is loaded; a dead settler's line goes with its membership. The Job list sums `JobPlaces.lines` over all JobBlocks, so Specializations show the places of their Base Job, and a Job no block offers reads 0/0. Code: `SettlementRoster`, `RosterEntry`.
_Avoid_: Settler list, member list

**Doctor**:
A Service Base Job without parent (`civmod:doctor`) on the **Infirmary**, with its own loop: it stands next to its JobBlock for its work hours, keeps its stock of water bottles, kelp and potions filled through the Home Clerk and treats its **Patients** standing, each treatment with a dose of water bottle and kelp or with points of the **Heal pool**, whichever the treatment rules pick. Each treatment takes the treatment time of its skill and pays EXP per point it handed out (times the Infirmary level). It is **on shift** from a decision that plans its Job until its work day ends or a higher priority Job works; a meal does not end the shift. A free **Infirmary bed** goes to a waiting severe patient first. A normal patient gets one with water and kelp or when there is no pool; a severe one always. A severe patient gets pool points until it is no longer severe and is then classed again. A patient in bed is treated from the block: pool points one treatment after the other, doses one an in-game hour. Without a bed a patient with neither a dose nor the pool is sent home, a severe one to its own bed. A hurt Doctor treats itself standing in every injury class; only without material do the patient rules apply to it, and then it is off shift, keeps ordering its supplies from bed and gets up when there is material. It treats nobody in catch-up. Its job reads "Treating <name>" (`JobStatus.TREATING`) while it has a patient, and "Missing materials" (`JobStatus.MISSING_INPUTS`, with its bubble) after a patient got only a bed or nothing for lack of material, until what would help is there, the work day ends or "Try again" (`DoctorTreatment.report`, not saved). A Doctor that loses the Job, or whose Infirmary breaks, takes the empty bottles in its buffer to the drop-off point at once; an Infirmary that is its own drop-off point drops them as items when it breaks. Hunger factor 0.5. Its numbers are `doctor` in `civmod_jobs/doctor.json`: `stock_by_level`, `treatment_seconds` and `points_per_dose` are used, `beds_per_level` and `bed_radius` bound its Infirmary beds. The treatment rules are pure functions. Code: `ModJobs.DOCTOR`, `DoctorLoop`, `DoctorTreatment`, `DoctorNumbers`, `TreatmentRules`.

**Heal pool**:
The points an **Infirmary** keeps from used up potions, one saved number, shared by its Doctors and lost with the block. When it does not cover a treatment, the Doctor opens drinkable potions from its collect inventory until it does and adds their heal value (from their effects: Instant Health, Regeneration); the empty bottle goes to the Doctor's buffer. One treatment hands out at most 2 plus the skill divided by 10 points, and at most what the patient is missing, rounded up. Code: `HealPool`, `InfirmaryState.pool`, `TreatmentRules.healValue`.

**Patient**:
A settler below full health that visits an **Infirmary** (`Schedule.Activity.PATIENT`). At each decision it takes the nearest (straight line) connected, loaded Infirmary of its settlement with a Doctor on shift (a severe one the nearest with a free bed first, and only such a one after the Doctor had nothing for it) and walks there instead of working, taking a break, resting or going to the Tavern. Sleep, meals, a running delivery, a mission departure, a flight, a fight, a retreat and a help call go first; visitors visit none. At the Infirmary it waits in the **Infirmary queue**: order of arrival, one patient per Doctor, not saved, whoever stops showing up drops out after 2 seconds. A patient the Doctor has nothing for is **sent home** and looks for no Infirmary for one in-game hour (not saved). A Guard visits too and leaves its Guard Post empty, also while it recovers and also below 30 %; on its visit and in an Infirmary bed it looks for no enemies but hits back at one that hits it, and it answers help calls from there unless it is severely injured. A settler below full health also takes no mission, with or without a Doctor, and a reserved mission goes back to the board at departure. A severe civilian that neither visits a Doctor nor has an Infirmary bed, also without any Doctor, lies in its own bed (at the camp without one) by day and night; a severe Guard waits at its post. The settler window shows "Being treated" while a Doctor has the patient, else "Waiting for the Doctor" (on a visit, or severe in its own bed) or "Resting at the Infirmary" (walking to or lying in an Infirmary bed); they replace "Sleeping" and a Guard's "Recovering" (`SettlerPatient.statusText`). The jobs of a visiting or lying settler show idle (`SettlerWork.dropOtherPlans`). In catch-up a settler with an Infirmary bed, or a severe civilian, does no work (no production, duty EXP, prayer chain, Tavern or Stage evening), heals by itself without the bed bonus and gives its Infirmary bed up once full (`InfirmaryBedRest.keptInBed`). Only the bed and the pool are saved; a loaded settler decides again, and a loaded Guard below half that has a bed does not retreat to its post first. Code: `SettlerPatient`, `InfirmaryQueue`, `InfirmaryBedRest`, the hooks `SettlerWork.visitInfirmary` and `restsAsPatient`, `GuardLoop.visitsDoctor`, `GuardRetreat.attacker`, `MissionLoop.tooHurt`.

**Infirmary**:
The JobBlock of the Doctor: places `[1, 1, 2, 2, 3]`, recipe golden apple on top, barrel in the middle, planks around, default upgrade costs, the Workers and Storage tabs, a placeholder look. Its level is the skill cap of its Doctors. Code: `ModBlocks.INFIRMARY`.
_Avoid_: Hospital, sickbay block

**Undertaker**:
A Service Base Job without parent (`civmod:undertaker`) on the **Mortuary**, with its own loop, hunger factor 0.5 and a `base_exp` of 100 (times the JobBlock level). Its plan skips the Job while there is nothing to do, so the settler works its next Job and then helps as a Laborer; catch-up simulates nothing and passes all the work time on. Otherwise it fetches the oldest loaded **Corpse** of its settlement inside the border plus 64 blocks that no other Undertaker is on its way to, carries it to the Mortuary (`CorpseCarry`, `Carry`) and holds the ceremony (30 s, restarts after a flight): with a Totem in the Mortuary storage the settler is revived beside the Mortuary (the Totem is used up unless the keep chance holds); without one the Undertaker needs a **Gravestone** in the storage and an open **Grave spot** to go for a corpse at all, hands the gear in at the drop-off, walks to the spot and places the stone after the ceremony (`BurialWork`). With a Totem and no corpse it walks to the oldest grave whose window runs and revives there (`GraveVisit`). A claim on a row of the **Record of the dead** only counts while its holder is on its way to that settler (`DeadTargets.claimedByAnother`). The walk to a corpse and the carry give speed and extra hearts by skill (`TripBoost`); a burial and a grave visit give none. It is never teleported to a corpse, spot or grave. Its numbers (`undertaker` in `civmod_jobs/undertaker.json`: ceremony time, keep chance, speed bonus, extra hearts, Gravestone stock) are loaded; the level numbers are pure functions of the settler's skill level from 1 to 100, not of the Mortuary level (`UndertakerRules`). Code: `ModJobs.UNDERTAKER`, `UndertakerLoop`, `UndertakerNumbers`, `UndertakerRules`, `DeadTargets`, `UndertakerSupply` (the stock of Gravestones through the Home Clerk).

**Mortuary**:
The JobBlock of the Undertaker: one Undertaker on every level (`[1, 1, 1, 1, 1]`), recipe bone on top, barrel in the middle, planks around, default upgrade costs, the Workers, Storage and Dead tabs (`DeadTab`, the settlement's **Record of the dead** whose window runs, synced while the window is open), a placeholder look. Its work points are its **Grave spots**. It drops as an item that keeps its level. Code: `ModBlocks.MORTUARY`.
_Avoid_: Morgue, graveyard block

**Record of the dead**:
The saved list of a settlement's dead whose corpse, carrier or grave is still there (`Settlement.dead()`, nested in the settlement codec): one `DeadEntry` per settler with its UUID, name, position, state (`DeadState`: CORPSE, CARRIED, GRAVE), day of death, a snapshot of the end day, cause and the Undertaker's claim. It is an index only: the corpse entity and the grave block entity are the truth, and every reader tolerates a missing row. A row is added when a corpse enters the world (`DeadRecords.ensure`, also for old corpses) and removed when the corpse ends, when a carried settler is revived or expires, when a Gravestone with a settler is broken, and when a grave's window ends. It dies with its settlement; the graves outlive it. Change it only with `SettlementData.updateDead`. Code: `DeadRecord`, `DeadEntry`, `DeadState`, `DeadRecords`, `DeadTabData`.
_Avoid_: Graveyard, register of graves, a second map of corpses

**Gravestone**:
The block (`civmod:gravestone`, block entity `GravestoneBlockEntity`) that an Undertaker puts on a **Grave spot**, or a player places as decoration. Crafted from three stone and one dirt or moss block; the Stonemason takes it through the stone domain tag. A grave holds the **Fallen settler** without gear, the Mortuary that buried it (for the spot to go back to) and nothing else; a hand-placed stone holds nobody and does nothing on a right click. Every Gravestone resists explosions and the Wither and the Ender Dragon, and no piston moves it; only a player or a command breaks it, and then the settler is lost and an empty stone drops. A right click with a revival item inside the window revives (`Graves.revive`); any other right click on a grave opens the read-only `GraveScreen` with name, day and cause of death, days left and the diary. When the window is over the stone keeps only a `Memorial` (name, day, cause, diary), made at the morning if it is loaded and otherwise the first time it is read. Code: `GravestoneBlock`, `GravestoneBlockEntity`, `Graves`, `Burial`, `Memorial`, `GraveReading`.
_Avoid_: Tombstone, grave block, "grave" for a **Corpse**

**Grave spot**:
A work point of a **Mortuary**, set with the Scroll of Assignment like a guard point: a click on a block that is no container, inside the border, with a sturdy top and two blocks of air above, sets it, a second click removes it; at most 8 are open (`GraveSpots.MAX_SPOTS`). The clicked block is the floor and the position of the spot; the **Gravestone** goes in the block above it, facing as the click did (`WorkPoint.facing`). A spot leaves the list when a grave is built on it and comes back when that grave is revived, if its Mortuary still exists and has fewer than 8 open. A spot whose block above is not air is not free: nothing is destroyed. Code: `GraveSpots`, `ScrollOfAssignmentItem.toggleGraveSpot`.
_Avoid_: Grave site, plot

**Infirmary bed**:
A bed bound to an Infirmary with the Scroll of Assignment, within `bed_radius` (12) of it, at most `beds_per_level` (2) per level; no settler bed and no guest bed. The Infirmary saves per bed which patient it is given to. Code: `InfirmaryBeds` (bind, `assign`, `bedOf`, `release`), `InfirmaryState` (`SettlementBlock.infirmary()`, also holds the **Heal pool**), `Settlement.hasInfirmaryBed` (cached patients), `InfirmaryBedRest` (the settler goes there and lies in it before the Schedule is asked, except at a mission departure). The Doctor gives it (`DoctorTreatment`); a full patient gives it up at its next decision. All patients of an Infirmary lose their beds when its last Doctor leaves (`JobAssignments`); the beds stay bound and the heal pool stays. Breaking the Infirmary removes bindings and pool with it.
_Avoid_: Sickbed, patient bed, hospital bed

**Service act**:
One thing a Service Job does: a time window (ticks of the day, 0 is 06:00), a kind (stationary, or a round to settlers at work), a radius and a list of effects. A stationary act sends the settler to its JobBlock (the Bard onto its Stage block) for the whole window and is played once a day, at the first tick the settler stands there (the mark is not saved): one scan for listeners (awake settlers of the settlement and players within the radius of the act's center, never the performer), the effects in order, then EXP (base EXP times JobBlock level). A stationary act that opens at or after the usual end of work is an evening appointment: work ends as usual and the Schedule sends the settler to the act while it is open (`Schedule.Appointment`, intent `GO_TO_APPOINTMENT`). Any other window that ends after the end of work moves the end of work to the window's end. Both come from `ServiceActs.dayTimes`, used by `SettlerWork.dayTimes`; no early wake. A round act walks to working settlers and plays **Round stops** (below). Datapacks change its numbers (`service_acts` in `civmod_jobs/<job>.json`), never its effects. Code: `ServiceAct` (addon API), `ServiceProfile`, `ServiceLoop` (the loop, used for every Service Job with a profile, stationary and round acts; the Priest, the Doctor, the Undertaker, the Tavern Host and the Administrator are checked first in `SettlerWork.loop`), `ServiceActs` (datapack numbers, choice of the open act), `ServiceActNumbers`.
_Avoid_: Reading the profile's acts without `ServiceActs.of` (it puts the datapack numbers in)

**Service effect**:
What a Service act does to its listeners, behind the public interface `ServiceEffect` (targets: settlers, players or both; it gets a `ServiceContext` with only those listeners, as vanilla `Mob`s and `ServerPlayer`s, never `Settler`). Built in: `Entertain(points, percentPerLevel, cap)` (the points grow by the performer's skill; a cap lets one settler profit once per day from a kind of act, see **Stage act**), `WorkSpeed(percent, hours)` and `MobEffect(effect, duration, amplifier)` (for players unless it names settlers). `WorkSpeed` is a per-settler timed speed boost (`SpeedBoost`, one at a time, saved with the settler) that `SettlerWork.speedFactor` adds to the blessing and Entertainment.
_Avoid_: Multiplying a `WorkSpeed` boost with other speed bonuses

**Unsettled JobBlock**:
A JobBlock that belongs to no settlement: placed outside every exclusion zone, or left by a dissolved settlement. It shows as unconnected and joins, on JobBlock place and upgrade only, once a connected block's join radius reaches it. Code: `SettlementData.unsettled()`, `Outcome.UNSETTLED`, joined in `SettlementManager.connectChain`.
_Avoid_: Unconnected (that block belongs to a settlement and waits in its exclusion zone)

**Connection**:
A settlement's JobBlock is connected while a chain of join radii leads to it from a Center Block. Rechecked from the center after every JobBlock removal and on a new Center Block; a block losing the chain stays in the settlement, unconnected, waiting in its zones, and a settler keeps its job there but does not work it, live or in catch-up (`JobStatus.UNCONNECTED`). A settlement without a Center Block has no connected block; its exclusion zones count over all its blocks. Code: `SettlementManager.recheck`, `SettlementBlock.connected`.
_Avoid_: Reading `connected` as "belongs to a settlement"

**Center grace**:
The time a settlement without a Center Block has left: it stays for 3 days and dissolves on the morning of the fourth (06:00, removal day + 4), its last Center Block's place stays held, and a new Center Block there or in its zones revives it (`Outcome.REVIVED`; the revival of a dead settler is a **Settler revival**). Saved; checked at every settler morning by day number, so missed mornings count. Code: `Settlement.CenterGrace`, `Settlement.centerGrace()`, `SettlementManager.morning`, `SettlementRules.CENTERLESS_DAYS`.
_Avoid_: Decay, abandonment

**JobBlock Upgrade item**:
One of four items (JobBlock Upgrade Lv 2 / 3 / 4 / 5, crafted from the Scroll of Assignment – returned – and 8 iron / gold / diamonds / netherite) that raise any JobBlock by one level on right-click: the Lv N item only on a Lv N − 1 block, and only once a loaded settler assigned to that block has reached its skill cap in a Job it holds there (a Center Block is exempt from that). Code: `JobBlockUpgradeItem`, `ModItems.JOB_BLOCK_UPGRADE_2` … `_5`, rule in `JobBlockUpgrade` (called from `JobBlock.useItemOn`), recipes `civmod:job_block_upgrade_<n>`.
_Avoid_: upgrade costs, upgrade button

**Starter tool**:
The tool a new JobBlock puts into its own inventory when it is placed for the first time (Lumberjack stone axe, Miner stone pickaxe, Fisherman fishing rod). A broken JobBlock no longer carries one.
_Avoid_: Free tool, bonus item

**Blocking reason**:
Why a Job cannot work, in its profile's own words ("No sand in reach"): the job pauses with status "Blocked" (`JobStatus.BLOCKED`, retried after 30 s), the reason is its status text in the settler window and its problem bubble shows the reason's icon or the generic "blocked" marker (a barrier). Code: `BlockingReason` (addon API), `ResourceCollectionProfile.blockingReason`, `Workplace.block(BlockingReason, …)`, `ThoughtBubble.BLOCKED`.
_Avoid_: custom status, status registry

**Thought bubble**:
A small icon bubble with thought dots above a settler's name tag, sent when it starts something new (Job switch, drop-off, fetching, crafting, eating, bed, Mission, a record in the Tavern); a red "!" marks a problem, which the client repeats while it is on. A guest who sits in the Tavern without a jukebox that holds a disc nearby shows the record bubble (a music disc) once an evening; `Tavern` decides, the evening is marked by `Entertainment.recordDay`. Code: `ThoughtBubble` (types and payload), `SettlerThoughts` (server), `ThoughtBubbleRenderer` (client).
_Avoid_: calling a speech bubble a thought bubble

**Speech bubble**:
A bubble with a tail above a settler for what it says, as against the thought bubble for what it does or misses. It is the bubble of a conversation (between two settlers or visitors, and above a settler that answers a player's talk): three dots drawn in the sprite, no item icon (`ThoughtBubble.NO_ICON` in the payload). `ThoughtBubble.speech()` tells the renderer to use the speech sprite (`ModItems.SPEECH_BUBBLE`) instead of the thought sprite. It is an activity bubble without the red "!", so "Problems only" and "Off" hide it. The Bard's note block bubble and every other bubble stay thought bubbles. The story bubble is the one speech bubble with an item icon. Code: `ThoughtBubble.CONVERSATION`, `ThoughtBubbleRenderer`.
_Avoid_: a paper icon for a conversation; a speech bubble with an item icon for a conversation

**Story bubble**:
The speech bubble with a book and quill (`Items.WRITABLE_BOOK`) above a settler that has a story aspect to tell today (`ThoughtBubble.STORY`). It is an activity bubble without the red "!", so "Problems only" and "Off" hide it, but it repeats like a problem: the server sends one "on" and one "off" packet through the problem list of `SettlerThoughts` (`ThoughtBubble.repeats()`), the client shows it 3 s every 30 s. It is on from waking time to bedtime on a day the roll hit, until the aspect is told, and off while the settler is away on a Mission. The client does not draw it while the settler sleeps. Every player within 16 blocks sees it. Code: `SettlerWork.sharesStory`, `StoryShare.shares`.
_Avoid_: calling it a problem bubble; a flag saved on the settler for it

**Story aspect**:
A part of a settler's story that a talk can tell: its place, its upbringing, its turning point or its favourite meal; small talk is none (`StoryShare.Aspect`: `PLACE`, `UPBRINGING`, `TURNING_POINT`, `FAVOURITE_MEAL`). A settler without an origin has the favourite meal only. A settler tells one untold aspect, picked at random, on 1 day in N (`CivModConfig.SETTLER_STORY_SHARE_ONE_IN`, config `settlerStoryShareOneIn`, default 3): the roll comes from the settler's UUID, the day and a salt (`StoryShare.hit`) and is never saved, so a reload cannot reroll it. The day a settler told one, or was hired as a visitor, is saved in the chronicle (`Chronicle.storySpentDay`) and ends the day's chance. Tests force the roll with `StoryShare.script`. A visitor of an inn is no part of this: it keeps telling its price and one origin part per talk.
_Avoid_: story line, story flag; saving the roll

**Bubble icon**:
The typical item of a Job shown in its thought bubble (Lumberjack axe, Fisherman raw cod, …); separate from the Job's GUI icon, which stays the JobBlock.

**Display item**:
An item a settler holds while working a Job without a real tool (Craftsperson hammer, Deliveryman bundle); only a copy in the hand, never in an inventory and not obtainable.

**JobBlock site**:
A JobBlock as a settler sees it: its settlement, settlement block, level, skill cap, drop-off and collect inventory. The one way to resolve a JobBlock position outside the settlement storage. Code: `JobBlockSite` (`JobBlockSite.at(level, pos)`, `JobBlockSite.blockAt(level, pos)` for the block alone), backed by `SettlementData`.
_Avoid_: Looking up `SettlementData.settlementAt(pos)` then `Settlement.block(pos)` by hand

**Mission Board**:
The JobBlock of all Mission Jobs; holds several settlers and the list of selected Missions. Code: `ModBlocks.MISSION_BOARD` (a `JobBlock` offering the Adventurer), capacity in `SettlementRules.capacity` (the `settlers` list of `civmod_job_blocks/adventurer.json`, shared by all Mission Jobs, `JobPlaces`), settlers in `SettlementBlock.assignees()`; a settler's Mission Job is chosen in the Job picker when it joins and changed with the Job switcher. Its Mission Specializations (CivMod has the Treasure Hunter, unlocked by a compass, the Archaeologian, unlocked by a brush, and the Cartographer, unlocked by a cartography table) are unlocked by Station Types (tabs: Storage, Workers, Missions, Station Types; the Station Types tab makes the window tall). The Adventurer is offered the board level plus 1 per open Station Types slot without a Specialization (`StationTypes.emptySlots`), each unlocked Specialization the board level. The Villager missions (weight 24 in total) and the Adventurer's loot missions (among them Village Heist 30, Dungeon Raid 20, Abandoned Mineshaft 20) share its pool.

**Bard**:
A Service Base Job without parent (`civmod:bard`) on the **Stage**: one Bard per Stage at every level, no Missions, no Station Types, not on the Mission Board. Its acts (`BardProfile`): the day round from 11:00 to 17:30 (a round act of **Round stops**; once the stops are used up the Bard works its next job) and the **Stage act** from 18:30 to 20:00. While it plays it holds a goat horn as display item (a placeholder, shown only with the status `PLAYING`), notes rise and a quiet note block melody plays for players nearby (`BardShow`), and the thought bubble `ThoughtBubble.PLAYING` (a note block, an activity bubble) shows when a stop or the stage act starts. Base EXP 10 per act times the Stage level, hunger factor 0.5, overridable in `civmod_jobs/bard.json` (`service_acts` for window, radius and points). Its work ends at the usual time and it wakes at the usual time; the stage act is its evening appointment. Until it leaves for the Stage it is an ordinary Tavern guest; from then on it does not count and gives up its seat (`Stage.performs`; `Stage.playsBard` says who plays the Bard, a Bard who is also the Tavern Host counts). Catch-up gives every settler a flat +1 per missed day while a Bard is assigned to a connected Stage (`Stage.catchUp`, no multiplier). Code: `ModJobs.BARD`, `BardProfile`, `Stage`.

**Stage**:
The JobBlock of the Bard: places `[1, 1, 1, 1, 1]`, recipe note block on top, barrel in the middle, planks around, default upgrade costs, vanilla textures as a placeholder look. Its level is the Bard's skill cap and the number of round stops a day (1 to 5). Code: `ModBlocks.STAGE_BLOCK`, `Stage` (`isStage`, `soundCenter`).

**Stage act**:
The Bard's stationary act from 18:30 to 20:00, its evening appointment: the Bard stands on its Stage block, one scan finds the awake settlers within 8 blocks of the **Sound center**, each gets +1 Entertainment times 1 + 1 % per Bard level, once per evening however many Bards reach it (`Entertain.Cap.STAGE_ACT`, saved as the day mark `Entertainment.stageDay`), and the Bard gets its EXP. Code: `BardProfile`, `ServiceLoop`, `Entertainment.addCapped`.

**Guard**:
The Base Job of the Guard category (`civmod:guard`) on the **Guard Post**: a settler that holds a post around the clock. It never sleeps and ends no work day (`GuardDuty.dayTimes`: no end of work, no bedtime, so the Schedule never sends it to the Tavern, to the rest place or to bed, and a skipped night does not put it to bed), takes fatigue breaks that sit it down where it stands, eats like every settler, claims a bed of its own for the bed need without ever lying in it, and is of the **Guard class**. Work loop `GuardLoop` (status `GUARDING`), fight goal `GuardFight` (status `FIGHTING`: every second it takes the nearest enemy it sees and reaches, with one path search per scan, and hits it with the best weapon of its belt, rated by damage times attack speed; the loot goes into its job buffer), public profile `GuardProfile` (no hook yet). Duty EXP: the Job's base EXP (1) times the Guard Post level for every in-game hour on duty, paid from the clock at each decision live and, in catch-up, for the whole missed time from the first missed tick to the end of the window, nights included (`GuardLoop.simulateWork` pays up to the end of each simulated hour, `catchUpFinished` the rest). Code: `ModJobs.GUARD`, `GuardLoop`, `GuardDuty`.
_Avoid_: Soldier (a later Specialization), Guard Post for the job

**Guard Specialization**:
A **Specialization** of the Guard. It runs the Guard's loop and is of the **Guard class**; its profile changes single points (weapon, attack and **Armament**, **Sidearm**, **Offhand gear**, walking speed, retreat share, **Shield block**, **Protection**, holding the guard point). A settler holds at most one Job of the Guard category (`JobAssignments.AssignResult.GUARD_JOB`). Code: `GuardSpecializationProfile` (internal; its default `GUARD` is what the Guard and every addon Guard Job get), `StationTypes`.

**Knight** / **Archer**:
The Specializations of the Guard (`civmod:knight`, `civmod:archer`), unlocked at the Guard Post by a shield and a bow. The Knight blocks with a **Shield block**, walks 30 % slower, retreats below 35 % health and has the **Protection**. The Archer's weapon is a bow or a crossbow (`#c:tools/bow`, `#c:tools/crossbow`; any one up to skill 60, an enchanted one from 61; a bow is fetched and ordered first, and with both on the belt it takes the higher damage per second) and it shoots the arrows of its offhand slot at enemies it sees within its range (24 blocks, `guard.range_blocks` in `civmod_jobs/archer.json`), without walking up; its arrows fly through settlers, players and tamed animals; the enchantments of the weapon act as in vanilla. It fights with its **Sidearm** while it has no bow or crossbow or no arrows and against an enemy within 2 blocks. In Guard mode it holds its guard point (`holdsPoint`), also against a help call; in Patrol and Roam mode it keeps its distance (**Footwork**). Code: `ModJobs.KNIGHT`, `ModJobs.ARCHER`, profiles `KnightProfile` and `ArcherProfile` (both a `GuardSpecializationProfile`), `ArcherWeapons`, `ShootingAttack` (`BowAttack`, `CrossbowAttack`), `ArcherArrows`.

**Armament**:
What a Guard fights with at one moment: the belt stack that strikes, the attack that goes with it (`GuardAttack`) and the **Footwork**. The Job answers when a scan finds enemies around and again for the enemy of a fight (`GuardSpecializationProfile.armament`); an Archer with neither sidearm nor a weapon to shoot with arrows has none. Code: `GuardSpecializationProfile.Armament`.

**Footwork**:
How a Guard moves in a fight: it walks after its enemy (the Guard, the Knight, an Archer that can only strike in Patrol or Roam mode), stands (the Archer in Guard mode), or stands and steps back from an enemy closer than 6 blocks to about 10, trying once per attack (the Archer that can shoot in Patrol or Roam mode; not while it only hits back). A Guard that does not walk after its enemy takes only enemies it can attack from where it is. Code: `GuardSpecializationProfile.Footwork`, `GuardBackOff`.

**Sidearm**:
A second weapon a Guard Job carries on its belt: for the Archer a weapon of the Guard (sword, axe, spear) under the same tier limit by skill. It is taken from the collect inventory when the belt has none, never ordered, and does not count for the Tools need. Its reach is the vanilla melee range or 2 blocks. Code: `GuardSpecializationProfile.sidearm`, `GuardSidearm`.

**Offhand gear**:
What a Guard Job holds in the offhand slot besides its weapon (the Knight's shield, the Archer's arrows): which items count, what is ordered, the count below which a supply is due (1 for plain arrows an Infinity bow does not use up) and the count it is filled to, which items are **special** and which problem bubble it raises. Fetched from the collect inventory or ordered at the Home Clerk, at most once an in-game hour (the hour ends early when the slot runs empty); a settler that holds none shows the bubble with the ordered item ("tool missing" for the shield, "no arrows" for the Archer) and works on. Special gear (every arrow but `minecraft:arrow`) is never ordered, is taken first, in exchange for the ordinary stack, and is used up before anything else comes into the slot. Code: `OffhandGear`, `GuardSpecializationProfile.offhandGear`, `GuardOffhand`, `ThoughtBubble.NO_ARROWS`.
_Avoid_: calling it a tool (no tier, no Tools need)

**Shield block**:
The chance per hit from the front that a Knight takes no damage: 25 % at skill 1 to 50 % at skill 100, by the effective level, rolled in `ShieldBlock` on the incoming damage. The shield wears as a player's, sounds and is raised for half a second. Vanilla's item blocking is switched off for settlers. Code: `ShieldBlock`, `GuardSpecializationProfile.blockChance`.
_Avoid_: relying on `LivingEntity.isBlocking` for a settler

**Protection**:
An enemy that goes for a civilian goes for a Knight instead: the nearest one of the civilian's settlement within 10 blocks of the civilian that sees the enemy, is within the enemy's follow range, is on duty and is no patient (`GuardRetreat.standsForOthers`). It hangs on vanilla's target change, so nothing scans for it. A goal-driven mob repeats that change while it hunts, so a Knight that arrives later takes it over, searched at most once a second per mob; a brain-driven mob (piglin, hoglin, zoglin) is redirected only when it picks. Code: `KnightProtection`, `GuardSpecializationProfile.protectsCivilians`.

**Guard Post**:
The JobBlock of the Guard: places `[1, 2, 2, 3, 3]`, recipe stone sword on top, barrel in the middle, planks around, default upgrade costs, a stone sword in its inventory when new, the Workers tab (with the mode button), the Storage tab and the Station Types tab (a shield unlocks the **Knight**, a bow the **Archer**). Its level is the skill cap of its Guards. Code: `ModBlocks.GUARD_POST`, `SettlementBlock.guard()` (`GuardPost`).
_Avoid_: Guard block

**Guard point**:
A **Work point** of a Guard Post, numbered by its place in the list (1 to 8, removing one closes the gap): the block a Guard stands on and the way it faces. Set with the Scroll of Assignment (any block that is no container; a container stays collect and drop-off inventory). A Guard that finds it out of reach (not a place to stand, or a path search ends short, once a day per point) skips it for that day, and the scroll outlines it red. Code: `GuardPosts.togglePoint`, `GuardPost.unreachable`, `JobPointsDisplay.GuardPoint`.
_Avoid_: POI in code, stand spot (the Clerk's)

**Guard mode**:
How the Guards of a Guard Post hold their ground: Guard, Patrol or Roam, one setting for the whole block, chosen with the mode button of its Workers tab and saved with the block (`GuardMode`, `GuardPost.mode`). Guard mode: each Guard picks a Guard point at 06:00 and again at 18:30, one no other Guard of the block holds if there is one, else any, saved per Guard on the block (`GuardPosts.pointOf`, `GuardPosts.period`). Patrol: each Guard starts at a random Guard point, walks them up by number and wraps (`GuardPosts.patrolPoint`). Roam: each Guard goes to a random other JobBlock of the settlement (`GuardPosts.roamStop`). Both wait 10 to 20 seconds at every stop; the stop and the wait of a Guard are kept in `GuardRoute`. Without usable points the Guard stands next to the Guard Post.
_Avoid_: Station type, shift

**Guard class**:
Every settler that holds a Job of the category Guard, also next to other Jobs. It does without the Entertainment and Guarded needs (`Need.waivedOnDuty`: both are met, the Needs tab shows one "On duty" row in their place), is on duty around the clock, wears armor as its Outfit and is never the partner of a Control trade. Code: `GuardDuty.holdsGuardJob`, `Needs.rowsFor`.
_Avoid_: Soldier-Class; asking for the Job `civmod:guard` where the category is meant

**Stop** (of a Guard):
Where a Guard stands still on duty: its Guard point, the point of its patrol, the JobBlock it roams to, or next to its Guard Post when it has none of these. It "stands at a stop" while it is on a step of its Guard Job that leads there (no meal, delivery, conversation, visit to the Doctor or walk for a weapon), is not Threatened and is within the step's reach plus 0.5 blocks. A fatigue break counts. Control trades and the rule against conversations read it. Code: `SettlerWork.standsAtGuardStop`, `GuardLoop.standsAtStop`, `GuardDuty.standsAtStop`.
_Avoid_: Round stop (the Bard's); taking the status `GUARDING` for it, which a walking Guard has too

**Guarded**:
A value from 0 to 10 and a need from tier 2 on (at least 2 / 5 / 5 / 10 for tiers 2 to 5), derived at each check and never stored. A connected Guard Post with at least one Guard on the job gives a place 2 inside its radius (20 to 60 blocks by level), or 5 within 10 blocks; the places are the settler's own bed and the JobBlock of each of its Jobs, and the best one counts. Numbers come from `civmod_guard_effects/rules.json`. Code: `Guarded`, `GuardedNeed`, `GuardEffectRules.GuardedRules`.
_Avoid_: Saving or caching it beyond one need check; reading "work place" as the Work place of the day; mixing it up with Control

**Control**:
A number of points on a settler, given by Guards. Each point adds 2 % to the work speed factor, added to the blessing, a speed boost and Entertainment. No cap. It counts for the calendar day it was given on and is 0 from 06:00; the day is saved with the points, so nothing runs at the day change. Not a need. Numbers come from `civmod_guard_effects/rules.json`. Code: `guard.Control` (saved with the settler), `GuardEffectRules.ControlRules`, `SettlerSpeed.speedFactor`.
_Avoid_: "Guarded" for it; reading `Control.points` without the day (use `pointsOn`)

**Trade** (Control trade):
What a Guard that stands at a Stop does once an in-game hour: it takes 0.5 Entertainment from the nearest eligible settler it sees and gives it 1 point of Control. It has 3 + 0.1 × effective level trades a day, reaches 5 + 0.1 × effective level blocks and trades at most twice a day with the same settler. Instant, with no sign, and never in catch-up. The day's trades are saved on the Guard. Code: `ControlTrades` (`searchNow`), `guard.GuardTrades`, `Entertainment.tradedAway`.
_Avoid_: `Entertainment.add` with a negative number (it would change the points of the day); a search per tick

**Round stop**:
One stop of the Bard's day round (11:00 to 17:30). The Bard picks a random settler at work (not a Bard, awake, not away), walks to within 3 blocks of it and, if at least one settler is within 8 blocks of the Bard when it arrives, plays for 600 game ticks (30 seconds): one scan at the start, +1 Entertainment times 1 + 1 % per Bard level, once per day however many Bards reach a settler (`Entertain.Cap.ROUND_STOP`, `Entertainment.roundDay`), and the Bard's EXP. An arrival that finds nobody plays nothing and does not use up the stop; three such tries in a row, or no settler at work, send the Bard back to the Stage for 1200 ticks. The Stage level is the number of stops a day; a round in progress ends at 17:30. The state of a day is not saved. Code: `ServiceRound`, `ServiceLoop.planRound`, `BardShow`.

**Sound center**:
The point around which the stage act is heard: the Stage block by default, or one block the player sets with the Scroll of Assignment (a right-click with a bound Stage; one per Stage, inside the settlement, at most 24 blocks from the Stage in 3D; a second click on it or a click on the Stage removes it; shown as a note block marker, removed when the block there is broken). Code: `SettlementBlock.soundCenter`, `JobAssignments.cycleSoundCenter`, `Stage.soundCenter`, `JobPointsDisplay.JobPoints`.

**Mission**:
A datapack-defined task a Mission Job settler leaves the settlement for (duration, difficulty, result: loot, Villagers or a map, `MapTarget`). Code: `Mission` in the `civmod:mission` datapack registry (`Missions`, files in `data/<namespace>/civmod/mission/`); arithmetic in `MissionRules`, outcome constants in `OutcomeRules` (`civmod_mission/outcome.json`). The loot missions of CivMod are Village Heist, Dungeon Raid, Abandoned Mineshaft, Shipwreck, Desert Pyramid, Jungle Temple and Pillager Outpost for the Adventurer, and Stronghold, Trial Chambers, Ancient City, Nether Fortress, Bastion and End City for the Treasure Hunter (the last three need a **Board upgrade**); the Archaeologian's digs are Desert Well, Warm and Cold Ocean Ruins, Pyramid Excavation and Trail Ruins (`loot_tables` of vanilla archaeology, `rolls_max` for 3 to 5 finds). The mission a settler reserved or is away on: `MissionTrip`; who takes which mission: `MissionPicks`.
_Avoid_: Quest, expedition

**Board upgrade**:
Something a Mission Board gets once, with a right click of its item, and keeps on the block item; missions naming it in `upgrade` are only offered there. CivMod has the Nether and the End Upgrade. Code: `BoardUpgrade` in the `civmod:board_upgrade` datapack registry (`BoardUpgrades`), `MissionBoardUpgrades` (use), `SettlementBlock.boardUpgrades()`, filtered in `MissionOffers`.
_Avoid_: JobBlock Upgrade (that raises the level), Clerk upgrade

**Map search**:
What a map mission does while its settler is away: it takes candidates ring by ring in the target's dimension, from the Mission Board's place there (`MapTarget.searchStart`) (biome samples, or the places of a structure's placement, `StructureCandidates`) until the target is there or the mission's quota is used up; one search at a time on the server, a time budget per tick, saved across restarts. It passes by the places the settlement was given maps to before (`MapMemory`, per map mission). Code: `MapSearches`, started and read by `MissionMaps`.

**Mission equipment**:
What a Mission Job settler takes on a mission: armour and one weapon lower the death chance and wear, provisions raise the success chance and are used up, a Totem of Undying saves it once. Code: `EquipmentRules` (datapack numbers, `civmod_mission/equipment.json`), `MissionOdds` (what the settler's things change about the chances, applied by `MissionRules.chances`), `MissionEquipment` (odds and wear), `MissionWeaponSupply` (fetching and ordering a sword), `MissionProvisions`, `MissionTotem`; the Archaeologian's brush is its job tool, not mission equipment: `MissionBrush` (needed, fetched or ordered, worn 1 per find), walking to the collect inventory in `MissionToolFetch`.
_Avoid_: Mission gear (armour counts as clothing, see the Guard)

**Villager mission**:
A Mission whose result is vanilla Villagers instead of loot: its `villagers` block (`Mission.Villagers`: count, Villager biome type, nitwit chance values) replaces `loot_tables` / `rolls` (a mission with both or neither fails to load). Each Villager is a nitwit with `MissionRules.nitwitChance` (the skill never changes the count). Villager missions are for the Adventurer (the Bard did them before it became a Service Job). On success they arrive as unemployed adults where the Adventurer reappears and follow it to the Mission Board (status "Bringing villagers", `JobStatus.BRINGING_VILLAGERS`; the Settler Shell starts the lead right after the return through `MissionLoop.leadingJob`, then it holds the evening; at most `MissionLoop.LEAD_TICKS`; not saved, after loading they stay vanilla Villagers where they are); during catch-up they arrive at the board. Every one keeps the mission's recommended level (`ModAttachments.MISSION_LEVEL`, read with `MissionVillagers.missionLevel`) for its conversion into a Settler. Code: `MissionVillagers` (`arrive`, `follow`, `release`), called from `MissionLoop`.
_Avoid_: Settler (a Villager is always a vanilla Villager entity), recruits

**Mission Offer**:
The missions a Mission Board offers today; the player marks the ones to be done. Each Mission Job of the board has its own share: the Adventurer the board level plus 1 per open Station Types slot without a Specialization; every unlocked Specialization as many as the board level (at most 30 on a level-5 board). Code: `MissionOffer` (entries + refill day) in `SettlementBlock.missionOffer()`, refilled and marked through `MissionOffers`; shares `MissionRules.quotas` (empty slots `StationTypes.emptySlots`), drawn by `MissionRules.refill`.
_Avoid_: Quest list, mission pool (the pool is all missions)

**Mission Assignment**:
A marked mission the player assigned to one settler of the board; it is **locked** for every other settler, and the lock outlives the assignee (death, leaving the board) until the player reassigns or unlocks it. Code: `MissionOffer.Entry.assignee()` / `locked()`, set through `MissionOffers.assign` / `unlock`; a reserved assigned mission: `MissionTrip.assigned()`.
_Avoid_: Reservation (a settler reserves the mission it picked)

## Logistics

**Clerk**:
The first Logistics Job: the settlement's storage (no food point since the Pantry, see **Pantry**). Code: `ModJobs.CLERK` on `ModBlocks.CLERK_BLOCK`, work loop `ClerkLoop` (stands on the stand spot of the day during its shift from its own early waking time (05:30–06:00, before any other settler wakes) to 18:30, `ClerkStorage.inShift`, `ClerkStorage.shiftStart`, `ClerkStorage.SHIFT_END`; `SettlerWork.dayTimes`).

**Clerk storage**:
The containers linked with the Scroll of Assignment (2 / 4 / 8 / 12 / 16 by level; the Clerk JobBlock has no slots of its own, `SettlementRules.clerkStorage`; extra ones after a downgrade are inactive, `ClerkStorage.activeStorage`). Code: `SettlementBlock.storage()`, linked through `JobAssignments.cycleClerkPoint`.
_Avoid_: warehouse (that is a Clerk JobBlock with Deliverymen)

**Storage terminal**:
The first tab ("Storage") of the settler window of a settler with the Clerk job: the Clerk's whole storage as one item list a player can take from and store into during the Clerk's shift. While a player has it open the Clerk's stock rule and surplus checks are paused. Code: `StorageTerminal` (menu state and packets), `StorageTabView` (client view), `ClerkTerminal` (viewers).
_Avoid_: chest GUI, inventory tab (that is the settler's own belt and pockets)

**Access rule**:
Without a working Clerk (no settler assigned, or outside the shift) only the 27 block slots are reachable; the linked storage only through a working Clerk at its counter. Hoppers and pipes see the 27 slots (the block's item capability). Code: `ClerkStorage.working`, `ClerkStorage.stock`.

**Stock**:
What a visitor reaches at one place under the access rule, seen as one list of slots; at a Clerk JobBlock counted by its **stock view** (own slots re-read on change, linked containers at most every 10 s, CivMod's own transactions written through, extraction checks the real container), elsewhere counted on every access. Code: `Stock` (built by `ClerkStorage.stock`), `ClerkStock` (stock view), `StockSummary`; `Stock.counter()` marks the whole storage of a working Clerk, where every take is a hand-out.

**Counter**:
Where a working Clerk serves: within 3 blocks of the stand spot of the day (or next to its JobBlock without spots). One customer at a time, service time by skill (`ClerkStorage.serviceTicks`); a hand-out gives the Clerk EXP. Code: `ClerkStorage.visit` (where a visitor walks), `ClerkCounter` (queue and hand-out), `SettlerWork.reachableVisit` (an unreachable counter offers only the block slots that day; the path is only checked within 16 blocks, further away a search is cut off by the follow range).

**Stand spot**:
A block a Clerk stands on, with a facing; up to 8 per Clerk JobBlock; one is picked each morning and at 12:00, never the same twice in a row. Code: `SettlementBlock.StandSpot`, `ClerkSpots.today`, saved as `SettlementBlock.spotOfDay()`.

**Relevant components**:
The short list of data components that make two stacks of one item different things (`RelevantComponents`: `potion_contents`, `enchantments` and `stored_enchantments`, open for addons through `register`; so an enchanted piece and a plain one are two kinds, and so are books of different enchantments). A stack's item plus its relevant components is an **item key** (`ItemKey`): the one identity patterns (output and grid cells), requests and their missing inputs, stock counts, holds, reservations, Delivery tasks, stock rules and the filter of a Delivery Slip use. A custom name, damage or lore is not on the list and does not matter. An exact pattern takes its grid cells through `ItemKeyIngredient` (`civmod:item_key`). A recipe pattern's own ingredient skips enchanted pieces and enchanted books (`ItemKey.enchanted`); only an exact item ingredient takes them. Tools, fuel and station types stay item-only. Code: `ItemKey`, `RelevantComponents`.
_Avoid_: Variant, NBT

**Stock rule**:
A Clerk's rule for one item (an item key: a potion type is a rule of its own) with the optional fields **Min**, **Max** and **Order** (0 = not set, "—") and a priority (−100…+100, higher first); one rule per item and Clerk, at least one of Min / Max, Min ≤ Max, Order only with Min (Min = Max is "exact", both set a band). 9 per JobBlock level and per **Ledger** in rows of 9 (`StockRule.slots(level, ledgers)`, `SettlementBlock.stockSlots()`), extra ones after a downgrade kept but inactive; locked rows show a lock icon. Requests (Min) are active only while a Clerk settler is on shift; checked every 30 s (staggered), right after a delivery into the Clerk and once per simulated hour in catch-up. Shown in the Clerk's "Stock" tab (`StockTab`, `StockTabView`; editor rows Min / Max / Order with − / text field / +, steps 1 / Shift 10 / Ctrl 64). Old saves: a Minimum rule's `amount` loads as Min. Code: `StockRule` (data, `target`, `withMin` / `withMax` clamp against each other), `StockRules` (edit, `check`, `checkSurplus`, `atMax`), saved in `SettlementBlock.stockRules()`.
_Avoid_: Threshold, mode, Minimum rule

**Ledger**:
An item that adds one row of 9 active stock rule slots to a Clerk JobBlock on right-click, at most 3 per block, used up (not in creative); kept on the dropped block item as the `civmod:ledgers` component. Code: `ModItems.LEDGER`, `block.Ledgers`, `JobBlockEntity.getLedgers()`, `SettlementBlock.ledgers()`.

**Min**:
A stock rule's lower bound: when the stock (plus results in delivery) falls below it, the rule opens one request; without Min the rule never requests.

**Max**:
A stock rule's cap: collecting jobs whose Home Clerk holds ≥ Max of the item leave it out of their rolls (the dropped item, Silk Touch / Fortune considered; a type whose loot gives several items, like the Animal Farmer's cow, only when all of them are at Max; `ResourceCollectionProfile.dropped` / `droppedItems`, `ResourceCollectionProfile.leftOut`, `StockRules.atMax`) and pause when every main resource is excluded or at Max (`JobStatus.MAX_REACHED` / `NOTHING_TO_PRODUCE` / `ALL_EXCLUDED`, `WorkRules.pause`); the Found tab marks such an entry "Maximum reached at <Clerk>" (`FoundTabData.Entry.maxAt`). Stock above Max is **surplus**.

**Order**:
How much a request orders on top of Min: the **target stock** of a rule is min(Min + Order, Max); without Order it is Max, without Max it is Min (`StockRule.target`). The open request asks for target − stock − amount being crafted − amount in delivery on every check and is withdrawn at the target; the open request is the hysteresis, nothing else is saved.
_Avoid_: Request (that is the open order itself)

**Surplus**:
Stock above a rule's Max at a Clerk. At a Served Clerk it becomes a surplus task for the serving Warehouse's Deliverymen into the Warehouse's store, as far as the Warehouse is below its own Max for the item; a Warehouse itself, a Clerk without Warehouse or a Warehouse at its Max keeps it, the rule shows "Surplus: nowhere to go" (`StockRules.surplusNowhere`, `ClerkTabData.nowhere`). Checked with every rule check and in the Deliveryman's end-of-work sweep (`StockRules.checkSurplus`), no minimum amount. A surplus task is an input delivery whose `jobBlock` is its source Clerk (`DeliveryTask.surplus`, `Deliveries.setSurplus` / `freeSurplus`); Tasks tab: "Surplus: <Clerk> → <Warehouse>".

**Request**:
"Produce N more of item Y" for the settlement, with a priority and the Clerk to deliver to. A stock rule keeps at most one open (amount = target stock − stock − amount being crafted − amount in delivery); other sources post with priority 0, sub-requests inherit their parent's priority. Producers see them by priority and claim the part they can do in one round (`Request.Claim`); `amount()` is what is still open, `crafting()` what is claimed. Code: `Request` (data), `Requests` (`claimable`, `claim`, `release`, `releaseAll`, `finish`, `setMissing`, `post`, `withdraw`), saved in `Settlement.requests()`; status in the Clerk's Tasks tab via `ClerkTabData.tasks`, "No Craftsperson can make this" from `Producers.canMake`. A removed Clerk takes its rules' requests with it; other requests that deliver to it lose their target (own drop-off). "Missing" lists every missing base input for the whole open amount (`Request.missing`, a list). A request may carry an **enchanted** mark.
_Avoid_: Order, job, task

**Deliveryman**:
A Logistics Job that carries items between containers for its Warehouse; its places are on the Clerk JobBlock (1 / 2 / 4 / 6 / 8 by level, the `settlers` list of `civmod_job_blocks/deliveryman.json`). A Clerk never delivers itself. Automatic mode so far: it empties the drop-offs of Resource Collection Jobs into their Home Clerk's store and carries result and input deliveries. Code: `ModJobs.DELIVERYMAN`, work loop `DeliverymanLoop` (the Logistics category's second loop beside `ClerkLoop`; picks and batches Delivery tasks to the same store at its decision, walks from source to source – at a Clerk its Warehouse does not serve it picks up at the counter under the access rule, a hand-out for that Clerk – unloads as staff through the shell's delivery into `ClerkStorage.stock(…, true)`, status `JobStatus.COLLECTING` / `UNLOADING` / `STORAGE_FULL` / `NO_PICKUPS`, EXP per delivered stack). Its carry inventory is the job's buffer (`JobBuffer.room`; 9 stacks at skill level 1 to 27 at 100, `DeliverymanLoop.carryStacks`, `SettlerWork.carryStacks`). Catch-up moves at most the carry capacity per trip, trips by distance (`DeliverymanLoop.tripTicks`).
_Avoid_: Courier, porter, Clerk specialization

**Warehouse**:
A Clerk JobBlock with Deliverymen (or one that links Served Clerks); its Deliverymen work for it and for its Served Clerks and are their staff (direct access to the whole store, no counter, no working Clerk needed). A Warehouse without Deliverymen leaves its tasks at "No Deliveryman". Code: `Warehouses` (`hasDeliverymen`, `warehouseOf`, `handled`).
_Avoid_: Depot, storage (that is the Clerk storage)

**Served Clerk**:
A Clerk JobBlock linked to a Warehouse with the Scroll of Assignment (2 / 4 / 6 / 8 / 12 by level, `SettlementRules.servedClerks`; extra ones after a downgrade inactive, `Warehouses.activeServed`); at most one Warehouse per Served Clerk, never one with own Deliverymen, no chains. Code: `SettlementBlock.served()` on the Warehouse, linked through `Warehouses.link` (`Warehouses.LinkResult`), `Warehouses.servedBy`; shown with the scroll (`JobPointsDisplay.JobPoints.served`) and on the Clerk's Workers tab (`ClerkTabData.served` / `servedBy`).

**Home Clerk**:
The Clerk JobBlock a JobBlock belongs to: the nearest one of its settlement (a Clerk JobBlock is its own), stored and recomputed only when a Clerk JobBlock is placed or removed or a JobBlock is added. The Warehouse serving it handles the JobBlock's transports. Code: `SettlementBlock.homeClerk()`, set in `SettlementData.addBlock` / `removeBlock` through `Warehouses.assignHomeClerks`.

**Delivery task**:
One transport for a Warehouse's Deliverymen: a pickup (empty a drop-off into the Home Clerk, `DeliveryTask.pickup`), a result delivery (producer to requesting Clerk), an input delivery (store to a producer's collect inventory), a surplus task (Served Clerk to its Warehouse, see Surplus). Each task has an id (`DeliveryTask.id`); at most one open pickup per source; taken tasks are locked to one Deliveryman until done, released or the day ends. A pickup is created when a settler delivers into a drop-off that then holds a stack or is half full, by the end-of-work sweep, urgently on "Drop-off full"; none for a Clerk JobBlock drop-off; the job's tools stay in a drop-off that is its collect inventory too. A trip batches tasks to the same store (`Deliveries.destination`). Code: `DeliveryTask` (`DeliveryTask.Taker`, not saved; `carrier`, `carried`), `Deliveries` (`request`, `pick`, `batch`, `score`, `take`, `release`, `releaseAll`, `done`, `destination`, `warehouseOf`, `staff`), saved in `Settlement.deliveries()`; created by `Pickups` (`delivered`, `sweep`, `due`); shown in the Clerk's "Tasks" tab (`TasksTab`, `ClerkTabData.TaskRow`).
_Avoid_: Request (that is "produce more"), order, job

**Result delivery**:
A Delivery task for a producer's result: a Craftsperson on "Delivery: Deliveryman" (`SettlementBlock.byDeliveryman`, toggled in the JobBlock's Workers tab through `JobAssignments.toggleDelivery`) puts the result into its own drop-off and posts one (`Deliveries.postResult`; results of the same kind waiting at that drop-off for that Clerk share one task). Until it arrives it counts as in delivery for the requesting Clerk's stock rules (`Deliveries.inDelivery`), so nothing is produced twice. Routing (`Deliveries.destination`): the producer's Warehouse brings it straight to the requesting Clerk if it serves that Clerk, otherwise into the producer's Home Clerk, where it waits relayed (`DeliveryTask.Result.relayed`) for the requesting Clerk's Warehouse. Picked up it is carried (`Deliveries.carry`, `DeliveryTask.Result.carrier`, saved) until unloaded (`Deliveries.arrived`); nothing found at the source ends it, a dropped load (job removed, death) loses it (`Deliveries.dropCarried`); a removed requesting Clerk or producer takes it with it. Code: `DeliveryTask.Result`.
_Avoid_: Delivery (that is the Craftsperson delivering itself), shipment

**Input delivery**:
A Delivery task for a producer's inputs: a Craftsperson on "Delivery: Deliveryman" plans its round with every Clerk of the settlement as its Home Clerk's Deliverymen find it (staff at the Clerks their Warehouse handles, the counter under the access rule elsewhere) and posts one input delivery per store for what its collect inventory lacks, its Home Clerk first, then the others by distance (`Deliveries.postInput`, `DeliveryTask.Input`: items, collect inventory, carrier). The round waits (`Round.Phase.WAIT`, `Round.inputs`, status `JobStatus.WAITING_FOR_INPUTS`) while the settler works its next priority, and fetches everything at the collect inventory once they arrived. Taking it reserves its inputs at the store (`Deliveries.take`); the Deliveryman picks them up whole (`Deliveries.pickUpInput`; at a foreign Clerk's counter through `ClerkStorage.stock(…, dayTime, atCounter, task)`, a hand-out) and unloads them into the collect inventory, where they are done (`Deliveries.arrived`). A shortfall at pickup frees the task; a store short for an untaken one gives the round up with "Missing" (`ProducingLoop.inputsArrived`). A released round drops the ones not carried yet (`Deliveries.dropInputs`). Tasks tab: "<store> → <producer>".
_Avoid_: Request (that is "produce more"), fetching (that is the producer taking inputs itself)

**Reservation**:
An amount of an item in a Clerk's storage held for one Delivery task (so far an input delivery, reserved when a Deliveryman takes it) until pickup, cancel or end of day; everybody else sees stock minus reservations. A reservation holds while its task is locked to a Deliveryman on the day it was made, so releasing or finishing the task (`Deliveries.release`, `releaseAll`, `done`) or the end of the day releases it; not saved (like the lock). Customers, producers and other Deliverymen get a Stock without it (counts, slots and takes leave it out, from what the Stock reaches, so the block slots alone may show nothing of a reserved item); the task asking sees all. Picked up, it is consumed; a shortfall at extraction (or no valid reservation) puts back what was taken, releases it and frees the task for another try. Code: `Reservations` (`reserve`, `reserved`, `pickUp` → `Reservations.Pickup`, `release`), `Reservations.Reservation` (item, count, task, day), kept per Clerk JobBlock in the `Settlement`; applied by `ClerkStorage.stock(…, task)` through `Stock.without`.
_Avoid_: Claim (that is a producer's share of a Request)

**Sub-request**:
A Request a producer posts for an input it cannot make itself (no checked pattern), at its parent's Clerk, with the parent's priority and `Request.parent` set. Posted by `SubRequests.post` while the producer plans a request (item and amount from the plan's missing list), only if a producer of the settlement can make the item (`Producers.canMake`), the parent chain is shorter than `CraftPlan.MAX_DEPTH` and the item is not on the parent chain; one child per parent and item. Any producer with a checked pattern claims it by priority. Withdrawing the parent withdraws it; the Tasks tab lists open ones indented under their main request.
_Avoid_: Order, dependency

**Enchanted (request mark)**:
The mark on a Request that asks for an enchanted piece, such as "Iron Pickaxe, enchanted" (`Request.mark`, `EnchantMark`: `NONE`, `FROM_PLAYER` for the box "enchanted" of a one-time order, `TIER_4` and `TIER_5` for a settler of that need tier; saved as `mark`). The request names the plain piece. `Request.fulfilledBy(stored)` says whether a stored piece fulfils it: the same item and relevant components besides the enchantments, with at least one enchantment that is not a curse. A pattern producer never serves a marked request (`Request.servedByPattern` is false); only a Job with an **Own step** that claims it does, so without an Enchanter the request waits and the Tasks tab says "Missing: an Enchanter" (`Producers.canServe`). The mark also decides how many books a piece gets (`EnchantPieceNumbers`). Code: `EnchantMark.ofPlayerOrder`, `EnchantMark.ofNeedTier`.
_Avoid_: Enchant order, enchant task

**Own step**:
A work step a Producing Job has of its own besides crafting from patterns: `ProducingProfile.ownStep()` returns an `OwnStep` (addon API) that says which requests it claims (`claims`), what one execution needs and makes (`plan`) and what it does without a request (`idle`). The Producing loop keeps the claim, fetching, work time, buffer, delivery, sub-requests, thought bubbles and catch-up around it. The Enchanter's is `EnchanterStep`, which hands a marked request to `PieceStep` and the book making to `BookStep`; a Job whose `craftsFromPatterns()` is false has no Patterns tab. Code: `OwnStep`, `OwnWork`, `Producers.canServe`.
_Avoid_: Custom recipe, hook

**Table offer provider**:
An addon's answer to "what does this enchanting table offer": `TableOfferProvider` (addon API; `declares(level, table)` and `offers`), registered with `CivModApi.registerOfferProvider`. The Enchanter asks `TableOffers`, which uses the first registered provider that declares the table and the rebuilt vanilla calculation (`VanillaOffers`: shelf sum, the NeoForge level event, the table's own enchantment choice) for every other table; a provider that throws is logged and skipped. The Enchanter takes the topmost offer that enchants something. Code: `TableOffers`, `OfferProvider`, `TableOffer`; the example addon's Study Table.
_Avoid_: Enchant hook

**Hold**:
An amount of an item in a Clerk's storage held for one holder (`ReservedFor`: a kind and an id; a request, a settler, a settler's luxury supply or a Delivery task): the delivered result of a sub-request waits for its parent request. Everybody else sees the stock minus holds (`ClerkStorage.stock`); the parent counts its hold into its plan and uses it up when it claims. A hold ends with its holder (a gone request) on the next read; not saved. Code: `Holds` (`hold`, `held`, `heldFor`, `consume`), made in `Requests.finish`. Not a Reservation (that belongs to a Delivery task).
_Avoid_: Reservation, claim

**Job picker**:
The window that opens when the scroll assigns a settler to a JobBlock: the block's Jobs with taken / places (full ones greyed out); a settler holds at most one Job per JobBlock, at most one Mission Job and at most one Job of the Guard category (`JobAssignments.AssignResult`). Code: `JobPicker` (payloads `Open` / `Choose`), `JobPickerScreen`; Jobs and places per JobBlock in `JobPlaces` (`JobPlaces.Line`; a Base Job and its Specializations share places), checked by `JobAssignments.check` before it opens and assigned through `SettlementWorld.assign` (`JobAssignments.assign(…, job)` plus the settler's job list; shared with automatic assignment); each assignee records its Job (`SettlementBlock.Assignee.job()`, the Clerk of a block: `SettlementBlock.assignee(ModJobs.CLERK.get())`). Places per level: the `settlers` list of `civmod_job_blocks/<job>.json` of the Base Job (`JobBlockSettlers.settlers`, missing → 1, at most `SettlementRules.MAX_SETTLERS`).

**Job switcher**:
The "⇄" of a job in the settler window's Jobs tab: lists the other Jobs unlocked at that job's JobBlock (`JobAssignments.switchOptions`, `SettlerInfo.JobState.switchTo`) and switches to one keeping the JobBlock link and the priority (`SettlerMenu.switchJob`, payload `SettlerMenu.SwitchJob`, `SettlementWorld.switchJob`, `Settler.replaceJob`); the work state at that JobBlock is forgotten like on any job switch. A Job sharing the settler's places always has room; one with own places (Deliveryman) needs a free one. A second Mission Job or Guard Job is not listed.
_Avoid_: re-assigning to change a Specialization

**Automatic assignment**:
A toggle per Job a JobBlock offers (icon button at the end of its Job line in the Workers tab, default off, old saves and the Mission Board included): when it is switched on and every morning at 06:00 (catch-up too, for settlers whose missed time contains that morning) jobless settlers of the settlement (Laborer only; loaded settlers) take that Job's free places, highest skill in the Job first, ties nearest to the JobBlock, until no place or candidate is left; never on other events, so a freed place stays free until the next morning. Players within 32 blocks see "<Name> is now a <Job>". Code: `AutoAssignment` (`setAuto`, `morning`, `catchUpMorning`, the 06:00 check in its server tick), `SettlementBlock.autoAssign()` (saved as `auto_assign`), `JobPlaces.Line.auto()`, the `WorkersTabData.Auto` payload (the Job and the wanted state; `WorkersTab.setAuto` applies it), after which `JobBlockMenu.resend()` sends the Workers tab again.
_Avoid_: auto-hire, auto-job

**Pantry**:
The JobBlock of the Tavern Host and the settlement's food point: food-only storage (27 / 36 / 45 / 54 / 63 slots by level, no linked containers). Settlers use the nearest Pantry with food; a working Tavern Host serves at the counter (queue, service time, EXP per hand-out, meal bonus 1 % per Tavern Host level, provisions without bonus), otherwise it is self-service. Code: `ModBlocks.PANTRY_BLOCK`, `ModJobs.TAVERN_HOST`, `ClerkStorage.isPantry`, `SettlementRules.storageSlots`.
_Avoid_: Clerk food point

**Inn**:
A Pantry with guest beds. A Tavern Host on shift draws visitors to it at three checks a day (06:00, 12:00, 18:00); how many depends on the reputation and the Pantry level, capped by the free guest beds. `maxInnsPerSettlement` limits how many Pantries count. Code: `Inns` (checks, catch-up), `InnRules` (datapack `civmod_inn/rules.json`), `InnState` in `Settlement.inn()`.
_Avoid_: Hotel, tavern recruitment

**Guest bed**:
A bed bound to a Pantry with the Scroll of Assignment, within the Tavern radius, at most 2 per Pantry level; the settlers' bed search never hands it out, and its POI ticket is taken so no Villager claims it. Code: `GuestBeds`, `InnState.guestBeds`, the filter in `SettlerBeds.freeBeds`, `SettlerBeds.takePoi`.

**Visitor**:
A Settler in a visitor state (`Settler.isVisitor`) who stays at an inn for 2 to 4 days; it is no member of a settlement and not homeless. The settlement keeps the record of its stay as a `Visit`; the entity is its body. It strolls by day, eats once at the Pantry in the evening and fetches up to three beers at its counter (standing, for free, no points), and sleeps in its guest bed at night, and takes part in the meeting check; it ticks no needs and no Job. Code: `Visit`, `Visitors`, `VisitorDay` (its day), `VisitorDrinks` (its beer), `VisitorStroll`, `SettlerSpawner.visitor`, origin channel `Channel.VISITOR`.
_Avoid_: Guest (a settler who sits in the Tavern evening), traveller

**Participation**:
The parts of work and settlement life a settler can be left out of, and the one answer to whether it takes part: Jobs (with the Laborer's help and missions), needs, counting towards the **Reputation**, the Tavern evening, foraging, damage, being targeted by mobs and being dismissed. It is asked per part; a visitor takes part in none (in the Tavern it still counts for the crowd, as a visitor), a **Child** in the needs only. The answer comes from the settler, or from the saved data alone where only its UUID is known. Features of the visit itself ask `Settler.isVisitor`. Code: `Participation`.

**Visitor marker**:
The small compass above the name tag of every visitor of an inn, so the player tells visitors from settlers. A synced flag of the settler (`Settler.hasVisitorMarker`) says who gets it: it is set when the settler becomes a visitor and cleared when it is hired. Unlike a thought bubble it shows within 16 blocks also while the visitor sleeps, and the client option "Show thought bubbles" does not hide it. Code: `Settler.VISITOR_MARKER`, `VisitorMarkerRenderer`.

**Visit**:
The settlement's record of one visitor's stay at an inn: the Pantry, the guest bed, the arrival check it leaves at, whether the player asked it to stay longer, its last meal and whether the meal sent it away. It is the truth about the stay; a visitor entity without a visit removes itself. In code and comments the record is a "visit" and "stay" only means how long it lasts. Code: `Visit`, `InnState.visits`.

**Visitor price / offer**:
What a visitor asks to join the settlement: an item and an amount that follow its trade (the favoured Job it is best in) and its level there. The files `civmod_visitor_prices/<job>.json` and the tag `civmod:visitor_price_default` give the item; paying it with a right-click hires the visitor (`Hiring`), and the same entity becomes a settler. Code: `VisitorOffer`, `VisitorPrices`, `Hiring`.

**Arrival check / slot**:
One of the three checks a day of an inn, numbered on the day clock (`InnSlots`); the length of a visit and every departure are counted in slots. `Inns.run` plays every slot that is due, live and as catch-up.

**Reputation**:
The share of met needs (bed, fire, food variety, favourite meal, Entertainment, Guarded, clothing, tools) over all settlers of a settlement, children left out (the checks wait until all are loaded); never shown, it only scales the arrivals of an inn. Code: `Reputation`, `NeedTally`.

**Food point**:
Every Pantry; settlers take food from the nearest one that has food (a Tavern Host from its own Pantry first). Code: `ClerkStorage.nearestFood` → `ClerkStorage.FoodPoint`.
_Avoid_: Clerk JobBlock as food point

## Producing

**Craftsperson**:
The first Producing Job: crafts requested items from its patterns at a crafting table. Code: `ModJobs.CRAFTSPERSON` on `ModBlocks.CRAFTSPERSON_BLOCK`, profile `CraftspersonProfile` (`crafting`, no filter: crafts everything), work loop `ProducingLoop` (the Producing category's loop for every `ProducingProfile`); job factor 0.3 and base EXP 2 in `civmod_jobs/craftsperson.json` (`Job.jobFactor`, `JobBalancing`). The example addon's Stonecutter (`civmod_example:stonecutter`, `stonecutting` at a stonecutter, job factor 1.2, unlocked by a stonecutter) is a Producing Specialization of it.

**Mechanic**:
The first built-in crafting Specialization of the Craftsperson: unlocked by a Crafter in a Station Types slot, works at a Crafter (`civmod:stations/mechanic`), `crafting` recipes in the domain `civmod:domains/redstone`, job factor 1.2 (four times the Craftsperson). Code: `ModJobs.MECHANIC`, profile `MechanicProfile`, `civmod_jobs/mechanic.json`.

**Smith**:
The crafting Specialization of the Craftsperson for metal: unlocked by a smithing table in a Station Types slot, works at a smithing table (`civmod:stations/smith`, the station of both its recipe types), `crafting` and `smithing` recipes in the domain `civmod:metals`; of `smithing` only `smithing_transform` (netherite upgrades keep the base item's components, `ProducingProfile.execute`), armor trims are no patterns (`PatternRecipes`). Job factor 0.3, raised to 1.2 by its Station Extra (`#minecraft:anvil` within 4 blocks; anvils do not wear); base EXP 2. Missing ingots stay "Missing: …" (no request to the Smelter). Code: `ModJobs.SMITH`, profile `SmithProfile`, `civmod_jobs/smith.json`.

**Smelter**:
The Producing Base Job of all furnace work: smelts requested items (`smelting`) at furnaces (`civmod:stations/smelter`), simulated in its buffer while the furnace shows its lit state. Works several furnaces in parallel, each with its own charge (`parallel_stations` [1, 2, 3, 4, 5] per JobBlock level in `civmod_jobs/smelter.json`, `ProducingProfile.parallelStations`), each one occupied; a furnace with an item in its input or output slot, or still burning on its own, is never used; fuel in its fuel slot is allowed and never touched (`Furnaces.isIdle`). Burns fuel from the JobBlock's fuel list (Fuel tab, default coal then charcoal; `ProducingProfile.fuel`, `Fuels`, `SettlementBlock.fuel`) with Remaining Heat; fuel is fetched like inputs, rests stay in the buffer (`CategoryLoop.keeps`); none in stock: job status and request name the one listed fuel ("Missing: 1× Coal"), with several or no listed fuels "Missing: Fuel" (`JobStatus.MISSING_FUEL`, `Request.Missing.ANY_FUEL`). Code: `ModJobs.SMELTER` on `ModBlocks.SMELTER_BLOCK`, profile `SmelterProfile.smelter()` (work time = cooking time ÷ 80 operations: level 20 = vanilla speed), base EXP 1, job factor 1.0. Its JobBlock has Station Types (slot 1: furnace) for the Cook and the Founder.

**Cook** / **Founder**:
The Smelter's Specializations: the Cook works `smoking` recipes at smokers (`civmod:stations/cook`), unlocked by a smoker; the Founder (`civmod:founder`) `blasting` recipes at blast furnaces (`civmod:stations/founder`), unlocked by a blast furnace. Everything else like the Smelter (parallel stations, fuel list of the JobBlock, Remaining Heat, station lock); job factor 1.0, base EXP 1, no station extra. Twice as fast as the Smelter through the station's vanilla cooking speed (2 for a smoker or blast furnace, `Furnaces.cookingSpeed`): work time and heat per item are the recipe's cooking time ÷ that speed, so fuel per item stays vanilla. Code: `ModJobs.COOK`, `ModJobs.FOUNDER`, profiles `SmelterProfile.cook()` / `founder()`, `civmod_jobs/cook.json` / `founder.json`.

**Charge**:
One execution a station of a Producing Job works at a time in the CRAFT phase; a Job with parallel stations runs one charge per station (`Round.charges`, `ProducingLoop.work`). Its inputs leave the buffer when it is done, so a station broken during a charge leaves them in the buffer.
_Avoid_: Batch

**Domain**:
The item tag a crafting Specialization is limited to (`ProducingProfile.domain`): a recipe belongs to it if any input has an alternative in the tag or its output is in the tag (paper through `minecraft:paper`, though sugar cane is no print material), so mixed recipes (a piston) fit several domains. Patterns outside it are filtered ("Outside this Job's domain", not checkable), and the chain resolution makes no intermediates outside it: they are taken from stock or reported "Missing". Code: `Patterns.filtered`.
_Avoid_: Material set, category

**Pattern**:
One of the 54 slots of a pattern library: a 3×3 grid and an output. Made from the output alone it follows a recipe of the profile's recipe types (tag ingredients flexible, arrows cycle the recipes making the item; crafting recipes keep their shape, others fill the cells in order; a `civmod:distinct_shapeless` recipe names concrete, different items instead of its tags); made from inputs it uses exactly those items. Every Producing Job unlocked at a JobBlock has its own library and Patterns tab (`SettlementBlock.Library`, `SettlementBlock.patterns(job)`); a settler works only its Job's library. A library whose Job is no longer unlocked is "locked" (`Patterns.locked`): kept, unusable, not editable. A pattern of a recipe type its Job no longer follows stays ("foreign") with its checkmark. A pattern the Job cannot use (locked, foreign or filtered) is "unusable", greyed out in the tab (`Patterns.unusable`, `PatternsTabData.unusable`); not to be confused with the job status Blocked. Code: `Pattern` (data), `Patterns` (edit, `inputs`, `usable`, all per Job), `PatternRecipes` (recipe lookup); GUI via `PatternsTab` (one per Job, `JobBlockMenu.patternJobs`), data `PatternsTabData`.
_Avoid_: Recipe (a pattern follows one), blueprint

**Always produce**:
A checked pattern worked without a request, the Producing loop's lowest priority (only while no request has a checked pattern at the Job): such patterns take turns from the slot after the one worked last (`Workplace.alwaysSlot`, not saved), each round up to its "Produce at once" crafts; output to the Home Clerk. A pattern at the Home Clerk's Max or without inputs passes its turn, no error status, no claim; a failed round skips its pattern for 30 s (`Workplace.alwaysSkips`). Input deliveries of such a round reserve nothing (`DeliveryTask.Input.reserved`), and it gives way while waiting for them if a request appears. Code: `Pattern.always`, `Pattern.atOnce`, `Patterns.toggleAlways`, `Patterns.setAtOnce`, `ProducingLoop.alwaysRound`, `Round.always`.

**Pattern layout**:
How the pattern editor lays out a pattern, one per recipe type: crafting the 3×3 grid, stonecutting and the furnaces one input with the station icon left of it, smithing three slots (template, base, addition), innate recipes a read-only row of inputs; a modded type gets one input if each of its recipes has one ingredient, else the grid. The saved pattern always keeps 9 cells, short layouts use the first 1 or 3. Code: `PatternLayout` (recipe type, `Kind`, station item; `PatternLayout.of`, `PatternLayout.innate`), `PatternLayout.Kind` (`GRID`, `SINGLE`, `SMITHING`, `ROW`; `cells()`).
_Avoid_: Recipe shape, grid type

**Innate recipe**:
A Job-only recipe of the type `civmod:job_crafting` that players cannot craft: every Producing Job named in its `jobs` knows it, in the first library slots by recipe id, locked (only the checkmark toggles), counting towards the checkmark limit; domain and filters do not apply. May name a tool (fetched onto the belt, worn per execution) and a station; without them only that recipe is skipped and marked in the Patterns tab ("Needs Shears"). May have `drops` instead of a `result` (see **Drops**). Code: `JobCraftingRecipe` (API, `ModRecipes.JOB_CRAFTING`), `InnateRecipes` (per Job, tool / station lines), `Pattern.innate`, `Patterns.syncInnate` (layout on use and datapack reload, `InnateRecipeEvents`), `Patterns.setNeeds` / `PatternsTabData.needs`; recipe viewers: `ClientInnateRecipes`, the "Job Recipes" categories in `compat/jei` and `compat/rei`. For a Resource Collection Job named in `jobs` the recipe instead joins the roll: optional `requires` (an entity type, or a block with optional state, that the scan must have found; `ResourceCollectionProfile.count`) and `weight` (default 1, times the count of `requires` in the scan, against `ResourceCollectionProfile.weight` of the found types; `CollectionRecipes.Offer`); while offered it is an own Found tab entry (type = recipe id, exclusion and Max apply, greyed out "Needs: Bucket" without its input); the settler fetches the inputs from its collect inventory onto the belt like a tool, uses one per ingredient and collects the result (no tool wear, no double drop). Code: `CollectionRecipes`, `JobCraftingRecipe.Requirement`, `InnateRecipes.collecting`; recipes `recipe/animal_farmer/` (milk, mushroom stew), `recipe/beekeeper/` (honey bottle).
_Avoid_: Built-in pattern, Job recipe (in code)

**Fletcher**:
The crafting Specialization of the Craftsperson for bows, arrows and string goods: unlocked by a fletching table, works at a fletching table (`civmod:stations/fletcher`), `crafting` recipes in the domain `civmod:domains/fletching`; innate recipes wool → 2 string (tool `#c:tools/shear`) and gravel → flint. Job factor 0.3, raised to 1.2 by its Station Extra (`minecraft:target` within 4 blocks); base EXP 2. Code: `ModJobs.FLETCHER`, profile `DomainProfile.fletcher()`, `civmod_jobs/fletcher.json`, `recipe/fletcher/`.

**Stonemason**:
The crafting Specialization of the Craftsperson for stone: unlocked by a stonecutter (like the example addon's Stonecutter: one item, both Jobs), `stonecutting` recipes at a stonecutter (`civmod:stations/stonemason`, the main type) and `crafting` recipes at a crafting table nearby (`civmod:stations/craftsperson`), both in the domain `civmod:domains/stone`; no innate recipe. Job factor 0.3, raised to 1.2 by its Station Extra (`minecraft:grindstone` within 4 blocks); base EXP 2. Code: `ModJobs.STONEMASON`, profile `DomainProfile.stonemason()`, `civmod_jobs/stonemason.json`.

**Dyer**:
The crafting Specialization of the Craftsperson for dyes and dyed blocks: unlocked by a loom, works at a loom (`civmod:stations/dyer`), `crafting` recipes in the domain `civmod:domains/dye`; innate recipe dyed wool (`civmod:dyed_wool`) → white wool at a water cauldron (`civmod:stations/water_cauldron`). Job factor 0.3, raised to 1.2 by its Station Extra (`minecraft:water_cauldron` within 4 blocks); base EXP 2. Code: `ModJobs.DYER`, profile `DomainProfile.dyer()`, `civmod_jobs/dyer.json`, `recipe/dyer/`.

**Carpenter**:
The crafting Specialization of the Craftsperson for wood: unlocked by a stripped oak log, works at the Craftsperson's crafting table (`civmod:stations/craftsperson`), `crafting` recipes in the domain `civmod:domains/wood`; no innate recipe. Job factor 1.2 from the start, no Station Extra; base EXP 2. Code: `ModJobs.CARPENTER`, profile `DomainProfile.carpenter()`, `civmod_jobs/carpenter.json`.

**Printer**:
The crafting Specialization of the Craftsperson for paper and books: unlocked by a lectern, works at the Craftsperson's crafting table (`civmod:stations/craftsperson`), `crafting` recipes in the domain `civmod:domains/print`; no innate recipe. Job factor 1.2 from the start, no Station Extra; base EXP 2. Code: `ModJobs.PRINTER`, profile `DomainProfile.printer()`, `civmod_jobs/printer.json`.

**Alchemist**:
The Specialization of the Craftsperson for potions: unlocked by a brewing stand, works at brewing stands (`civmod:stations/alchemist`), no fuel and no innate recipe. Its recipes are every recipe of the type `minecraft:brewing` in the recipe manager, modded mixes included. A pattern has two inputs, the ingredient first and the potion second, and one output; the potion is part of the item identity (`ItemKey`). One brewing round takes the vanilla 400 ticks at level 20. Job factor 0.5, base EXP 2, hunger 0.5, no Station Extra. Code: `ModJobs.ALCHEMIST`, profile `AlchemistProfile`, layout `PatternLayout.Kind.BREWING`.

**Drops**:
The optional `drops` field of an innate recipe of a Producing Job: weighted outcomes (`DropOutcome`: `weight`, `min_level`, a list of stacks that may be empty), listed in the recipe or named as a **Drop pool** by id. Each execution draws one outcome among those whose `min_level` is at most the settler's effective skill; an outcome stays in the draw at higher levels. A recipe with `drops` cannot serve a request (the result is not known beforehand): `ProducingLoop.requestable` leaves it out of the request pick, it runs only as an "Always produce" pattern and ignores the Max rule; its drawn stacks are delivered together with the round's item (`Round.drawn`). Without `result` the pattern's icon is the first stack any outcome gives (`DropPools.representative`). Code: `Drops`, `DropOutcome` (API), `DropDraw` (pure draw over a `RandomSource`), `DropPools.draw`, `ProducingLoop.made`, `InnateRecipes.drops`; recipe viewers show chance and level (`InnateRecipeLayout.dropLines`).
_Avoid_: Loot table, drop pool entry (that is the NPC farming `JobDrops`, files in `civmod_job_drops`)

**Drop pool**:
A shared set of `drops` outcomes, the file `data/<namespace>/civmod_drop_pools/<name>.json` with id `<namespace>:<name>`. The files of all packs with one id are merged (outcomes added, lowest pack first) and synced to the clients (`DropPools.Sync`, `ClientDropPools`) for the recipe viewers. The Sifter's pool is `civmod:sifter`. Code: `DropPools` (reload listener), `DropPools.script` (tests script the draw).

**Sifter**:
The Specialization of the Craftsperson for sand and gravel: unlocked by a hopper, works at a hopper (`civmod:stations/sifter`); innate recipes only (`recipe/sifter/`: sand, red sand and gravel, each 1 block in, `drops` from the pool `civmod:sifter`, tool `#minecraft:shovels`, 1 durability per sifted block). Profile: `InnateProfile.sifter()` (no player pattern passes its domain). Job factor 1.0, base EXP 2, hunger 0.5. Runs only through "Always produce". Code: `ModJobs.SIFTER`, `recipe/sifter/`, `civmod_drop_pools/sifter.json`.

**Composter**:
The Specialization of the Craftsperson for plant waste: unlocked by a composter, works at a composter (`civmod:stations/composter`); one innate recipe (`recipe/composter/bone_meal.json`) whose input is the custom ingredient `civmod:compostable` (any item with the `compostable` component, one per execution) and whose tool is `#minecraft:hoes`. Each item adds its compost chance (`CompostChances`, in hundredths of a point) to the rest points of the JobBlock (`CompostPoints`, saved as `rest_points` in the Job's library); 7 points make 1 bone meal and the hoe wears by 1 per bone meal. A round delivers only what it made and reopens the rest of its claim (`Requests.finish` with `delivered`). Job factor 1.0, base EXP 2, hunger 0.5. Code: `ModJobs.COMPOSTER`, `ComposterProfile`, `CompostableIngredient`, `ProducingProfile.execute` with `RestPoints`, `ProducingProfile.toolWear`.

**Crusher**:
A Specialization of the Craftsperson that works innate recipes only: unlocked by a grindstone, works at a grindstone (`civmod:stations/crusher`), no tool. Nine recipes: stone → cobblestone, cobblestone → gravel, gravel → sand, any terracotta (`#minecraft:terracotta`) → red sand, clay block → 4 clay balls, glowstone → 4 glowstone dust, and the extras sandstone → 4 sand, red sandstone → 4 red sand, deepslate → cobbled deepslate. Job factor 1.0, base EXP 2, hunger 0.5, no Station Extra. Code: `ModJobs.CRUSHER`, profile `InnateProfile.crusher()`, `recipe/crusher/` (the six `base_` files come first by id and get the checkmarks of a new Crusher, the three `extra_` files follow).

**Concrete Mixer**:
A Specialization of the Craftsperson that works innate recipes only: unlocked by a water bucket, works at a water cauldron (the Dyer's `civmod:stations/water_cauldron`, the water is not used up), no tool. Sixteen recipes, one concrete powder → one concrete per colour, written by `runData` (`ConcreteMixerRecipes`, `src/generated/resources/data/civmod/recipe/concrete_mixer/`). Job factor 1.0, base EXP 2, hunger 0.5, no Station Extra; concrete powder crafting stays with the Dyer. Code: `ModJobs.CONCRETE_MIXER`, profile `InnateProfile.concreteMixer()`.

**Bottler**:
A Specialization of the Craftsperson that works innate recipes only: unlocked by a cauldron, main station the union tag `civmod:stations/bottler` (water cauldron, lava cauldron, dragon egg), no tool. Three recipes in `recipe/bottler/`, each naming its own station: bucket → water bucket (`civmod:stations/water_cauldron`, the water stays), bucket → lava bucket at a lava cauldron (`civmod:stations/lava_cauldron`, `station_after` makes it an empty cauldron) and glass bottle → dragon's breath at a placed dragon egg (`civmod:stations/dragon_egg`, never used up). Job factor 1.0, base EXP 2, hunger 0.5, no Station Extra. Code: `ModJobs.BOTTLER`, profile `InnateProfile.bottler()`.

**station_after**:
An optional field of an innate recipe (`JobCraftingRecipe.stationAfter`): the block state that replaces the station block after every execution (a lava cauldron becomes an empty cauldron). The Producing loop sets it in `craftOne` at the station the execution was worked at and makes the Workplace forget its cached station searches (`Workplace.forgetRecipeStations`), so the recipe is skipped at once when no station is left.

**Innate-only profile**:
The profile of a Job with innate recipes only (`InnateProfile`): `crafting` as its single recipe type, one station, and the domain `civmod:domains/none`, an item tag nobody is in, so no pattern a player makes from a crafting recipe is usable. Innate recipes ignore the domain.

**Checkmark**:
A pattern the producer works; 6 + 1 per 5 levels of the settler's effective skill by default (`ProducingProfile.checkLimit`, `Patterns.checkLimit`), per library; with several settlers in the Job at the JobBlock the highest one counts (each reports its own, `Patterns.enforceLimit(…, settler, limit)`, kept per library and saved as `workers`). Only usable checked patterns count against the limit (`Patterns.usable`); foreign ones keep their checkmark outside it. A new pattern is checked automatically while one is free and the profile can use it; at the limit it stays unchecked with the state line "A <Job> masters only <n> recipes at once – choose which to check.". When the limit drops, the last usable checked patterns in list order lose theirs (`Patterns.enforceLimit`) with the state line "<n> checkmarks removed". The state line is one transient notice (`SettlementBlock.Notice`, `PatternsTabData.notice`), ended by the next edit of the library (put, toggle, clear).

**Metal**:
Item tag `civmod:metals` (ingots, nuggets, raw materials, metal blocks), the Smith's domain; the Craftsperson crafts metal too. Code: `Patterns.METALS`, `Patterns.isMetal`. Filters of a profile in general: `Patterns.filtered`, `Patterns.uncheckFiltered` (a filtered pattern loses its checkmark at every decision and tab sync), `PatternsTabData.filtered()`.


**Round**:
One claimed part of one request: claim what fits the buffer, fetch inputs (collect inventory, then the posting Clerk; on "Delivery: Deliveryman" wait for input deliveries into the collect inventory first), craft intermediates and the item, deliver (on "Delivery: Deliveryman" into its own drop-off with a Result delivery). Code: `Round`, kept in the job's Workplace (`Workplace.round`), run by `ProducingLoop`, planned by `CraftPlan` (chain resolution with own patterns; `CraftPlan.most` sizes the claim).

**Station**:
The work place of a Producing Job, named per recipe type by a block tag (`ProducingProfile.station`, by convention `<namespace>:stations/<job>`): the main recipe type's station is set with the scroll (up to 8, one per day) or the nearest one within 16 blocks of the JobBlock inside the border; other recipe types use their nearest station. A Job with parallel stations (`parallel_stations`) also works further stations of the main type, from the scroll points or the nearest ones (`ProducingLoop.stations`).
_Avoid_: Workbench (the JobBlock is none)

**Station Extra**:
A block near a Job's station of the day that replaces its base job factor (the Smith's anvil: 0.3 → 1.2); named per Job in `station_extras` of `civmod_jobs/<job>.json` (`{ blocks (id, list or #tag), radius (cube, 1–8), job_factor }`), the highest matching factor counts, none: the Job's own `job_factor`. Read once when the station of the day is chosen and kept for that day (not saved: read again after loading). Not a bonus multiplier: the biome bonuses act on top. Any Job may name them; they take effect where the job factor counts (Producing Jobs). Code: `StationExtra` (entry and codec, in `JobBalancing.stationExtras`), `StationExtras.jobFactor`, kept per day in `Workplace.jobFactor`, read by `SettlerWork.jobFactor`.
_Avoid_: Work aid, workshop tool (collides with tools)

**Occupied**:
A work place a settler has chosen for the day: no other settler uses it that day; while the settler actually works there, players cannot open its GUI ("In use by <name>"). Breaking it stays allowed; the settler then picks a new free one. Code: `OccupiedPlaces` (kept in the `Settlement`, not saved), chosen in `Workplace.workPlaceOfDay`, status `JobStatus.NO_FREE_WORK_PLACE`, player side `WorkPlaceLock` with `CategoryLoop.usesTarget` / `CategoryLoop.usesPlace` (further parallel stations with a running charge) / `SettlerWork.worksAt`, addon hook `ResourceCollectionProfile.autoSearch(level, jobBlock, free)`.
_Avoid_: Claim (a claim is part of a request, see Round), reserved (stock reservations)

**Remaining Heat**:
The burn time a furnace of the Smelter keeps from fuel already burnt, used by its next charge so no fuel is wasted (one coal = 8 items, also over 8 single-item charges). Kept on the furnace's block entity (lost when the furnace is broken), in ticks of vanilla burn time. Code: attachment `ModAttachments.REMAINING_HEAT`, paid in `Furnaces.pay` (heat per execution: the recipe's cooking time ÷ the station's vanilla cooking speed, `Furnaces.heatOf`), planned in `ProducingLoop.fuelNeed`.
_Avoid_: Batch, leftover fuel

## Population

**Villager conversion**:
Turning a vanilla Villager inside a settlement border into a Settler of that settlement: an item of `civmod:conversion_primer` (default water bottle, which becomes a glass bottle) or a splash water bottle makes it Receptive; an item of `civmod:conversion_food` (default bread) then starts the conversion if the feeding checks pass (in order: baby, outside every border, `maxSettlersPerSettlement` reached counting Settlers and running conversions, no Free bed; a refusal shakes the head, names the reason in the action bar and uses up nothing). Feeding reserves a Free bed (`Settlement.bedReservations()`, through `SettlementData.reserveBed`); the Villager shakes for 5 minutes of world time (`ModAttachments.CONVERSION`, synced; completes on its first tick after loading). At the end the reserved bed (else another Free bed) goes to the new Settler: random skin, empty inventory, an origin (the Villager's custom name is kept, otherwise a name is rolled), every Job rolled from the mission level (`VillagerConversion.rollLevel`; nitwits and Villagers without one start at level 1). Without a bed or with the settlement dissolved it fails (stays a Villager, items used up); a Villager that dies frees its reservation. Code: `VillagerConversion`.
_Avoid_: Curing (that is the zombie villager), recruiting

**Receptive**:
The 60 s window after the conversion primer in which a Villager takes the conversion food; without it the food is vanilla (trading). Code: `ModAttachments.RECEPTIVE_UNTIL` (not saved), `VillagerConversion.isReceptive`.

**Free bed**:
A bed inside the settlement border that no Settler owns, no Villager conversion has reserved and is no player's respawn bed; a bed a Villager holds counts as free (Settlers before Villagers: the Settler takes it and the Villager forgets its home). Used by Settlers claiming a bed and by the Villager conversion. Code: `SettlerBeds.freeBeds`, claimed with `SettlerBeds.claim`.

**Origin**:
The past of a settler: gender, rolled name (first name and surname), the place it comes from, an upbringing, a turning point, a reason for coming and who took it in. Only ids, name parts and the rescuer are saved; the texts are built from language keys (`OriginText`), and the settler's name is a translatable text. Rolled once when the settler arrives, by `Origins` (one entry point per way of arriving) from the data of the settler's race (`RaceDefinition`, loaded by `OriginData` from `civmod_races`, `civmod_origin_tables` and `civmod_first_names`). Settlers from before the origins and hand-built test settlers have none. Code: `SettlerOrigin`, `Settler.getPast().origin()`.
_Avoid_: Backstory, background

**Arrival channel**:
One way a settler comes in: starting settlers, the Priest's pilgrims, a converted Villager, a Villager a mission brought, a spawn egg (a born child has no channel: `Origins.assignBorn`). It decides where the place comes from, which reasons fit and whether the founder took the settler in. Code: `Channel` (a key that the reason entries of a race name, plus a place rule).
_Avoid_: Source, spawn type

**Origin place**:
The real region a settler comes from: the nearest biome of a biome type of its race, told as a compass direction and days of walking, never as coordinates (`Place`, `PlaceHit`, `Compass`). A settlement looks the places up once after its founding, one biome type per tick, without loading chunks (`OriginPlaces`), and keeps them in `Settlement.origins()` (`SettlementOrigins`). A biome type without a hit drops out of the choice; with no hit at all the settler comes "from far away".

**Rescuer**:
The player who took a settler in: id, name when it happened and the settler day (`Rescuer`). For every settlement channel it is the founder of the settlement, the player who placed its Center Block (`SettlementOrigins.founder`, recorded in `SettlementWorld`); a Center Block placed by a command, a structure or a dispenser has no founder, and the spawn egg has none. Settlers' origin records show it and nothing more; the settlement's founder record is also who manages the settlement (see **Member**).
_Avoid_: Owner

**Member** / **Stranger**:
A player who manages a settlement, or not (spec #490). A member is the founder (the `Rescuer` in `Settlement.origins().founder()`, the only thing stored), every player in the founder's team (looked up when the player acts, so the settlement follows the founder into a new team), every operator (permission level game masters; creative mode gives nothing), and every fake player; in a settlement without a founder everybody is one. A stranger is everyone else: may look, help the settlers, and cannot change anything. Teams come from a `TeamSource` (vanilla scoreboard teams; other mods add theirs with `Ownership.addTeamSource`). A stranger cannot break the Center Block, other JobBlocks, Settlement Lanterns or a Gravestone of the settlement's settlers (`ProtectedBlocks`, a refusal is an action bar message). The operator command `/civmod settlement founder <player>` sets a new founder for the settlement whose zone the sender stands in. Code: `Ownership` (`mayManage`, `mayManageOrTell`, `founderName`, `appoint`), package `com.gilfort.civmod.ownership`.
_Avoid_: Owner, "owns" for a settlement; a team check outside `Ownership`

**Diary**:
The list of first-person entries a settler keeps, at most 20 (`Chronicle.CAP`), written on events only, such as its arrival, the loss of its settlement, the parts of its origin it has told, the confirmation of its talent, a birth, a revival and joining a settlement. An entry is a type id, a list of text parameters and the **Settlement day** it was written on, if any (`DiaryEntry`); the words are built from the type (`DiaryEntryType`, registry `civmod:diary_entry_type`) when somebody reads it. Joining a settlement writes an entry that says how long it has existed: for a hired visitor and for a homeless settler that is taken in. A full diary drops its oldest entry that is not permanent; the arrival entry is permanent. Origin lines are "before arrival" entries: the Chronicle tab lists them under "Before day X". Addons write through `CivModApi.addDiaryEntry`. Code: `Diary` (the writes), `Chronicle`, `ModDiaryEntryTypes`.
_Avoid_: Journal, log

**Chronicle**:
The story of a settler: its diary plus the marks that must outlive the entries, which origin lines it has told, whether its talent is confirmed, the last day its story chance was used up and the founding day its diary counts from. Saved with the settler as one `Chronicle` value, so it can move to another settler as a whole. Shown in the Chronicle tab of the settler window (`ChronicleTabView`, `SettlerInfo.Person`). The list of a settlement is the **Settlement Chronicle**, a different thing.

**Settlement day**:
The day number a settlement counts: its founding is Day 1 (`DayClock.settlementDay`). The founding day is a day of the settler clock, kept by the settlement (`Settlement.foundingDay`, `SettlementHistory`); one saved before it was kept takes the day it is first loaded. A settler counts from the settlement it last joined (`Chronicle.foundingDay`), also while homeless, until another takes it in. An entry keeps its number once written, and an event worked out in catch-up carries the day it happened (`SettlerWork.eventDay`). A settler that was never in a settlement shows no number. Diary and grave use it.
_Avoid_: World day (the clock's own count, which windows and corpses run on)

**Settlement Chronicle**:
The list of a settlement's milestones since its founding, read in the **Administrator window** and dated by the **Settlement day** of the event: third-person lines of the settlement, not a settler's diary. A line is an entry type id, a list of text parameters and the day (`SettlementEntry`; type `SettlementEntryType`, registry `civmod:settlement_entry_type`). Written on events only and silently, kept without a limit, listed by day; it goes when the settlement dissolves. The founding writes the first line, naming the player who placed the Center Block if one did. Every arrival (starter, recruit, converted Villager, hired visitor, homeless settler taken in), birth, growing up, death (also on a mission) and revival writes a line; the settler's own `eventDay` dates it, so what happens in catch-up carries the missed day, and a recruit from a Priest's missed prayer is dated through `SettlerWork.onDay`. Addons write through `CivModApi.addSettlementEntry`. Achievements (first masterwork, level 100, first successful mission) are written once per settler and Job; the settler remembers which (`SettlerPast.Achievement`). Code: `SettlementChronicle` (the writes), `SettlementAchievements`, `ModSettlementEntryTypes`, `SettlementHistory`.
_Avoid_: Chronicle (that is the settler's), history, log

**Talent**:
The Jobs a settler's upbringing favours: the upbringing's one or two Base Jobs, or for a settler born here the one Job inherited from a parent, and every Job under them through `parent`. A favoured Job gives extra EXP (`talent_bonus_percent` in `civmod_skill/levels.json`, default 25), the same live and in catch-up. The first level-up in a favoured Job confirms the talent: the flag in the `Chronicle`, a diary entry, a thought bubble; until then the window shows nothing. A disliked Job is text only. Every skill EXP goes through `Talent.gainExp`, which also adds the bonus of the **Education level**; the fraction a bonus leaves is kept per skill (`SettlerSkills.Skill.carry`). Automatic assignment prefers a talented settler among equal skill levels. Code: `Talent`.
_Avoid_: Gift, aptitude

**Talk**:
A player's Shift + right-click with an empty hand on a settler (`PlayerTalk`): the settler turns its head, greets, shows the speech bubble and says one line in chat to that player only. A settler that shows the story bubble tells one untold story aspect, picked at random, and writes it into the diary; every other talk, also a second one on the same day, is small talk: one topic family picked at random with equal chance among those that apply (the weather in a good or bad mood, the settlement from its own bed, fire and food needs, the time of day, and its job with the status when the job waits); a homeless settler has no settlement and no job topic, a settler without a job no job topic. A visitor of an inn tells its price and one origin part in every talk. A sleeping settler does not talk: the click opens the window. The first talk of a day per settler gives 0.5 Entertainment (`Entertainment.talkedToPlayer`, own mark `playerTalkDay`). The told lines belong to the settler, not to a player.
_Avoid_: Conversation (that is between two settlers)

**Surname type**:
One rule a race has to make a surname: `patronymic` (men only), `matronymic` (women only), `trade`, `place`, `trait`, `clan` or `none`, each with a weight in the race's data. A type that has nothing to offer a settler (wrong gender, no place, no entries) drops out; with none left the settler has no surname. Code: `SurnameType`, `RaceDefinition.SurnameRule`.

## Handbook

**Handbook**:
The in-game book "The Settler's Handbook", a Modonomicon book `civmod:handbook`; Modonomicon is optional, so without it there is no book. Generated by `./gradlew runData`, never edited by hand: code in `datagen/handbook` (`HandbookDatagen` wires the providers, `HandbookBook` is the book, one `HandbookChapter` subclass per chapter), output in `src/generated/resources` (`data/civmod/modonomicon/`, texts in `assets/civmod_handbook/lang/en_us.json`). Chapter = Modonomicon category, shown as a node map; entry = node (id `civmod:<chapter>/<entry>`, saved with the reading progress); an entry's parents are its lock ("read the one before"). Numbers in the texts come from constants and config defaults.
_Avoid_: Guide, manual, wiki, tutorial book
