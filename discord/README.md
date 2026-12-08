# LettuceDiscord

Velocity plugin that runs the Lettuce MC Discord bot. Its first feature is private tickets: Get Whitelisted, Report an Issue, Suggestion, Staff Application,
Report a Player, Mute / Ban Appeal and Something Else.

## Setup

1. discord.com/developers/applications > New Application > Bot. Copy the token.
   Turn on **Message Content Intent** (without it, saved transcripts have blank messages) and
   **Server Members Intent** (for join and leave logs).
2. Invite it (put your application ID in):
   `https://discord.com/oauth2/authorize?client_id=APP_ID&scope=bot+applications.commands&permissions=268553360`
3. Put the jar in the proxy's `plugins/` and restart the proxy once.
4. Fill in `plugins/lettucediscord/config.properties`: `bot-token`, `guild-id`, `owner-id`.
5. `/lettucediscord reload`, then run `/ticketpanel` in the Discord channel that should hold the buttons.

## How it works

- Each ticket is a private channel under **Tickets**, seen by the opener, the owner and server admins.
- One open ticket per type, three in total per person.
- Staff Application is 13 questions over three form pages. A proxy restart forgets half-filled ones.
- Closing saves a transcript to a private **#ticket-logs** channel, then deletes the ticket.
- **Approve & whitelist** (owner only, Java names only) runs `whitelist add` on the Lobby using the panel
  settings in `plugins/lettucesleep/config.properties`.

`/lettucediscord status|reload` needs `lettucediscord.admin`. Test with `bash test.sh` (set `GSON_JAR` if offline).

## Chat bridge (replaces DiscordSRV)

Invite the same bot to the private Discord, then set `chat-channel-id` and `status-channel-ids` and reload.
The bot needs View Channel, Send Messages, and Manage Channels on any channel whose description it sets.

- Game chat from every server goes to the channel, and the channel goes to every server.
- `@name` in game chat pings that person: a Discord username, nickname or display name (exact, any case), or an online
  player's linked Minecraft name. Up to 3 per message, never `@everyone`, `@here` or roles.
- Server online/offline notices come from the proxy pinging each server. A sleeping server counts as offline.
- Channel descriptions update every 10 minutes. Unique players are counted from when this version was installed.
- Lag and freeze alerts are in LettuceCore: put a webhook URL in `plugins/LettuceCore/alert-webhook.txt`
  on each server and restart it.

## Whitelist

Access is the LuckPerms permission `lettuce.server.<name>`. `/whitelist player: [member:]` also links the Discord user, and whitelist tickets have a "Use a different name" button for typos. The posted ticket panel redraws itself when the bot starts. Approving a ticket or `/whitelist` in Discord picks the
servers, and links the account (several per Discord user, see `/whois`). In game or console:
`/lwl <player[,player]> <server[,server]|public|all|none>` (needs `lettucediscord.admin`).
Survival 1 and 2 are private: hidden from the selector, chat and Discord for people without access.
Nothing is blocked until `enforce-whitelist=true`, so add your current players first.

## Managing players

- `/setupserver` makes a role for each LuckPerms rank, makes `#welcome` and `#mc-joins` read only, makes the **Admin**
  category staff only (helpers can also use `#staff-chat`), and posts the player list in `#players`, which only the owner can see. Safe to run again.
- `/playerpanel` posts that list in another private channel. Its menu opens one player: servers, ranks, mute, kick,
  ban and Discord link. The same menus open from a ticket's Approve button and `/whitelist`.
- Ranks only reach Discord for linked accounts. `admin`, `helper-duty` and `lettuce` can't be handed out from Discord.

## Required linking

With `require-link=true` (the default) an unlinked player is turned away with the Discord invite and a code. They press
**Link account** on the welcome message and type it. Skipped while the bot is offline, and for
`lettucediscord.link.bypass`.

## Welcome, logs, bans and sync

- `/welcomepanel` posts join info, rules (`plugins/lettucediscord/rules.txt`) and stats, updated every minute.
- `log-channel-id` gets chat, commands, joins, deaths and advancements from every server, private ones included.
  `staff-channel-id` only gets the chat filter, mutes, bans, kicks, rank changes, `/duty override` and abusable commands
  (give, gamemode, sudo, invsee, eco and the like). Server up/down, proxy restarts and account links go to the first one.
  Keep both channels private.
- `/ban <player> [time] [reason]`, `/unban <player>` (permission `lettucediscord.ban`).
- Linked accounts (tickets, or `/link`) that are muted or banned are timed out in the public Discord (`guild-id`) only. `rank-roles` maps
  LuckPerms groups to roles. The bot needs Moderate Members and Manage Roles, with its role above theirs.

## Audit log

The public Discord gets a staff only `#audit-log` under **Admin** (made automatically): joins and leaves, voice joins,
leaves, moves, streams and cameras, message edits and deletes, and everything in Discord's own audit log (roles,
nicknames, timeouts, bans, channels, invites and so on) with who did it. The bot needs **View Audit Log**.
Message text is only known for messages sent since the proxy last started (the latest 5000).
