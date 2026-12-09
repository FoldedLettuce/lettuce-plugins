# lettuce-plugins

Everything custom on the Lettuce MC network.

| Folder | Plugin | Runs on | Build |
|---|---|---|---|
| `games/` | LettuceGames: minigames (RIC, Death Swap, Block Shuffle, Manhunt, Hitman, Speedrun, Chaos Survival, Bingo, Death Shuffle, Zombies, Football, Baseball, Hide and Seek, Party Games and more) | Games server (Paper) | Gradle, Java 25 |
| `core/` | LettuceCore: /lobby, /hub, /help, /servers, /maps, /heads, network mutes | Paper backends | Gradle, Java 25 |
| `parkour/` | LettuceParkour: Hypixel-style lobby parkour (see [parkour/README.md](parkour/README.md)) | Paper backends | Gradle, Java 25 |
| `chat/` | LettuceChat: global chat and /mute | Velocity proxy | Gradle |
| `sleep/` | LettuceSleep: stops idle servers and wakes them on join (see [sleep/README.md](sleep/README.md)) | Velocity proxy | Gradle |
| `discord/` | LettuceDiscord: Discord bot, tickets for now (see [discord/README.md](discord/README.md)) | Velocity proxy | Gradle |
| `restart/` | LettuceRestart: weekly restart when the server is empty | Paper and Velocity | `build.sh` (plain JDK) |

## Commands

