# LettuceGames

Minigames plugin for the Lettuce MC Games server (Paper 26.3). It recreates mcmanhunt.com modes with every setting unlocked.

**Modes:** Random Items Challenge, Death Swap, Block Shuffle, Manhunt, Hitman, Speedrun, Chaos Survival, Bingo, Death Shuffle, Survival Games, Cops and Robbers, One in the Chamber, Zombies, Football, Baseball, Hide and Seek, Party Games

**Current version:** 2.66.0

## Building

Needs JDK 25 (Paper 26.x). The Gradle wrapper is included:

    ./gradlew build

The jar lands in `build/libs/LettuceGames-<version>.jar`. When you change something, bump `version` in both `build.gradle.kts` and `src/main/resources/plugin.yml`.

Releases before this repo were compiled against hand-written API stubs, because the build box couldn't reach Maven. This Gradle setup is new and hasn't been run yet. If the `paper-api` version in `build.gradle.kts` doesn't resolve, set it to whatever your server runs.

## Layout

- `src/main/java/xyz/foldedlettuce/lettucegames/`: all the code
  - `HideAndSeek`, `HideAndSeekListener`: Hide and Seek disguises, solid blocks, seeker hits and the block picker
  - `LettuceGames`: main class, commands, lobby items
  - `Match`: one running game (every mode's logic lives here)
  - `Mode`, `Setting`, `GameSettings`: modes, every setting and default, and per-mode values
  - `Bingo`, `Death`, `OpSource`: the Bingo card engine, Death Shuffle deaths, and OP loot sources
  - `GameListener`, `HuntListener`, `DeathSwapListener`, `TwistListener`, `BingoListener`: event handling
  - `Menus`, `Party`, `PartyManager`, `Presets`, `Stats`, `MapPool`, `ChunkWork`, `ItemPool`: everything else
- `src/main/resources/config.yml`: default config (item pool, OP loot, block lists, Bingo tasks, structures)
- `extras/`: the TAB proxy config and ServerSelectorX lobby menu that go with the Games server

## Advancements

Advancements earned during a game are announced to that game's chat only. To keep them out of Discord, set
`MinecraftPlayerAchievementMessage` > `Enabled: false` in the Games server's `plugins/DiscordSRV/messages.yml`.

## Victory dragon

Winners ride an ender dragon when a match ends, steering by looking, and it smashes through the map.
Tune or turn it off under `victory-dragon` in `config.yml`.

## Game modes

Right-click the mode button to go down the list, left-click to go up (same on the leaderboard book).

**Menu style.** The admin menu (`/gadmin`, slot 3) switches everyone between two layouts, saved as `menu-style` in config.yml.
`classic` is the original settings menu with Settings/Twists/Teams tabs. `new` adds a Game Hub (the hotbar comparator opens it)
with the current game, Settings, Twists, Teams, Map Size, Presets, Leaderboards, Randomize, Sit Out, Ready and Party in one
screen, and a Game Picker grid sorted by type (click the game card in the hub) with a Surprise Me button. The old tabs are still
what Settings/Twists/Teams open, with a back button to the hub.

**Game Shuffle.** `/p shuffle [on|off]` (or the music disc in the game menus, leader only, not mid-game) makes every start pick a
random game instead of the selected one, never the same game twice in a row. The picked game uses its own saved settings, and
team or role picks are cleared. `shuffle-excluded-modes` in config.yml leaves modes out of the roll. Resets when parties are
switched on or off.

**Floating leaderboards.** With `leaderboard-dynamic: true` (default) each hologram in `leaderboard-holograms` keeps its place
but shows the stat that fits the picked game. Wins, win %, best streak, kills and best kills become, for example, Fastest Run
(Speedrun), Fastest Dragon and Blocks Broken (Chaos), Touchdowns and Passing Yards (Football), Runs and Home Runs (Baseball),
Hiders Found and Survived (Hide and Seek), Stars (Party Games), and Highest Round and Headshots (Zombies). The `/lb` menu tabs
follow the same lists.
Bingo, Hitman and Death Shuffle are archived via `disabled-modes` in `config.yml`.

## Stats

Every mode records to `/stats` and the leaderboards. Zombies is co-op, so it has no wins (its kills stay out of the overall
kill totals) and has a Highest Round board. Hide and Seek counts hiders found as kills, plus games survived as a
hider and taunts. Football practice and Zombies games where a round was skipped don't count.

## Commands

`/p` (ready up, settings and parties, `/p help`), `/pc`, `/track`, `/spec`, `/specmode`, `/leave`, `/blacklist`, `/pick`, `/skip`, `/bingocard`, `/football` (`/fb`), `/stats`, `/leaderboard`, `/voteafk`, `/votelock`, `/gadmin`

`/lg help` (admin; `lettucegames.superadmin` can use the view and stop commands without duty, everything else needs /duty, which in a game takes `/duty override`): `setlobby`, `list`, `end`, `sitout`, `reload`, `pool`, `maps`, `sg`, `cr`, `oitc`, `hs`, `zombies`, `football`, `baseball`, `partygames`, `memory`, `hologram`, `dropface`

## Permissions

| Permission | Default | Gives |
|---|---|---|
| `lettucegames.admin` | op | `/lg` commands |
| `lettucegames.superadmin` | nobody, grant by hand | `/gadmin` menu and settings locking |
| `lettucegames.build` | op | Building in creative outside games (waiting area, map editing) |

Admins (`admin` or `superadmin`) and invited helpers can build while inside a map open for editing (Survival Games, Cops
and Robbers, One in the Chamber, Hide and Seek, Zombies, Football, Baseball). Only while they're in that map they also get
`worldedit.*`, `/gms` `/gmc` `/gma` `/gmsp` (the `essentials.gamemode` nodes) and that map's `/lg` setup commands (held as
`lettucegames.edit`, never grant it by hand). Helpers can't open, join, remove, invite or end anything. Invite with
`/lg sg|cr|oitc|hs|zombies|football|baseball invite <player>`. An invite lasts until they're uninvited, disconnect or the map is
saved. `/leave` exits the map.

