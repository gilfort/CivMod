# CivMod addon API – Guard Jobs

A Guard Job holds a post. CivMod runs the loop for every Job of the Guard category: its settlers stand at the guard point of the half day, or next to their Guard Post, around the clock. Read [getting-started.md](getting-started.md) first.

CivMod's Jobs of this category are the Guard and its Specializations, the Knight and the Archer. A settler holds at most one Job of the category: the job picker refuses a second one and the job switcher does not offer it. The loop also fights: the weapons, the enemies and the loot are described below and need no hook; the gear tiers decide which weapons and armor a Guard may use and orders, and a pack sorts modded gear into tiers with item tags (see "Gear tiers" below).

The weapons and the fight described below are those of the Guard, and of every addon Job of the category. CivMod's Archer shoots a bow with the arrows of its offhand slot instead; `guard.range_blocks` in `civmod_jobs/archer.json` (1 to 64, default 24) sets how far it looks and shoots, and has no effect on a melee Job.

CivMod's Knight also differs from the loop below in a few points, which an addon cannot set yet. It holds a shield in the offhand slot, fetched from the collect inventory or ordered from the Home Clerk; without one it fights on and shows the "tool missing" bubble with a shield. It blocks a hit from the front with a chance of 25 % at skill 1 up to 50 % at skill 100. It walks 30 % slower than the Guard and retreats below 35 % health instead of 50 %.

## The profile

`GuardProfile` has no hook yet. A Guard Job declares it, or any profile of its own that extends it:

```java
public static final DeferredHolder<Job, Job> WATCHMAN = JOBS.register("watchman", () -> Job.builder(JobCategory.GUARD)
        .icon(WATCHMAN_POST_ITEM)
        .bubbleIcon(() -> Items.IRON_SWORD)
        .hungerFactor(1.0)
        .baseExp(1)
        .profile(() -> GuardProfile.DEFAULT)
        .build());
```

A profile of another category fails at start-up with a message that names both categories, like every profile. `GuardProfile` is `@ApiStatus.Experimental` like the rest of the API; a hook added later is a `default` method, so a profile written today keeps working.

## What the loop does for every Guard Job

