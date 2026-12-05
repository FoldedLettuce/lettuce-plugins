# LettuceParkour

Lobby parkour that plays like Hypixel's. Runs on any Paper backend (Lobby, Games).

- Step on the gold start plate to begin, hit the iron checkpoints in order, finish on the gold end plate
- Hotbar slots 4-6 during a run: last checkpoint, reset, cancel
- A run fails on flying, teleporting, skipping a checkpoint, elytra, riptide, riding, speed or jump effects,
  or switching to creative or spectator. Fall damage is off during a run, and the void sends you to your checkpoint
- Best times are shown over the start plate, with an optional top 10 board

## Setting up a course

1. `/parkour create lobby`
2. Stand at the start, `/parkour setstart lobby`
3. At each checkpoint in order, `/parkour addcheckpoint lobby`
4. At the finish, `/parkour setend lobby`
5. Optional: `/parkour sethologram lobby` for a leaderboard
6. Optional: stand behind the start plate, facing it, and `/parkour setrespawn lobby`. Reset (and last checkpoint
   before you've reached one) puts you there, and stepping on the plate resets the timer. `removerespawn` undoes it

`/parkour help` lists everything (`/pk` works too). Setup needs `lettuceparkour.admin` (op by default).
Remove the old Parkour plugin first, both use `/parkour`.
