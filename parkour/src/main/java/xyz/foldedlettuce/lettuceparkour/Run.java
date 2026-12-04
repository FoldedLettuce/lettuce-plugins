package xyz.foldedlettuce.lettuceparkour;

import org.bukkit.inventory.ItemStack;

/** One player's run in progress, plus what to give back afterwards. */
final class Run {
    final Course course;
    long started = System.nanoTime();
    /** checkpoints reached so far */
    int reached = 0;
    /** what was in the three item slots before the run */
    final ItemStack[] saved = new ItemStack[3];
    boolean couldFly;
    float walkSpeed;
    long lastItemUse;

    Run(Course course) {
        this.course = course;
    }

    long millis() {
        return (System.nanoTime() - started) / 1_000_000L;
    }
}
