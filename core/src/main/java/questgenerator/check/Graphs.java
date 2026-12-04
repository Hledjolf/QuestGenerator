package questgenerator.check;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Graph helpers for the checks. */
public final class Graphs {
    private Graphs() {}

    /**
     * Every cycle in a directed graph: one per strongly connected component with more than one member, or with a
     * self-loop. Members are in the graph's key order; cycles are ordered by their first member.
     */
    public static List<List<String>> cycles(Map<String, List<String>> graph) {
        // Tarjan's algorithm, iterative so a long chain can't overflow the stack.
        Map<String, Integer> index = new HashMap<>();
        Map<String, Integer> low = new HashMap<>();
        Deque<String> stack = new ArrayDeque<>();
        Set<String> onStack = new HashSet<>();
        List<List<String>> result = new ArrayList<>();
        int counter = 0;
        for (String root : graph.keySet()) {
            if (index.containsKey(root)) continue;
            Deque<Object[]> work = new ArrayDeque<>();
            work.push(new Object[] {root, 0});
            index.put(root, counter);
            low.put(root, counter);
            counter++;
            stack.push(root);
            onStack.add(root);
            while (!work.isEmpty()) {
                Object[] frame = work.peek();
                String v = (String) frame[0];
                int i = (Integer) frame[1];
                List<String> next = graph.getOrDefault(v, List.of());
                if (i < next.size()) {
                    frame[1] = i + 1;
                    String w = next.get(i);
                    if (!graph.containsKey(w)) continue;
                    if (!index.containsKey(w)) {
                        index.put(w, counter);
                        low.put(w, counter);
                        counter++;
                        stack.push(w);
                        onStack.add(w);
                        work.push(new Object[] {w, 0});
                    } else if (onStack.contains(w)) {
                        low.put(v, Math.min(low.get(v), index.get(w)));
                    }
                    continue;
                }
                work.pop();
                if (!work.isEmpty()) {
                    String parent = (String) work.peek()[0];
                    low.put(parent, Math.min(low.get(parent), low.get(v)));
                }
                if (!low.get(v).equals(index.get(v))) continue;
                Set<String> component = new HashSet<>();
                String w;
                do {
                    w = stack.pop();
                    onStack.remove(w);
                    component.add(w);
                } while (!w.equals(v));
                boolean selfLoop = graph.getOrDefault(v, List.of()).contains(v);
                if (component.size() > 1 || selfLoop) {
                    List<String> ordered = new ArrayList<>();
                    for (String k : graph.keySet()) {
                        if (component.contains(k)) ordered.add(k);
                    }
                    result.add(ordered);
                }
            }
        }
        List<String> keys = new ArrayList<>(graph.keySet());
        result.sort((a, b) -> Integer.compare(keys.indexOf(a.get(0)), keys.indexOf(b.get(0))));
        return result;
    }
}
