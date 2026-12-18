package questgenerator.hytale;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Proxy;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;
import questgenerator.api.QuestGeneratorApi;

/**
 * QuestGenerator as Generous Operator's quest-progress source (from its 1.3): its Quests tab lists a player's active
 * quests and advances one past a stuck step, through our API's {@code activeQuests} and {@code advanceStep}. Reached
 * by reflection, so an older Generous Operator, without the slot, simply isn't offered it. Its records have our
 * records' fields, by name.
 */
final class QuestProgressSlot {
    private QuestProgressSlot() {}

    private static final String API = "generousoperator.api.";
    private static Method register;

    /** Registers our source; false when Generous Operator has no such slot (before 1.3) or isn't set up. */
    static boolean register() {
        try {
            ClassLoader loader = Class.forName(API + "GenerousOperatorApi").getClassLoader();
            Class<?> source = Class.forName(API + "QuestProgressSource", false, loader);
            Class<?> quest = Class.forName(API + "ActiveQuest", false, loader);
            Class<?> result = Class.forName(API + "AdvanceResult", false, loader);
            Method reg = Class.forName(API + "GenerousOperatorApi", false, loader).getMethod("registerQuestProgressSource", source);
            Object proxy = Proxy.newProxyInstance(loader, new Class<?>[] {source}, handler(quest, result));
            boolean ok = Boolean.TRUE.equals(reg.invoke(null, proxy));
            if (ok) register = reg;
            return ok;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            return false;
        }
    }

    /** Takes our source away again (Generous Operator also drops it when we shut down). */
    static void unregister() {
        Method reg = register;
        if (reg == null) return;
        try {
            reg.invoke(null, (Object) null);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // Generous Operator is gone already.
        }
        register = null;
    }

    static InvocationHandler handler(Class<?> quest, Class<?> result) {
        return (self, m, args) -> switch (m.getName()) {
            case "activeQuests" -> {
                QuestGeneratorApi api = QuestGeneratorApi.get();
                List<Object> out = new ArrayList<>();
                if (api != null) {
                    for (questgenerator.api.ActiveQuest q : api.activeQuests((String) args[0])) out.add(copy(q, quest));
                }
                yield out;
            }
            case "advanceStep" -> {
                QuestGeneratorApi api = QuestGeneratorApi.get();
                // From Generous Operator 1.3.0+dev.127 the option is its own argument, before the operator's name.
                boolean withOption = args.length >= 6;
                questgenerator.api.AdvanceResult r = api == null
                        ? new questgenerator.api.AdvanceResult(false, List.of(), false, "QuestGenerator is still starting")
                        : api.advanceStep((String) args[0], (String) args[1], (String) args[2], (String) args[3],
                                withOption ? (String) args[4] : null, (String) args[withOption ? 5 : 4]);
                yield copy(r, result);
            }
            case "hashCode" -> System.identityHashCode(self);
            case "equals" -> self == args[0];
            case "toString" -> "QuestGenerator's quest-progress source";
            default -> throw new UnsupportedOperationException(m.getName());
        };
    }

    /**
     * Our record as theirs: each of their components from ours of the same name, a list of our records as a list of
     * theirs (by its element type); one we don't have is null, false, 0 or an empty list, and one they don't have is
     * left out.
     */
    static Object copy(Record ours, Class<?> theirs) throws ReflectiveOperationException {
        RecordComponent[] parts = theirs.getRecordComponents();
        Class<?>[] types = new Class<?>[parts.length];
        Object[] values = new Object[parts.length];
        for (int k = 0; k < parts.length; k++) {
            types[k] = parts[k].getType();
            Object v = null;
            for (RecordComponent c : ours.getClass().getRecordComponents()) {
                if (c.getName().equals(parts[k].getName())) v = c.getAccessor().invoke(ours);
            }
            if (v instanceof List<?> list) {
                Class<?> element = elementType(parts[k]);
                List<Object> mapped = new ArrayList<>();
                for (Object o : list) mapped.add(o instanceof Record r && element != null && element.isRecord() ? copy(r, element) : o);
                v = mapped;
            }
            if (v == null && types[k] == boolean.class) v = false;
            if (v == null && types[k] == int.class) v = 0;
            if (v == null && types[k] == long.class) v = 0L;
            if (v == null && types[k] == List.class) v = List.of();
            values[k] = v;
        }
        Constructor<?> make = theirs.getDeclaredConstructor(types);
        return make.newInstance(values);
    }

    private static Class<?> elementType(RecordComponent part) {
        if (part.getGenericType() instanceof ParameterizedType t && t.getActualTypeArguments().length == 1
                && t.getActualTypeArguments()[0] instanceof Class<?> c) return c;
        return null;
    }
}
