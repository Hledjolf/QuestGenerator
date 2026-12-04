package questgenerator.hytale;

import buffeffects.api.ActiveApplication;
import buffeffects.api.ApplyOptions;
import buffeffects.api.ApplyResult;
import buffeffects.api.BuffEffects;
import buffeffects.api.BuffEffectsApi;
import buffeffects.api.CureRequest;
import buffeffects.api.EffectInfo;
import buffeffects.api.ListFilter;
import buffeffects.api.RemoveResult;
import buffeffects.api.Selector;
import java.util.ArrayList;
import java.util.List;

/**
 * Every call QuestGenerator makes to BuffEffects (boons.md; BuffEffects' docs/api-java.md): boon rewards,
 * {@code apply_effect}, {@code remove_effect} and {@code cure_effects}. It's the only class that names
 * {@code buffeffects.api}, and it's touched only once BuffEffects is known to be loaded ({@link #find}), so
 * QuestGenerator runs the same without it: boons are then skipped with a line in {@code quests.log}.
 *
 * <p>QuestGenerator's applications carry a source id {@code questgenerator:<quest>#<instance>:<what>}, so a step's
 * or a quest's own can be taken off again without touching anyone else's.
 */
final class Boons implements questgenerator.run.Game.Effects {
    static final String CALLER = "Hledjolf:QuestGenerator";
    static final String MOD = "Hledjolf:BuffEffects";

    private BuffEffects api;

    private Boons() {}

    /** Null when BuffEffects isn't installed (or is too old to have its API). */
    static Boons find() {
        boolean loaded = false;
        for (com.hypixel.hytale.server.core.plugin.PluginBase p : com.hypixel.hytale.server.core.plugin.PluginManager.get().getPlugins()) {
            if (MOD.equals(p.getIdentifier().toString())) loaded = true;
        }
        if (!loaded) return null;
        try {
            Boons b = new Boons();
            b.api();
            return b;
        } catch (LinkageError e) {
            return null;
        }
    }

    /** The API, looked up again until BuffEffects has set up (null before then). */
    private BuffEffects api() {
        if (api == null) api = BuffEffectsApi.forCaller(CALLER);
        return api;
    }

    String version() {
        BuffEffects b = api();
        return b == null ? "not ready" : b.apiVersion();
    }

    /** Applies an effect; returns null when applied, otherwise why not (BuffEffects' refusal code and words). */
    @Override
    public String apply(String target, String effect, Double seconds, Double strength, String sourceId) {
        BuffEffects b = api();
        if (b == null) return "not_ready: BuffEffects hasn't finished starting";
        ApplyOptions o = ApplyOptions.none().withSource(sourceId);
        if (seconds != null) o = o.withDuration(seconds);
        if (strength != null) o = o.withStrength(strength);
        ApplyResult r = b.apply(target, effect, o);
        return r.applied() ? null : r.code() + (r.message() == null ? "" : ": " + r.message());
    }

    /**
     * Takes off QuestGenerator's own applications on a target whose source id starts with {@code sourcePrefix}
     * (and of {@code effect}, unless null). Returns how many came off.
     */
    @Override
    public int remove(String target, String sourcePrefix, String effect) {
        BuffEffects b = api();
        if (b == null) return 0;
        int n = 0;
        for (ActiveApplication a : b.active(target)) {
            if (!CALLER.equals(a.caller()) || a.sourceId() == null || !a.sourceId().startsWith(sourcePrefix)) continue;
            if (effect != null && !matches(a.effect(), effect)) continue;
            RemoveResult r = b.remove(target, Selector.application(a.applicationId()));
            n += r.removed().size();
        }
        return n;
    }

    /** Cures by cure tags and/or effect ids (any source's, as BuffEffects allows). Returns how many came off. */
    @Override
    public int cure(String target, List<String> tags, List<String> effects) {
        BuffEffects b = api();
        if (b == null) return 0;
        CureRequest c = new CureRequest(false, tags == null ? List.of() : List.copyOf(tags), effects == null ? List.of() : List.copyOf(effects),
                null, null, null);
        return b.cure(target, c).removed().size();
    }

    /** The boons on offer (every effect tagged {@code boon}, any mod's), for the constructor's reward picker. */
    List<String> boons() {
        BuffEffects b = api();
        if (b == null) return List.of();
        return new ArrayList<>(b.list(new ListFilter(null, null, "boon", null, null, null)));
    }

    /** An effect's rating in steps (BuffEffects' rater), or null when it isn't loaded or isn't rated. */
    Double steps(String effect) {
        BuffEffects b = api();
        EffectInfo i = b == null ? null : b.describe(effect);
        return i == null || !i.rated() ? null : i.derivedSteps();
    }

    /** An effect's display name (its lang key resolved by BuffEffects), or the id when it isn't loaded. */
    String name(String effect) {
        BuffEffects b = api();
        EffectInfo i = b == null ? null : b.describe(effect);
        return i == null || i.name() == null ? effect : i.name();
    }

    /** Whether an application's effect is the one named: a full id, or the same id within its mod. */
    static boolean matches(String applied, String named) {
        if (applied == null) return false;
        if (applied.equals(named)) return true;
        int slash = applied.indexOf('/');
        return named.indexOf('/') < 0 && slash >= 0 && applied.substring(slash + 1).equals(named);
    }
}
