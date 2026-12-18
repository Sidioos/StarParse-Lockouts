# StarParse — Lockouts fork

Modified build of [Ixale's StarParse](https://github.com/Ixale/StarParse), based on [jedi95's
`r2` source release](https://github.com/jedi95/StarParse) (the build that fixed combats splitting when a player dies and is revived).

## Changes in this fork

### 1. Character Lockouts tab

A new **Lockouts** tab in the main window shows operation lockouts for every character seen in
your combat logs, in the style of BARAS's character lockouts view.

- **Scans combat logs automatically** (from StarParse's configured log directory) the first time
  the tab is opened; the **Refresh** button re-scans new/changed logs.
- **Matrix layout**: characters down the side, operations across the top. Each cell contains a
  segmented bar per locked difficulty, filled up to the furthest boss killed in the current
  lockout window.
- **Combat styles & server**: beneath each character name, the combat style(s) seen in combat logs
  and the source server are shown (for example `Assassin / Marauder · Satele Shan`). Characters
  that have only used one combat style so far show that style alone; the second style appears
  once it is seen in a log. Source servers are read from the server ID in the log's first line
  (e.g. `he3001` = Satele Shan, `he3000` = Star Forge), so same-named characters on different
  servers get separate rows. Since `he1`
  logs omit `DisciplineChanged`, styles on that server are inferred from the character's
  class recharge ability (Channel Hatred, Meditation, Recuperate, Seethe, Recharge and
  Reload) together with style-specific abilities; if only a class buff is present, the
  base class is shown instead.
- **Difficulty toggles**: `SM` (Story), `VM` (Veteran), `NiM` (Master). Clicking one isolates that
  difficulty (filtering out the other two); click the isolated toggle again to show all three.
- **Server filter**: the **All Servers** menu next to **Show all** lists only servers detected
  with characters in the log cache. Like the SM/VM/NiM toggles, selecting a server isolates it
  (filtering out the others); selecting the isolated server again restores all servers.
- **Sorting**: click **CHARACTER** to sort alphabetically (click again to reverse); click any
  operation header to sort by that operation's lockout progress (full first, click again for
  empty first).
- **Renamed characters:** logs are matched by the character's stable in-game ID, so after a
  rename the lockouts, styles, and history appear once under the most recently seen name
  instead of as separate rows.
- **Show all** displays every character found in the logs, not just those with an active
  lockout. **Search** filters by character, server, operation, or combat style. Searching a
  combat style also matches its opposite-faction mirror (for example Assassin <-> Shadow),
  except on server `he1` where only the exact combat styles are matched. 
- **Reset rules** match BARAS:
  - Story Mode: daily at 12:00 UTC.
  - Veteran/Master: weekly on Tuesday at 12:00 UTC.
  - The reset bar at the bottom of the Lockouts tab displays each reset time in the timezone selected in StarParse's **Settings -> Timezone**; lockout bar tooltips also show UTC alongside that timezone.
- Hovering a bar shows the locked bosses and the remaining reset time.
- Operations included: Eternity Vault, Karagga's Palace, Explosive Conflict, Terror From Beyond,
  Scum and Villainy, The Dread Fortress, The Dread Palace, The Ravagers, Temple of Sacrifice,
  Gods from the Machine, Dxun, R-4 Anomaly, and Children of Nul.
- Kill detection uses encounter definitions derived from
  [BARAS](https://github.com/baras-app/baras) (`lockout-catalog.tsv`, regenerated with
  `tools/gen_catalog.py` from BARAS's `core/definitions/encounters/operations/*.toml`).
- Scans are cached in `starparse-lockouts.cache` beside StarParse so subsequent refreshes are
  fast; only new or changed log files are re-parsed.
- **Public Test Server (`he605`) retention:** PTS characters not seen in the last 7 days are
  automatically removed from the cache, and PTS logs whose last activity is older than 7 days
  are ignored rather than added.

### 2. Death/revive combat boundary fix

The parser now uses the player's health on the `Revived` log line:

- **Revived at full health** → the combat is closed at the death timestamp (out-of-combat
  respawn).
- **Revived at partial health** (e.g. an in-combat battle rez at ~25% HP) → the same combat
  continues across the death.

## Build

The project is the original Maven layout (`starparse-shared`, `starparse-client`), Java 26 +
JavaFX 26. A Maven build can be attempted, but this fork's jar was built directly with `javac`
against the libs bundled in the r2 release (Maven Central had not been used/tested for this
source):

```bash
export JDK_HOME=/path/to/jdk-26
export STARPARSE_LIBS=/path/to/StarParse/app/libs
bash tools/build.sh build
# -> build/starparse-client.jar
```

Notes:

- Source files are Windows-1252 (`-encoding windows-1252`), including some existing upstream
  string literals.
- `starparse-client/src/main/resources` has the JavaFX FXML/CSS and `lockout-catalog.tsv`.

## Running

Download the ready-to-run `StarParse-Lockouts.zip` from the repository's **Releases** page and
run `StarParse.exe`. The zip is the upstream r2 runtime with the modified `app/starparse-client.jar`.

To update an existing StarParse r2 installation instead, back up `app/starparse-client.jar` and
replace it with the jar built above.

## Credits

- **StarParse** by Ixale; source baseline from
  [jedi95/StarParse r2](https://github.com/jedi95/StarParse/releases).
- **BARAS** encounter/lockout definitions (MIT):
  [github.com/baras-app/baras](https://github.com/baras-app/baras).

## Disclaimer

Fan-made modification. Not affiliated with, endorsed by, or connected to Electronic Arts Inc.,
Broadsword Online Games Inc., or Lucasfilm Ltd. Star Wars: The Old Republic and all related
properties are trademarks of Lucasfilm Ltd. and/or Electronic Arts Inc.
