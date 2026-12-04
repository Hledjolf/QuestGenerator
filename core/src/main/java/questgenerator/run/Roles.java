package questgenerator.run;

import java.util.Map;
import questgenerator.model.Node;

/**
 * {@code swap_role} (quest-format.md 8): an alias's NPC becomes one of another role, where it stands, and the alias names
 * it. With {@code restore}, an NPC the quest didn't spawn gets its own role back when the quest is over, now or as soon
 * as it loads; the role it had is kept in the instance's ledger, so a restart doesn't lose it.
 */
final class Roles {
    static final String GROUP = "~role";

    private final Director d;

    Roles(Director d) {
        this.d = d;
    }

    /** The start of the ledger entry for an NPC's own role. */
    static String prefix(String entity) {
        return "role|" + entity + "|";
    }

    void swap(Host.Action a) {
        Instance in = a.instance();
        Node n = a.action();
        String alias = n.text("alias");
        String npc = in.alias(alias);
        String to = Things.role(Director.thingOf(in, n.text("to")));
        if (npc == null || to == null) {
            d.log(in, "swap_role at " + n.pointer() + ": " + (npc == null ? "alias " + alias + " isn't filled" : "no single role bound to " + n.text("to")));
            return;
        }
        if (!d.game.roleLoaded(to)) {
            d.log(in, "swap_role at " + n.pointer() + ": NPC role " + to + " isn't loaded");
            return;
        }
        String was = d.game.role(npc);
        String now = was == null ? null : d.game.swapRole(npc, to);
        if (now == null) {
            d.log(in, "swap_role " + alias + " to " + to + ": the NPC isn't here");
            return;
        }
        if (!now.equals(npc)) in.fillAlias(alias, now);
        d.game.spawned(now, to);
        Node node = in.quest.aliases().get(alias);
        boolean ours = node != null && "spawn".equals(node.text("fill")) && node.flag("despawn");
        boolean kept = in.ledger().keySet().stream().anyMatch(k -> k.startsWith(prefix(npc)));
        if (n.flag("restore") && !ours && !kept) in.recordSpawn(GROUP, prefix(now) + was);
        d.log(in, "swap_role " + alias + ": " + was + " is now " + to);
    }

    /** The quest is over: NPCs it didn't spawn get their own roles back. */
    void ended(Instance in) {
        for (Map.Entry<String, String> e : in.ledger().entrySet()) {
            if (!GROUP.equals(e.getValue())) continue;
            String[] parts = parts(e.getKey());
            if (parts == null) continue;
            d.game.restoreRole(parts[0], parts[1]);
            d.log(in, "cleanup: " + parts[0] + " is " + parts[1] + " again");
        }
    }

    /** {@code role|<entity>|<role>} as {entity, role}, or null. */
    private static String[] parts(String key) {
        int a = key.indexOf('|');
        int b = a < 0 ? -1 : key.indexOf('|', a + 1);
        return b < 0 ? null : new String[] {key.substring(a + 1, b), key.substring(b + 1)};
    }
}
