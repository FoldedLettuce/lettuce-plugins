# LettuceSleep

Velocity plugin. Stops backends that have been empty for a while through the Pterodactyl panel, and starts them
again when someone tries to join. Also adds `/restart` for restarting parts of the network. The player waits where they are (or in the Lobby) and is moved over when it's up.
The proxy, Lobby and Games never sleep.

## Setup

1. In the panel, make a new user for the plugin. On Survival 1, Survival 2, Skyblock and Creative, add it as a
   subuser with the **console**, **start** and **stop** permissions. For `/restart`, also give it **restart**, and add it to
   the proxy, Lobby and Games with **console** too.
2. Log in as that user and create a client API key (Account > API Credentials).
3. Put `LettuceSleep-<version>.jar` in the proxy's `plugins/` and restart the proxy once.
4. Fill in `plugins/lettucesleep/config.properties`: `panel-url`, `api-key` and each server ID.
5. Run `/lsleep reload`, then `/lsleep status`.

## Updates before stopping

Before an auto-sleep, `/lsleep now` or `/restart`, the plugin types `aup update` into that server's console and
waits 60 seconds (`update-command` and `update-wait-seconds`, blank command = off). Someone joining during the wait
cancels an auto-sleep. The panel's own Stop and Restart buttons skip this.

## Auto update

Every 10 minutes the plugin looks at the latest GitHub release. Any server with an older Lettuce plugin gets
`aup update`, and is restarted only when it's empty (the proxy only when the whole network is empty). Sleeping
servers are woken, updated and put back to sleep. A new jar counts as downloaded when its size matches the release.
If it never shows up, nothing is restarted, admins are told, and it tries again in 6 hours.

The panel user also needs **file read** on every server, plus **console**, **start**, **stop** and **restart**, and
all `server.*` IDs filled in, including proxy, lobby and games. `auto-update=false` turns it off. If the repo goes
private, set `github-token`. Only Lettuce plugins trigger it.

`/lupdate check [server]` compares each server's jars with the latest release. `/lupdate run <server|backends|all>`
downloads on every running server at once, then restarts the empty ones one at a time, proxy last. Add `now` to restart
with players on.

## Commands (permission `lettucesleep.admin`)

| Command | What it does |
|---|---|
| `/lsleep status` | State, player count and time until sleep |
| `/lsleep wake <server>` | Start a server |
| `/lsleep now <server>` | Put an empty server to sleep |
| `/lsleep keepawake <server> <minutes\|on\|off>` | Hold a server awake |
| `/lsleep updates [check\|on\|off]` | Versions per server, check now, or switch auto update |
| `/lsleep reload` | Reload the config |
| `/lsleep help` | List these |

Keep-awake holds are forgotten on `/lsleep reload` or a proxy restart.

## /restart (permission `lettucesleep.restart`)

| Command | What it does |
|---|---|
| `/restart <server> [now]` | Restart one server, or `proxy` |
| `/restart backends [now]` | Every server except the proxy, one at a time |
| `/restart all [now]` | Every server, then the proxy |
| `/restart status` | What's being restarted |
| `/restart cancel` | Drop the rest of a restart |
| `/restart help` | List these |

Players get a 15 second warning (`restart-warning-seconds`) unless you add `now`. Sleeping servers are skipped.
In a group restart each server has to come back before the next one starts, and a failure stops the rest.

## Maintenance window

Every server is woken daily at 05:15 for 75 minutes so plugin updaters and LettuceRestart can run.

A server you stop by hand in the panel will still be started by a join or by the maintenance window. Take it out
of the config first if it needs to stay down.
