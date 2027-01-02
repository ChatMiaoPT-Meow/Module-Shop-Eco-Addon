# Module-Shop: Eco (`module_shop_eco`) v3.0.1 (NeoForge 26.3)

Official standalone economy & profession addon ([`ChatMiaoPT-Meow/Module-Shop-Eco-Addon`](https://github.com/ChatMiaoPT-Meow/Module-Shop-Eco-Addon)) for **Module-Shop 2.1.0+** (Minecraft 1.21.1 / NeoForge 21.1.248), built strictly against the MIT-licensed **Module-Shop Public API 1.9.0** with zero `modid` conflicts and zero internal class coupling.

## Requirements
- **Minecraft** `1.21.1` / **NeoForge** `21.1.248` (`[21.1,21.2)`)
- **Module-Shop** `2.1.0+` (both client & server)
- **AtomLib** `0.4.0+` *(client optional/required for Liquid Glass Skija UI; dedicated servers never load client classes)*

## Features
- **Closed-Loop Official Treasury (`ShopTreasury`) & Market Engine (`EcoPricing`, `ClearingHouse`)**:
  - Integral batch ask pricing for `PLAYER_POOL` mall shelves (zero split-order arbitrage)
  - Black-market warehouse cap & daily decay / zero-stock scarcity climb
  - Hard 0.82 bid-to-ask anti-arbitrage clamp (including intraday buyback re-clamping)
  - Treasury safety reserve floor protection + one-way FX exchange triple cap
- **Zero-Hard-Dependency Quality Evaluator (`QualityEvaluator`)**:
  - Rejects burnt/failed dishes, plain water bottles, empty enchanted books, and empty plates
  - Evaluates mod-native data components dynamically via `BuiltInRegistries.DATA_COMPONENT_TYPE` + `NbtOps`
- **8 Free-Choice Professions & Daily Focus System (`ProfessionManager`, `ProfessionBehaviorListeners`)**:
  - Combat, Enchanting, Brewing, Farming, Cooking, Fishing (always active) + Bartending, Archmage (auto-detected)
  - Anti-exploit guards: real survival player guard, placed-block LRU tracker, cooking menu high-water-mark baseline, entity & block allowlists
- **Apple WWDC25 Liquid Glass UI (Public API 1.9.0)**:
  - Embedded **Professions & Treasury** workbench page (`ShopModules.registerPage` + `AddonPage`) using Tier 4 `ShopTheme.contentStage` + `stageCard`, `8u` concentric grid, `V2.footInStage`, and 4-weight typography
  - Adaptive `SMALL` / `MEDIUM` / `LARGE` **Eco & Professions Home Widget** (`HomeWidgets.register` + `HomeWidgetKit`) with pure glass chrome and WCAG AA adaptive contrast
  - Admin **Profession Specialization Config Screen** (`AdminExtensions.registerAdminAction`) with Tier 5 `ShopTheme.dialogPanel` and full-capsule `V2.button` controls
- **Automatic Lossless Legacy Eco 2.8.x Migration (`LegacyEcoMigrator`)**:
  - Strictly read-only migration probing `data/module_shop_eco_data.dat` -> `data/module_shop_data.dat` -> `data/module_shop.dat` and idempotently importing `treasury`, `blackMarket`, `accounts.<uuid>.career`, and `mallPool[].supplyMode` into independent `data/module_shop_eco.dat` without ever modifying legacy files

## Commands
- `/shopeco status` (or `/eco status`) — View treasury, market health, black market status, and personal profession/focus overview
- `/shopeco focus toggle` — Toggle Focus Boost for specialty shipping
- `/shopeco treasury add <amount> | set <amount>` *(OP 2)*
- `/shopeco focus set <player> <amount>` *(OP 2)*
- `/shopeco prof addxp <player> <profId> <amount>` *(OP 2)*
- `/shopeco bind_cook` *(OP 2)* — Bind/unbind targeted block as Chef cooking block
- `/shopeco supply <entryId> <static|player_pool|system_sink>` *(OP 2)*
- `/shopeco reload` *(OP 2)* — Reload `professions.json` & `quality_rules.json`
- `/shopeco migrate [force]` *(OP 2)* — Run/re-run read-only migration from legacy Eco `2.8.x` saves (`module_shop_eco_data.dat` / `module_shop_data.dat` / `module_shop.dat`)

## Building
Place `module_shop-2.1.0-api.jar` into `libs/` (or pass `-Pmodule_shop_api_jar=/path/to/module_shop-2.1.0-api.jar`) and run:
```bash
./gradlew --no-configuration-cache clean check jar verifyAtomLibInput
```
Output jar: `build/libs/Module-Shop-Eco-3.0.1-for-NeoForge-26.3.jar`.