- **Around the clock.** A settler that holds a Job of the Guard category has no end of work and no bedtime. The Schedule never sends it to the Tavern, to the evening rest or to bed, and a night that is skipped with a bed does not put it to bed. It eats from the food point like every settler, so hunger works as usual.
- **Where it stands.** The JobBlock is its Guard Post. The Guard Post's work points are its guard points (set with the Scroll of Assignment, up to 8, each with a facing). Each Guard picks one at 06:00 and again at 18:30, one that no other Guard of the same post holds if there is one, and stands on it facing the way it was set. A point that is no place to stand, or that a path search finds out of reach (checked once a day per point), is skipped for the day. Without usable points the Guard stands next to the JobBlock.
- **Mode.** The Guard Post window has a mode button: Guard, Patrol or Roam, for all Guards of the block. In Guard mode each Guard holds one guard point per half day, as above. In Patrol mode each Guard starts at a random guard point (several may start at the same one), walks the points up by number, wraps from the last to the first and waits 10 to 20 seconds at each; a point it cannot reach is skipped for the day. In Roam mode each Guard on its own walks to a random other JobBlock of the settlement and waits 10 to 20 seconds there; a JobBlock a path search finds out of reach is left out for the day. In every mode the Guard scans, fights and chases as described below, and goes back to its route afterwards. A mode changed in the window applies after a running fight.
- **Breaks.** The shared fatigue sits the Guard down on the spot for 20 to 45 seconds now and then, only while it stands at its post.
- **Needs.** A Guard claims a bed of its own, which meets the bed need, and never lies in it. Its Entertainment need counts as met. The other needs apply as usual.
- **EXP.** The Job's `baseExp` times the level of the Guard Post for every in-game hour on duty: 24 hours a day. Catch-up pays the whole missed time the same way, nights included, although a catch-up run simulates only the 14 awake hours of each day. A kill pays half the killed mob's max health for every level of the Guard Post; `guard.kill_exp_per_health` in `civmod_jobs/<job>.json` changes the half (a number from 0 to 100), and `base_exp` there changes the duty EXP as for every Job.
- **Weapons.** The Guard fights with the sword, axe or spear of its belt with the highest rating (vanilla attack damage times attack speed, so an iron sword beats a stone axe) among those its skill allows; one that meets what its skill requires goes first (see "Gear tiers"). The rating counts the damage an enchantment adds against every target (Sharpness), not damage with a condition on the target (Smite, Bane of Arthropods). They are found by the item tags `#minecraft:swords`, `#minecraft:axes` and `#minecraft:spears`, so a modded weapon counts when its mod tags it; mace and trident do not count. Without a weapon the Guard fights no one, shows the "tool missing" bubble and orders one through the tool supply, like a Lumberjack without an axe.
- **Enemies.** Every mob with the vanilla `Enemy` interface, and every angry `NeutralMob` whoever provoked it; a calm neutral mob never, and one that belongs to somebody (a tamed wolf) never. The entity type tag `civmod:guard_ignores` (empty by default) lists mobs that a pack or an addon wants left alone.
- **The fight.** Every 20 ticks (staggered by the settler's id) a Guard looks for the nearest enemy within 16 blocks that it sees (vanilla line of sight) and can reach by a path; a flying mob or one on an island is skipped. A scan runs at most one path search: a mob it fails to reach is left alone for 5 seconds and the next scan tries the next one. It chases it without limit inside the border of its settlement and at most 24 blocks past it, then lets it go and walks back to its post. A hit does the weapon's vanilla damage with its enchantments, plus one point for every 25 levels of the Guard's skill, comes every `20 / attack speed` ticks of the weapon and wears the weapon of the belt. Enchantments act through the vanilla helpers (Sharpness, Smite, Bane of Arthropods, Fire Aspect, Knockback, and modded ones built on the same effect components); there is no sweeping attack. A mob that is hit fights back and hurts the Guard.
- **Loot.** What a mob drops for a Guard's kill goes into the job buffer, as far as it has room, with Looting counted. A mob that dies of the Guard's Thorns, or burns to death while vanilla still credits the Guard with it (Fire Aspect), is its kill too. The Guard takes the buffer to its drop-off point (the Guard Post's storage by default) at about 80 % full and once when the half day changes; never in the middle of a fight. Loot that does not fit falls to the ground. Catch-up simulates no fights.

## The JobBlock

A Guard Job needs a JobBlock from `CivModApi.jobBlock`, with the files every JobBlock needs (see [service.md](service.md#register-a-service-job)): blockstate, model, item, recipe, loot table, `civmod_job_blocks/<job>.json` with the Guards per level, and the lang keys `block.<namespace>.<block>`, `job.<namespace>.<job>`, `job.<namespace>.<job>.indefinite` and `<namespace>.scroll.work_place.<job>`. The window has the Workers tab (with the mode button) and the Storage tab, and the Station Types tab once the Job has a Specialization.

## Gear tiers

Weapons, armor and tools get one tier from 0 to 4 (`ToolTiers.tier`), checked in this order: the item tag `civmod:gear_tier/0` to `/4` on the item; for a tool, the `#incorrect_for_*_tool` tag of its tool component; the repair material of its `repairable` component, looked up in the item tags `civmod:material_tier/0` to `/4`; otherwise tier 1. Vanilla swords, axes, spears and armor ship in the `gear_tier` tags (wood, gold and leather 0, stone, copper and chain 1, iron 2, diamond 3, netherite 4). A pack puts a modded weapon or piece of armor into one `gear_tier` tag, or a repair material into one `material_tier` tag (`#c:ingots/steel` into `material_tier/3` makes every steel item that is repaired with it tier 3).

The tool staircase uses the tier for a Guard like for a Lumberjack or Miner: skill 1 to 20 allows up to tier 1 and requires nothing, 21 to 40 requires tier 1 and allows tier 2, 41 to 60 requires tier 2 and allows tier 3, 61 to 80 requires an enchanted tier 3 and allows tier 4, from 81 an enchanted tier 4. A weapon above the allowed tier is ignored and a Guard that lacks a weapon of the required tier orders the highest tier it may use. A piece of armor is an item of the vanilla armor tag of its slot (`#minecraft:head_armor` and so on) or of a `gear_tier` tag. A Guard wears armor in place of clothing: its clothing need counts when every slot holds armor of the tier its need asks, it orders the missing pieces from its Home Clerk like any settler orders clothing, and the enchanted tiers stay manual. Armor wears with every hit the Guard takes, and its enchantments protect a Guard of any race.

## Tests

`GearTierGameTests` covers the tier rule and the bands, `GuardArmorGameTests` the armor and the weapon of the staircase, `GuardEnchantmentGameTests` the enchantments on weapon and armor. `GuardCombatGameTests` covers the numbers of a hit and of a kill, the enemy rules, the fight (a zombie in range, behind a wall, the chase limit), the weapon and its order, the wear, the kill EXP, the loot and the delivery, the mode change after a fight and the break that an enemy ends. `GuardBenchmarkGameTests` holds the Guard benchmark (`benchmark_guards`, run on request). `GuardGameTests` in the repository covers the Guard Post, the window and the mode, the guard points and their numbers, the pick at 06:00 and 18:30, standing at the point, the unreachable point, the missing sleep, the break, the bed and Entertainment needs, the duty EXP live and in catch-up, and the broken Guard Post.