## Cops and Robbers

One robber reaching an escape point wins for the robbers. Cops win if time runs out or every robber is eliminated.
Pick the Blue team to volunteer as cop. Chests keep whatever the map put in them. The Bow Damage setting (default One shot) makes any
arrow from the other team kill. Cops also get a Baton, a stick with Knockback III.

Prisons are set up with the Survival Games map tools, and `/lg cr` is the same command as `/lg sg`:

1. Put the world folder in the server's main directory, then `/lg cr edit <folder>`
2. `/lg cr middle` and `/lg cr size <blocks>`
3. `/lg cr spawn` in each cell
4. `/lg cr cop` where cops start
5. `/lg cr escape` at each way out
6. `/lg cr save`

`spawn`, `cop` and `escape` each take `list`, `tp <#>` and `delete <#>` to fix one spot (`undo` and `clear` still work).
No blocks can be broken during a Cops and Robbers game.

### Prison features

Old prison maps ran their doors, stairs and alarms from datapacks or command blocks, which don't load in a game copy.
LettuceGames does those itself:

| Command | What it does |
|---|---|
| `/lg cr escape radius <blocks>` | How close a robber has to get to an escape point (default 2.5) |
| `/lg cr pad from`, then `/lg cr pad to [staff\|cops\|all]` | Teleport pad: stepping on the first spot sends you to the second. `staff` = cops and robbers with clearance, `cops` = cops only. Pads on a gold block are always cops only |
| `/lg cr wall [list\|tp <#>\|delete <#>\|undo\|clear]` | Prison wall corners, added in order walking around (3 or more). With the Death Outside Walls setting on Out for good, a robber who dies outside them is eliminated |
| `/lg cr pad [list\|tp <#>\|delete <#>\|undo\|clear]` | Manage pads |
| `/lg cr clearance [list\|tp <#>\|delete <#>\|undo\|clear]` | Spots that give a robber staff clearance until they're caught (no word adds one here) |
| `/lg cr alarm [list\|tp <#>\|delete <#>\|undo\|clear]` | Spots that alert the cops when a robber without clearance steps on them |
| `/lg cr secret <button\|open> [x y z]` | Secret passage: once every button has been pressed, every open block turns to air. Looks at the block if no x y z. Run again on the same block to remove it |
| `/lg cr secret [list\|clear]` | Show or reset the secret passage |
| `/lg cr import [radius]` | Podcrash maps (CrimeCore) mark everything with `crime_marker_*` armor stands. This reads them and sets up cells, cop spot, escape (radius 11), pads, clearance, alarm and the secret passage, plus middle and size if those aren't set |