| Command | Plugin | What it does |
|---|---|---|
| `/help` | Core | Lists the Lettuce commands you can use (`/help 1` or `/help <topic>` is the normal help) |
| `/lobby`, `/hub`, `/l` | Core | Back to the lobby |
| `/guide` | Core | Creative's how-to-build menu, also in the `/maps` compass |
| `/lecterns list\|restore\|give\|forget` | Core | Lobby and Games waiting area lecterns: anyone can read, only builders take the book, books are backed up to `plugins/LettuceCore/lecterns.yml`. Needs `lettucecore.lecterns.admin` |
| `/heads`, `/hdb` | Core | Menu and search for the decorative heads in the [TheSilentPro/heads](https://github.com/TheSilentPro/heads) database (CC0), `/heads give <id> [amount] [player]`, `/heads update`. Downloaded to `plugins/LettuceCore/heads.json` on first use. Needs `lettucecore.heads` |
| `/sb` | Core | Show or hide the Lobby or Skyblock sidebar |
| `/servers` | Core | Menu to join another server (`plugins/LettuceCore/servers.yml`). Opened by the compass in the Lobby and the Games waiting area. Replaces ServerSelectorX |
| `/maps`, `/maps help\|name\|icon\|hide\|show` | Core | Compass menu of the plot world and Multiverse maps (only on servers with Multiverse-Core). Players see maps they have `multiverse.access.<world>` for. The far right slot of the bottom row opens the `/servers` menu. Editing needs `lettucecore.maps.admin` |
| `/mute <player> [time]`, `/unmute <player>` | Chat | Network-wide mute |
| `/chatfilter reload\|list\|add\|remove\|test` | Chat | Chat filter (`plugins/lettucechat/filter.txt` on the proxy). Needs `lettucechat.admin` |
| `/sudo <player> <command, or c:message>` | Chat | Make anyone on the network run a command, or say something in chat. Needs `essentials.sudo` |
| `/duty [override]` | Chat | Toggle the `admin` group (`lettucechat.duty`) or the `helper-duty` group (`lettucechat.duty.helper`), works network-wide. Can't be switched on during a game, except by admins with `/duty override`, which is announced on the server |
| `/parkour`, `/pk` | Parkour | Start, reset, checkpoint, cancel, top times and course setup (`/parkour help`) |
| `/cmdspy [on\|off\|status\|help]` | Chat | See commands other players run, on any server. Needs `lettucechat.commandspy`. Off until switched on |
| `/lversion`, `/lver` | Core | Versions of every Lettuce plugin on this server, and which need updating. Needs `lettuce.updates`, which also gets an update notice on join |
| `/pversion`, `/pver` | Chat | The same for the proxy plugins |
| `/lettucechat reload\|test\|status` | Chat | Discord webhook admin. Join/switch/leave goes to `discord-webhook.txt` and, if set, `discord-webhook-public.txt` |
| `/lettucediscord status\|reload` | Discord | Discord bot admin |
| `/lsleep status\|wake\|now\|keepawake\|updates\|reload\|help` | Sleep | Server sleep and wake admin |
| `/lupdate check\|run\|status\|help` | Sleep | Check or update Lettuce plugins on one server, the backends or everything |
| `/restart <server\|backends\|all> [now]`, `status\|cancel\|help` | Sleep | Restart parts of the network through the panel |
| `/lettucerestart status\|test\|cancel` | Restart (Paper) | Restart schedule |
| `/football`, `/fb` | Games | Pick a football team, check the score (`/football help`) |
| `/p`, `/lg`, others | Games | See [games/README.md](games/README.md) |

## Tab list and sidebars

These replace TAB. LettuceChat does the network player list, header and footer (`NetworkTab.java`), and LettuceCore does
the Lobby and Skyblock sidebars and the prefixes over heads (`Sidebar.java`). Each stays off while TAB (on the proxy) or
TAB-Bridge (on a backend) is still installed. Survival players are left out of the list for anyone without access.
The Skyblock sidebar values still come from PlaceholderAPI.

## Chat format

LettuceCore formats chat as prefix, name, message (`ChatFormat.java`). It replaces EssentialsXChat and stays off while
that is still installed.

## Teleports

`Teleports.java` replaces EssentialsX homes, warps, spawn, `/tpa` and the other teleport commands (plain `/help` lists
them). It only switches on when Essentials isn't installed, uses the same `essentials.*` permissions, and copies homes,
warps and spawn from `plugins/Essentials` on its first start into `plugins/LettuceCore/teleports.yml`.

## Messages, AFK, rules and info

LettuceChat does `/msg`, `/r`, `/mail` and `/socialspy` across the network (`PrivateMessages.java`). LettuceCore does
`/afk` with auto AFK, `/rules` (`rules.txt`) and `/info` (`info.txt`, copied from Essentials) in `Social.java`. All of it
only takes over on servers where Essentials isn't installed. Old Essentials mail isn't carried over.

## Admin and fun commands

`Admin.java` in LettuceCore replaces the EssentialsX admin, item, world and fun commands with the same `essentials.*`
permissions. `/kick /kickall /banip /tempbanip /unbanip /seen` are network wide in LettuceChat (`Moderation.java`).
Nicknames and vanish are saved as LuckPerms meta (`lettuce-nick`, `lettuce-vanished`). All of it only takes over on
servers where Essentials isn't installed.

## Across servers

`NetworkCommands.java` (Chat) and `Network.java` (Core) let `/tp /tphere /tpa /tpahere /gamemode /fly /god /speed
/heal /feed /ext /rest /exp /nick /give /whois /playtime /getpos /kill /clearinventory /vanish` work on players on
other servers, with network tab completion. `/heads give` works across servers too.
Any other backend command that suggests player names also lists players on other servers. `/invsee`, `/enderchest`, `/tpall`, `/tpaall` and money stay per server.

## Economy

`Money.java` in LettuceCore replaces the EssentialsX economy: `/balance /balancetop /pay /paytoggle /payconfirmtoggle
/sell /worth /setworth /eco`, with a Vault provider (`VaultEconomy.java`) for ChestShop, BentoBox and placeholders.
Money is per server (`balances.yml`), sell prices are in `worth.yml`. Both are imported from the Essentials folder the
first time it runs without Essentials. `/sell` skips anything enchanted, renamed or damaged.

## Chat filter

`common/.../ChatFilter.java` blocks listed words, Discord invites, IP addresses and spam, and lowercases shouting. The
proxy owns `filter.txt` and sends it to each backend as players arrive. It covers chat, `/msg`, `/mail`, signs, `/me`,
`/nick` and both directions of the Discord bridge. Three blocked words in ten minutes is a 10 minute mute.
`lettucechat.filter.bypass` skips it (so does `*`).

## Command standard

Every new or changed command ships with both of these, in the same change:

1. **Help.** Give it a `description` in `plugin.yml` (that's what plain `/help` lists) and add subcommands to their
   help text (`/lg help`, `/lg sg help`, `/p help`). Proxy commands aren't in any `plugin.yml` on the backends, so add
   them by hand to `onHelp` in `core/.../LettuceCore.java`.
2. **Full tab completion** for every argument. Paper: `onTabComplete`. Velocity: `suggest`. A command with no
   arguments returns an empty list so it doesn't suggest player names.

Update this README (and the plugin's own) when commands change.

## Building

CI builds all seven on every push. Locally you need JDK 25:

    cd games && chmod +x gradlew && ./gradlew build --no-daemon     # same for core/, parkour/, chat/ and sleep/
    cd restart && bash build.sh

Jars come out as `<Name>-<version>.jar`. Bump `version` in the plugin's `build.gradle.kts` and its plugin descriptor
(`plugin.yml` or `velocity-plugin.json`) when you change something.

`common/` is source shared by LettuceCore and LettuceChat (the version check, tested with `bash common/test.sh`).
It reads the GitHub token from `updates.key` in the AutoUpdatePlugins config on the same server.

## Releasing

Every push to `main` builds and publishes a release named `vYYYY.MM.DD-r<run number, 5 digits>` with all seven jars. Nothing to run.
Pushing a `v*` tag by hand also works and uses that tag name.

## Deploying

`deploy/update-plugins.sh <plugins-dir> <Plugin>...` pulls the latest release jars and replaces the old versions.
Put a read-only token in `deploy/.env` (`GITHUB_TOKEN=...`). Run it with the server stopped.

Server configs (`config.yml` on the servers, `stats.yml`, `presets.yml`) are not in this repo.

## Mode resource packs

Every LettuceGames mode except Football (which has `resourcepack/build.py`) gets a themed pack from `resourcepack/modes.py`:
hearts, crosshair and jingles. Loot keeps its vanilla look. Zombies adds gun art over the hoes, and Baseball turns the snowball into a baseball and the bow into a bat, and Cops and Robbers turns
the bow into a gun (with bullets, a gunshot and striped uniforms). A new mode needs a row in `THEMES`, then rerun the script.
`/lg pack <mode|off>` tries one outside a game. Packs are required (`mode-packs.required`, default true): declining or failing to load one disconnects the player, and `/lg pack` previews are never required.
