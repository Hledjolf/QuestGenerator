package questgenerator.run;

import questgenerator.model.Count;

/**
 * The instance's random numbers: SplitMix64 from the instance's seed, so a roll can be logged and replayed
 * (quest-format.md 1.5). Not for anything secret.
 */
public final class Rng {
    private long state;

    public Rng(long seed) {
        this.state = seed;
    }

    /** The state to save; {@code new Rng(state())} goes on with the same numbers. */
    public long state() {
        return state;
    }

    public long next() {
        long z = (state += 0x9E3779B97F4A7C15L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /** 1 to {@code sides}. */
    public long die(long sides) {
        return Long.remainderUnsigned(next(), sides) + 1;
    }

    /** Picks an index by whole weights. */
    public int pick(long[] weights) {
        long total = 0;
        for (long w : weights) total += w;
        long r = Long.remainderUnsigned(next(), total);
        for (int k = 0; k < weights.length; k++) {
            r -= weights[k];
            if (r < 0) return k;
        }
        return weights.length - 1;
    }

    /** Rolls a count; {@link Count.OfFact} isn't rolled here (it's read when progress is checked). */
    public long roll(Count c, int playersOnline) {
        if (c instanceof Count.Whole w) return w.value();
        if (c instanceof Count.Dice d) {
            long sum = 0;
            for (long k = 0; k < d.dice(); k++) sum += die(d.sides());
            return Math.max(0, (sum + d.plus()) * d.times());
        }
        if (c instanceof Count.Scaled s) {
            long n = roll(s.base(), playersOnline) + s.perPlayer() * playersOnline;
            n = Math.max(n, s.min());
            if (s.max() != null) n = Math.min(n, s.max());
            return n;
        }
        throw new IllegalArgumentException("a fact count isn't rolled");
    }
}