For Podcrash's Escape from Alcatraz: `/lg cr edit cr_alcatraz`, `/lg cr import`, `/lg cr save`. Use the Lettuce copy of the
world, it has markers for all 24 cells and the secret passage (the original only marks 4 cells).

## One in the Chamber

3 lives, Swiftness II, a wooden sword, a bow and 1 arrow. Any arrow or sword hit kills, each kill earns an arrow,
and dying resets your inventory. Starting arrows and arrows per kill are settings. Last one standing wins.

Arenas are set up like Survival Games maps, through `/lg oitc` (`edit`, `middle`, `size`, `spawn` x2 or more, `save`).

## Hide and Seek

Hive style. Hiders walk around disguised as a block, and can change which one at any point (right-click the name tag).
Standing still for 3 seconds makes a hider **solid**: they snap into the block grid and look like a real block to
everyone else. Pressing a movement key breaks out of it, being stepped on or bumped doesn't. Hiders see themselves as
their block, and can turn it (clock item or F). Seekers wait blind at their spot for the hiding time, are moved to the
hider spawns when let go (so the spot can be a sealed room), then hit anything that looks out of place. A hit on a solid hider knocks them out of hiding, and enough hits find them. Found hiders become
seekers (or are eliminated, it's a setting). Seekers win when every hider is found, hiders win if anyone's still hidden
when the seeking time runs out. In the last minute every hider makes a noise every 15 seconds. Hiders can taunt
(firework star, 20s cooldown) for bragging rights.

Settings: map, seekers (1-3, the Seekers team volunteers), hiding time, seeking time, hits to find, found hiders.
Only the game deals damage, so there's no fall damage and hiders can't hit back. Nothing can be broken.

Maps are set up through `/lg hs`, the same tools as Survival Games:

1. Put the world folder (name it `hs_<something>`) in the server's main directory, then `/lg hs edit <folder>`
2. `/lg hs middle` and `/lg hs size <blocks>`
3. `/lg hs spawn` where hiders start (1 or more)
4. `/lg hs seeker` where seekers wait (optional, the middle is used if there are none)
5. Look at a block and `/lg hs block` for each block hiders can pick. With none, they get a default set of common blocks
6. `/lg hs save`

| Command | What it does |
|---|---|
| `/lg hs seeker [list\|tp <#>\|delete <#>\|undo\|clear]` | Seeker spots (no word adds one where you stand) |
| `/lg hs block` | Adds the block you're looking at to the map's disguise list |
| `/lg hs block [list\|delete <#>\|undo\|clear]` | Manage the disguise list |

Blocks the client draws as block entities (chests, signs, beds, banners, heads, shulker boxes) can't be disguises,
they'd be invisible.

Every map belongs to one mode. Survival Games, Cops and Robbers, One in the Chamber and Hide and Seek never share maps,
and `/lg sg`, `/lg cr`, `/lg oitc` and `/lg hs` only list and edit their own.

## Survival Games maps

| Command | What it does |
|---|---|
| `/lg sg help` | Lists these in game |
| `/lg sg list` | Every map and whether it's ready |
| `/lg sg edit <map>` | Open a map (a new folder name adds a map) |
| `/lg sg area <name>` | Add or switch to a smaller map inside the open world |
| `/lg sg name <display name>` | Set what players see for the map being set up, `clear` to reset. Folder stays the same |
| `/lg sg remove <map>` | Take a map off the list, the world folder stays |
| `/lg sg join` | Other admins join the map that's open |
| `/lg sg invite <player>` / `uninvite <player>` | Bring in a non-admin to help edit, or remove them |
| `/lg sg middle` | Set the middle where you stand |
| `/lg sg spawn` / `undo` / `clear` | Add a spawn spot, remove the last one, remove all |
| `/lg sg lever` | Set the lift lever you're looking at (leave it lowered) |
| `/lg sg size <blocks>` | Border width, minimum 30 |
| `/lg sg save` | Prepare the area, save and close the map |

One world can hold several maps, for example a few rides each in a big theme park. Open the world, run
`/lg sg area <name>`, then set that area's middle, spawns, size and lever. `save` saves every area in the world.
`/lg sg edit <name>` reopens the world on that area.

A new map is a world folder in the server's main directory, or an area inside one. It needs a middle and at least 2 spawn spots, then `save`.

## Zombies (phase 1)

Co-op round survival: points, boarded windows, doors, a mystery box, downs and revives, with a Black Ops 3 gun roster.
Pick the mode in Game Settings and ready up. Right-click shoots (hold it for automatic guns), the drop key reloads, sneak
revives and repairs. The code lives in the `zombies` package so it can move to its own server later. Tuning is under
`zombies` in `config.yml`.

Everyone spawns with the **MR6**. The rest come from wall buys and the mystery box (950 points, spins, then right-click to
take the gun it landed on within 8 seconds):

- Pistols: MR6, RK5, L-CAR 9
- SMGs: Kuda, VMP, Weevil, Vesper, Pharo, Razorback, MP40
- Assault rifles: KN-44, XR-2, HVK-30, ICR-1, Man-O-War, Sheiva, M8A7, Galil
- Shotguns: KRM-262, 205 Brecci, Haymaker 12, Argus, Olympia
- LMGs: BRM, Dingo, Gorgon, 48 Dredge
- Snipers: Drakon, Locus, P-06, SVG-100, M14 (they go through zombies)
- Launchers: XM-53, BlackCell (explode where they land)

You carry two guns. Looking at a door, wall buy or the box shows its price in the action bar. A zombie only pays the 10 hit
points once per shot, however many pellets land. Prices and stats are in `Gun.java` and can be overridden per gun id in
`zombies.guns` in `config.yml`. Maps set up with the old gun names still work (`pistol` is the MR6, `smg` the MP40, `shotgun`
the Olympia, `rifle` the Galil).

The Zombies resource pack (`resourcepack/modes.py zombies`) gives every gun its own 3D model and gunshot, reload and
box sounds. The guns are wooden hoes with a custom model data string (the gun's id), so players without the pack just see a hoe.

Map setup: put a world folder starting with `zm_` in the server's main directory, then:

1. `/lg zombies edit zm_<name>`
2. `/lg zombies set spawn` where players start (up to one per player)
3. `/lg zombies set spawner [zone]` where zombies appear (a zone with windows only sends them through the windows)
4. `/lg zombies set window [zone]`: stand in a 1 wide, 2 high opening, facing outside. Needs a spawner behind it
5. `/lg zombies set door pos1` and `pos2` while looking at the corners, then `set door add <price> <zone>`
6. `/lg zombies set wallbuy <gun>` while looking at a block
7. `/lg zombies set box` while looking at a block (a chest looks right), as many as you like
8. `/lg zombies save`

Fixing a map: `/lg zombies items [type]` lists everything with numbers, `delete <type> [number]` removes one (with no number it
takes the door, wall buy or box you're looking at), `tp <type> <number>` takes you there, and `change <type> <number> ...` retunes
one (door: `<price> [zone]`, wall buy: `<gun>`, spawner or window: `<zone>`). Types are spawn, spawner, window, door, wallbuy and box.

The `start` zone is open from the beginning. Buying a door opens its zone. `/lg zombies help` lists everything.

## Baseball

Red against Blue on a stadium map, at least 3 players (an admin can test with fewer, a machine pitches to a side with nobody on it). With an odd number of players one plays for both teams: they field for whoever is in the field (`baseball.shared-player: offense` makes them bat for both instead). Code is in the `baseball` package and it's off the usual `/lg baseball` setup command.

**Play.** Normal baseball, arcade style. Red bats in the top of an inning, Blue in the bottom, 3 outs ends a half, ties go to extra innings (`baseball.extra-innings`).

- **Pitching:** the pitcher picks a pitch with hotbar 1-5 (4-seam fastball, 2-seam fastball, curveball, slider, changeup) and right-clicks to throw a snowball where they're looking. Each throw varies a little. Aim at the glass strike zone hologram over home plate. If nobody is pitching (or the pitch clock runs out) the machine throws.
- **Batting:** the batter has a bow. A drawn arrow that meets the ball hits it. A full draw hits hard, a weak one is a bunt, the angle of the arrow, where on the ball it met and the pitch itself decide where it goes. It rolls and bounces on the ground. Letting an arrow go while a pitch is coming counts as a swing.
- **Calls:** strike zone pitches that aren't hit are strikes, anything else is a ball unless it was swung at. 3 strikes is out, 4 balls is a walk, a foul ball is a strike but never the third.
- **Home runs:** a fair ball that goes over the outfield wall higher than the wall height is a home run, anything lower bounces back in play. The farther the wall, the harder it is.
- **Fielding:** left-click the ball to catch it (in the air that's an out) or pick it up off the ground. Right-click throws it to the teammate you're looking at. Offense can't touch the ball after it's hit. A yellow ring shows where a fly ball will land.
- **Outs:** a fielder holding the ball who punches a runner that's off a base tags them out. Holding the ball on the base a forced runner is heading to is a force out (the Force Outs setting turns that off).
- **Zombies:** if too many of a team are on base for anyone to bat, the runner closest to home turns into a zombie that runs the bases for them, at the infield swiftness speed.

Game settings (party menu): field, innings (3, 6, 9), infield swiftness (1-5, default 3), outfield swiftness (1-20 in steps of 5, default 15), pitch speed, strike zone size, hit power, pitch clock and force outs. Every other number is in the `baseball:` section of config.yml. The stadium scoreboard is two text displays on the map's back wall, and everyone also gets a normal sidebar. Finished games count in `/stats` (games, wins, runs, hits, home runs, strikeouts) and so do games a player leaves early.

Setup (fields are world folders starting with `bb_`):

1. Put the stadium's world folder on the Games server, named `bb_stadium`
2. `/lg baseball edit bb_stadium`
3. `/lg baseball preset stadium` fills in the bases, mound, scoreboard and wall for the Optimistic Gamer stadium. For another map use `/lg baseball set home|first|second|third|mound|bench` and `/lg baseball set board`
4. `/lg baseball board test` shows sample text, tune it with `board size` and `board scale`
5. Spawns are worked out from the bases, override any with `/lg baseball spawn <batter|bench|catcher|first-base|second-base|shortstop|third-base|left-field|center-field|right-field> [x y z]` (`spawn clear <name>`, `spawn list`)
6. The outfield wall is an arc: `/lg baseball wall radius <blocks>` and `wall height <blocks>`. For a real fence walk it from foul pole to foul pole with `wall add` (`wall undo`, `wall clear`, `wall info`)
7. `/lg baseball zone <width> <low> <high>` changes the strike zone (`zone reset`)
8. `/lg baseball show` draws the foul lines, wall and strike zone with particles so you can check them
9. `/lg baseball save`

The scoreboard is far from home plate, so raise `entity-tracking-range.display` in spigot.yml or it won't show from the field. Baseball has a mode pack like the other modes: a baseball for the snowball, a wooden bat for the bow, pinstripe jerseys under the team colors, and baseball HUD and sounds. It's offered to players when they land in a game (`/lg pack baseball` tries it).

The map is licensed for private use only (The Optimistic Gamer), so the map itself never goes in this repo.

## Football

Admins (`lettucegames.admin` or `lettucegames.superadmin`) can start any mode below the player minimum, even alone.

2 players, or an admin alone, starts an offensive practice (no defense or clocks, drives restart at your 20). A second bar shows the stats of whoever has the ball (QB, WR or defense).

Two of four teams (Whizzers, Claudes, Maxx's and Bulls, the last two themed on Maxx Force and Raging Bull) play each game, at least 2 players (an odd number makes one player all-time offense), two halves (Half Length setting). Touchdown 6 plus an extra point kick, sneak with the ball to take a knee, optional Defense Speed Boost and Pass Interference settings (interference is off by default). A blue line of scrimmage and yellow first down line are painted on the turf. Code is in the `football` package.

Field setup (needs WorldEdit):

1. `/lg football edit fb_<name>`
2. Select goal line to goal line, sideline to sideline: `/lg football set field`
3. Select each end zone: `/lg football set endzone 1` and `2`
4. Select the opening between each end's uprights (make it tall): `/lg football set goal 1` and `2`. Goal 1 is behind end zone 1
5. Stand on the middle of each 10 and the 50: `/lg football set ten 1`, `ten 2`, `fifty`
6. Select from one row of hash marks to the other: `/lg football set hashes` (optional, see below)
7. `/lg football save`

Rules: kickoffs put the returner on their own 10 and the kicking team on the 50. play clock set by the Play Clock setting (Off or 10 to 40s, default 20), right-click the
gold helmet to be quarterback, left-click the ball to snap. Nobody can cross the line of scrimmage before the snap. Punts give the other team the ball at their own 30. Field goals are
thrown through the uprights. Sack protection (5 seconds by default, changeable in the settings menu), over for good once the quarterback crosses the line (then it's a run, no throwing). On a regular play the quarterback can punch a teammate behind the line to hand off, once per play. A flying ball can also be caught by left-clicking it. Touchdown 6,
extra point 1 (2 if run in), field goal 3, safety 2. A pass that hits or is punched by a defender is intercepted. A defender who is hit by a kick or punches it blocks it and can run it back (on an extra point it just fails). Flags: delay of game (5) and pass interference (spot) if turned on. Opponents without the ball can hit each other to block (a small push, no damage). With 3 players it is passing only: no quarterback runs or handoffs. 3 timeouts per half. Tied games go to one overtime.

Hash marks: the ball is only snapped between the hash marks. Clicking "Be Quarterback" puts the player in the middle of the field, and until the snap they can move freely but can't leave the hash marks (the same way nobody crosses the line of scrimmage early). Receivers and everyone else can still move sideways across them. The hash area is a WorldEdit selection like the sidelines (`/lg football set hashes`, only its sideways extent matters). Maps without it still work and use the middle `Field.DEFAULT_HASH_WIDTH` (25%) of the field's width. `/lg football check` mentions it when it's missing.

Matchups: `/football team <whizzers|claudes|maxxs|bulls|random>`. The two most picked teams play (ties are random), unpicked slots are filled at random avoiding last game's matchup when there's another option, and a pick for a team that isn't playing is ignored. Uniforms for all four come from `resourcepack/build.py`.

Scoreboard: a hologram scoreboard (`StadiumBoard`) floats over midfield showing score, game and play clocks, down and distance, the ball and timeouts left. It hides during halftime shows. Height and size are `football.scoreboard.height` (22), `football.scoreboard.scale` (6.0), and `football.scoreboard.enabled` turns it off.

Presentation (`FootballShow`): pregame coin toss, top score bar, ball trail and landing ring (`football.landing-marker`), flags thrown at fouls, team-colored fireworks and a postgame MVP.

Halftime shows (`HalftimeShow` plus one `*Act` per show): everyone is lifted into an invisible barrier sky box over the sideline at the 50 (`football.halftime-view-height` / `-distance`), watches the show, sees the first-half leaders, and is put back afterwards (the box is removed). Shows rotate game to game through `football.halftime-shows`: `bands` (marching bands, rings, team letters on the turf), `drones` (drone light show: football, team letters, globe, score, LETTUCE MC) and `concert` (stage, screen, lights and performers wearing the players' heads). Halftime lasts `football.halftime-show-seconds` (60) when shows are on. With the pack everyone hears the show's own original track and sees the pack's instruments, drones and screen; without it a vanilla music disc plays. `/lg football halftime [show]` jumps your game straight to a show, or if you're not in a game, loads a field and takes everyone on the server who isn't in a game to watch it (nothing counts for stats).

Teams: sides are picked by `TeamPicker`, which remembers recent games (`teams.yml`) and favors new teammate combos, and gives the all-time offense spot to whoever has had it least lately. Cops and Robbers cops and the Manhunt runner rotate the same way. `/football team` picks still win.

Resource pack: `python3 resourcepack/build.py` draws it into `resourcepack/dist/` (commit the new zip and keep old ones, so older jars can still download theirs). It's offered when a football game starts, which waits up to `football.resource-pack.wait-seconds` (60) for everyone to answer, and used only once everyone in the game has it. The pack is required (`football.resource-pack.required`, default true): anyone who declines or fails to load it is disconnected, so set it to false to make it optional. Halftime show previews never require it.

## Party Games

Hypixel's Party Games: all 26 minigames. A match plays a run of them (Minigames setting: 3 to 26, default 8, no
repeats until every one has had a turn). The top 3 of each get 3, 2 and 1 stars (ties share), most stars at the end
wins. Minigame Length (Short/Normal/Long) scales every time limit. Code is in the `partygames` package: one class per
minigame, `PartyGame` runs the match, `PartyGamesManager` handles events and commands.

Each game gets a fresh void world (`lg_pg_<id>`, deleted afterwards). Every minigame pastes a saved map from
`plugins/LettuceGames/partymaps/` (`<minigame id>.lgmap`, plus `results.lgmap` for the end leaderboard area). Map files are not in the repo or the jar. A minigame with no map is left out of games, and
`/lg partygames maps` shows what's installed. The format is described in `ArenaMaps`.

Rounds get a 10 second intro, a boss bar clock (Volcano, Frozen Floor, Anvil Spleef, Super Sheep and Fire Leapers have none, Minecart Racing's shows your speed) and a chat results block, with fireworks and cats
for the winner. Each player has their points or stars floating over their head. The game ends in the results area,
or on a built podium without that map.

Fire Leapers: jump boost IV on a two wide beam, a wall of smoke sweeps in from the east every 2.5 seconds at 3 blocks a
second, and anyone on the ground when it reaches them has their legs melted. Last one standing wins. Minecart Racing:
eight lanes, each its own color. Shooting any wool over the track knocks it out, your own color also multiplies your cart's
speed by 1.3 (speed bleeds off slowly, 30 blocks a second at most). First to 412 blocks wins and the round ends.

Controls worth knowing: Chicken Rings flies with A/D, jump to climb and sneak to dive. Super Sheep boosts while W is
held (XP bar). Lawn Moower mows whatever the cow walks through. Pig Jousting pigs run where you look. Workshop is
punching shelf blocks, right-clicking a furnace with ore (instant), crafting what the item frames show and
right-clicking your Foreman with it.

Minigames: Animal Slaughter, Anvil Spleef, Avalanche, Bombardment, Cannon Painting, Chicken Rings, Dive, Fire Leapers,
Frozen Floor, High Ground, Hoe Hoe Hoe, Jigsaw Rush, Jungle Jump, Lab Escape, Lawn Moower, Minecart Racing, Pig Fishing,
Pig Jousting, RPG-16, Shooting Range, Spider Maze, Super Sheep, The Floor Is Lava, Trampolinio, Volcano, Workshop.
Pig Jousting and RPG-16 need 2 players and are left out of solo games.

Knocked-out and finished players turn invisible and can fly around. Leaving early records the game as last place.

Admin testing (`lettucegames.admin`): `/lg partygames list`, `/lg partygames maps`, `/lg partygames play <minigame...|all>` (starts right
away with everyone in the waiting area, playing only those, works alone), `/lg partygames skip` (ends the current
minigame) and `/lg partygames end`.

## Dropper respawn facing

Stand at a dropper entrance, look the way players should face and run `/lg dropface set`. Respawns within 8 blocks use that view.
`/lg dropface remove` clears it and `/lg dropface list` shows them all.

## Parties and parkour

Parties are switched on or off with the button in the admin menu (command block, or `/gadmin`) while no games are running. New parties are public (`/p close` makes one invite only). With `party.auto-join` (default on), the first person to arrive leads a public party and everyone arriving later joins the oldest public party automatically, so nobody has to make or accept anything. A private party is never auto-joined (the next arrival just starts a new public one). `/p leave` then `/p create` for your own. Anyone running a LettuceParkour course sits out until the run ends.
