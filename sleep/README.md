# LettuceSleep

Velocity plugin. Stops backends that have been empty for a while through the Pterodactyl panel, and starts them
again when someone tries to join. The player waits where they are (or in the Lobby) and is moved over when it's up.
The proxy, Lobby and Games never sleep.

## Setup

1. In the panel, make a new user for the plugin. On Survival 1, Survival 2, Skyblock and Creative, add it as a
   subuser with only the **start** and **stop** power permissions (plus console access if the panel requires it to
   read status).
2. Log in as that user and create a client API key (Account > API Credentials).
3. Put `LettuceSleep-<version>.jar` in the proxy's `plugins/` and restart the proxy once.
4. Fill in `plugins/lettucesleep/config.properties`: `panel-url`, `api-key` and each server ID.
5. Run `/lsleep reload`, then `/lsleep status`.

## Commands (permission `lettucesleep.admin`)

| Command | What it does |
|---|---|
| `/lsleep status` | State, player count and time until sleep |
| `/lsleep wake <server>` | Start a server |
| `/lsleep now <server>` | Put an empty server to sleep |
| `/lsleep keepawake <server> <minutes\|on\|off>` | Hold a server awake |
| `/lsleep reload` | Reload the config |
| `/lsleep help` | List these |

Keep-awake holds are forgotten on `/lsleep reload` or a proxy restart.

## Maintenance window

Every server is woken daily at 05:45 for 45 minutes so plugin updaters and LettuceRestart can run.

A server you stop by hand in the panel will still be started by a join or by the maintenance window. Take it out
of the config first if it needs to stay down.
