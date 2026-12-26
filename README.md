# Module-Shop: Eco (`module_shop_eco`) v3.0.0

Official standalone economy & profession addon for **Module-Shop 2.1.0+** (NeoForge 1.21.1), built strictly against the MIT-licensed **Module-Shop Public API 1.9.0** with zero `modid` conflicts and zero internal class coupling.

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
- **Native Shop UI Integration (Public API 1.9.0)**:
  - Embedded **Professions & Treasury** sidebar page (`ShopModules.registerPage` + `AddonPage`)
  - **Eco Overview Home Card** on Player Home (`HomeWidgets.register`)
  - Admin **Profession Specialization Config Screen** (`AdminExtensions.registerAdminAction`)
- **Idempotent Legacy Eco 2.8.1 Save Migration (`LegacyEcoMigrator`)**:
  - Automatically probes `data/module_shop_eco_data.dat` -> `data/module_shop_data.dat` -> `data/module_shop.dat` strictly read-only and migrates `treasury`, `blackMarket`, `accounts.<uuid>.career`, and `mallPool[].supplyMode` into independent `data/module_shop_eco.dat` without ever modifying legacy files

## Commands
- `/shopeco status` (or `/eco status`) — View treasury, market health, black market status, and personal profession/focus overview
- `/shopeco focus toggle` — Toggle Focus Boost for specialty shipping
- `/shopeco treasury add <amount> | set <amount>` *(OP 2)*
- `/shopeco focus set <player> <amount>` *(OP 2)*
- `/shopeco prof addxp <player> <profId> <amount>` *(OP 2)*
- `/shopeco bind_cook` *(OP 2)* — Bind/unbind targeted block as Chef cooking block
- `/shopeco supply <entryId> <static|player_pool|system_sink>` *(OP 2)*
- `/shopeco reload` *(OP 2)* — Reload `professions.json` & `quality_rules.json`
- `/shopeco migrate [force]` *(OP 2)* — Run/re-run read-only migration from legacy Eco 2.8.1 saves (`module_shop_eco_data.dat` / `module_shop_data.dat` / `module_shop.dat`)

## Building
Place `module_shop-2.1.0-api.jar` into `libs/` (or pass `-Pmodule_shop_api_jar=/path/to/module_shop-2.1.0-api.jar`) and run:
```bash
./gradlew test jar
```
Output jar: `build/libs/Module-Shop-Eco-3.0.0-for-NeoForge-1.21.1.jar`.
