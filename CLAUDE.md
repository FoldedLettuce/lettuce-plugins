# lettuce-plugins

See README.md for layout, building and releasing.

Standard for every new or changed command: add it to help and give it full tab completion in the same change.
Details are under "Command standard" in README.md.

Shared commands: when one handler serves several commands (`/lg sg`, `/lg cr`, `/lg oitc`), every message, help line and
tab completion must follow the command that was typed. Build those names with `cmd(type)`, never as literal text.

New game modes: every new mode goes into stats in the same change. Add it to `Stats.MODES`, record each finished game
(including players who leave early), and give `/stats` lines that fit the mode.

Merging: when the owner asks for a feature or fix, build it on a branch, open a PR and merge it into `main` once the PR
build passes, without waiting to be asked. Don't merge a failing build. Afterwards, check that the `main` build
published the release and report the jar name.

Deploy notes: whenever you update a plugin, tell the owner exactly which servers need `aup update` and a restart,
listed by server, with any jars to add or remove by hand.
