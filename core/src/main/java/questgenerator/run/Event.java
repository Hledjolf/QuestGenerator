package questgenerator.run;

import java.util.List;

/**
 * Something that happened in the game, which objectives (quest-format.md, 7.2), options' {@code on} (7.4) and
 * trigger entries (3.2) are matched against. The adapter fills in what it knows; the core decides what it counts
 * for. Game ids are as the game spells them; the host says whether one matches a quest's thing.
 *
 * <p>This is the whole event, handed to the one crediting path ({@code Instance.event}) whether or not anything
 * reads every part of it yet ("one progress path, with the whole event"): what isn't known is absent
 * (null or empty), never left out of the shape, so {@code while}, "how it was done", credit by proxy and witnesses
 * can read it later without touching the path.
 *
 * @param type   the objective type it can count for: {@code break}, {@code place}, {@code use}, {@code die},
 *               {@code discover}, {@code enter}, {@code leave}, {@code shoot}, {@code kill}, {@code damage},
 *               {@code affect}, {@code speak}, {@code craft}, {@code talk}, {@code reach}, {@code offer},
 *               {@code clear}
 * @param player the player who did it (for {@code damage} and {@code kill}, the one credited)
 * @param id     the game id involved: the block, the item crafted, shot with or offered, the NPC's role; or null
 * @param ref    the entity involved (an NPC, a spawn), as the host names entities; or null
 * @param pos    where it happened ({@code x, y, z}), or null
 * @param count  how many units: blocks broken, items crafted, damage dealt; 1 for most
 * @param names  the game's own names it carries: damage causes, zone or instance names, portal kinds, effect
 *               tags, and for {@code affect} the effect id first
 * @param text   for {@code speak}, what was said; for {@code talk}, the dialogue node reached; for {@code leave},
 *               {@code clear} and {@code reach}, the alias it's about (the host knows its own volumes); else null
 * @param instance for events about one instance's own area or spawner ({@code leave}, {@code clear}): its id;
 *               otherwise 0
 * @param held   the item or weapon in the actor's hand when it happened, as the game spells it; or null
 * @param attack the attack kind, where the game tells ({@code primary}, {@code charged}, {@code signature}); or null
 * @param owners the source's owner chain, nearest first, ending at the player credited: a projectile's shooter,
 *               later a summon's or an aura's owner. Empty when the player acted directly
 */
public record Event(String type, String player, String id, String ref, double[] pos, long count, List<String> names,
        String text, long instance, String held, String attack, List<String> owners) {

    public Event {
        names = names == null ? List.of() : List.copyOf(names);
        owners = owners == null ? List.of() : List.copyOf(owners);
        if (count <= 0) count = 1;
    }

    /** The shape before the held item, attack kind and owner chain (all absent). */
    public Event(String type, String player, String id, String ref, double[] pos, long count, List<String> names,
            String text, long instance) {
        this(type, player, id, ref, pos, count, names, text, instance, null, null, List.of());
    }

    public static Event of(String type, String player) {
        return new Event(type, player, null, null, null, 1, List.of(), null, 0);
    }

    public Event withId(String gameId) {
        return new Event(type, player, gameId, ref, pos, count, names, text, instance, held, attack, owners);
    }

    public Event withRef(String entity) {
        return new Event(type, player, id, entity, pos, count, names, text, instance, held, attack, owners);
    }

    public Event at(double... where) {
        return new Event(type, player, id, ref, where, count, names, text, instance, held, attack, owners);
    }

    public Event times(long n) {
        return new Event(type, player, id, ref, pos, n, names, text, instance, held, attack, owners);
    }

    public Event named(String... gameNames) {
        return new Event(type, player, id, ref, pos, count, List.of(gameNames), text, instance, held, attack, owners);
    }

    public Event saying(String what) {
        return new Event(type, player, id, ref, pos, count, names, what, instance, held, attack, owners);
    }

    public Event forInstance(long instanceId, String alias) {
        return new Event(type, player, id, ref, pos, count, names, alias, instanceId, held, attack, owners);
    }

    /** The item or weapon in the actor's hand (null: not known). */
    public Event holding(String item) {
        return new Event(type, player, id, ref, pos, count, names, text, instance, item, attack, owners);
    }

    /** The attack kind ({@code primary}, {@code charged}, {@code signature}; null: not known). */
    public Event attack(String kind) {
        return new Event(type, player, id, ref, pos, count, names, text, instance, held, kind, owners);
    }

    /** The source's owner chain, nearest first (a projectile's shooter, ...). */
    public Event ownedBy(String... chain) {
        return new Event(type, player, id, ref, pos, count, names, text, instance, held, attack, List.of(chain));
    }
}
