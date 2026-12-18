package questgenerator.hytale;

import com.hypixel.hytale.server.npc.NPCPlugin;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;
import questgenerator.load.Creatures;

/** What {@code hytale:creature} covers, for the boot log and {@code /quest creatures}. */
final class CreatureList {
    /** Names on one chat line. */
    static final int PER_LINE = 12;

    private CreatureList() {
    }

    /** One line for the log: the files, and how many groups and names they hold. */
    static String summary(Creatures c) {
        if (c.sources().isEmpty()) return "no creature files, so " + HytaleHost.CREATURE + " matches nothing";
        List<String> from = new ArrayList<>();
        int roles = 0;
        int out = 0;
        for (Creatures.Source s : c.sources()) {
            from.add(s.mod() + " (" + s.file() + ")");
            roles += s.roles().size();
            out += s.leaveOut().size();
        }
        return HytaleHost.CREATURE + " from " + String.join(", ", from) + ": " + c.groups().size() + " groups, " + roles + " roles named, " + out + " left out";
    }

    /** "; 414 of the 1149 roles here count", or nothing before NPCs are loaded. */
    static String counted(Creatures c) {
        List<String> all = roles();
        if (all.isEmpty()) return "";
        int n = 0;
        for (String r : all) {
            if (c.covers(r, HytaleHost::inNpcGroup)) n++;
        }
        return "; " + n + " of the " + all.size() + " roles here count";
    }

    /** Every NPC role the server knows, sorted; empty before NPCs are loaded. */
    static List<String> roles() {
        try {
            NPCPlugin np = NPCPlugin.get();
            if (np == null) return List.of();
            List<String> all = new ArrayList<>(np.getRoleTemplateNames(true));
            all.sort(String.CASE_INSENSITIVE_ORDER);
            return all;
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    /** {@code /quest creatures [role]}: with a role, whether it counts and why; without, the whole list. */
    static List<String> lines(Creatures c, List<String> roles, String role, BiPredicate<String, String> inGroup) {
        List<String> out = new ArrayList<>();
        if (role != null) {
            String known = null;
            for (String r : roles) {
                if (r.equalsIgnoreCase(role)) known = r;
            }
            String name = known == null ? role : known;
            boolean yes = c.covers(name, inGroup);
            out.add(name + (yes ? " counts" : " doesn't count") + " as " + HytaleHost.CREATURE + ": " + c.why(name, inGroup)
                    + (known == null && !roles.isEmpty() ? ". No role of that name is loaded here." : "."));
            return out;
        }
        out.add(summary(c) + ".");
        if (c.sources().isEmpty()) return out;
        List<String> groups = new ArrayList<>();
        List<String> left = new ArrayList<>();
        for (Creatures.Source s : c.sources()) {
            groups.addAll(s.groups());
            left.addAll(s.leaveOut());
        }
        out.add("Groups: " + String.join(", ", groups));
        out.add("Left out: " + String.join(", ", left));
        List<String> yes = new ArrayList<>();
        for (String r : roles) {
            if (c.covers(r, inGroup)) yes.add(r);
        }
        out.add(yes.size() + " of the " + roles.size() + " roles here count:");
        for (int i = 0; i < yes.size(); i += PER_LINE) out.add("  " + String.join(", ", yes.subList(i, Math.min(yes.size(), i + PER_LINE))));
        return out;
    }
}
