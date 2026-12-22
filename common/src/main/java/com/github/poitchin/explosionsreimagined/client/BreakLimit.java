package com.github.poitchin.explosionsreimagined.client;

/**
 * Keeps blocks that break by the hundred from crowding out the blast that broke them. Snow, grass or leaf litter that
 * loses its ground makes a sound and dozens of particles for every block. Together they take all that the game can play
 * or draw at once, and the boom and the cloud's cap, a moment later, get none. A part of them looks and sounds the same.
 */
public final class BreakLimit {
    public static final BreakLimit SOUNDS = new BreakLimit(32, 25);
    /** A block throws up to 64 particles, and the game starts to turn new ones away at 12288. */
    public static final BreakLimit PARTICLES = new BreakLimit(128, 20);

    private final int most;
    /** How long until there is room for one more, in milliseconds. */
    private final int each;
    private long paidUntil;

    BreakLimit(int most, int each) {
        this.most = most;
        this.each = each;
    }

    /** Whether there is room for one more block breaking now. Uses up the room if so. */
    public boolean hasRoom(long millis) {
        long from = Math.max(this.paidUntil, millis);
        if (from - millis > (long) (this.most - 1) * this.each) {
            return false;
        }
        this.paidUntil = from + this.each;
        return true;
    }
}
