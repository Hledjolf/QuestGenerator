package questgenerator.api;

import java.util.List;

/**
 * One occasion that's on today, as an {@link OccasionSource} reports it (operators.md, "Register an occasion source").
 *
 * @param id the occasion's name ({@code christmas}); each other name it answers to ({@code Also}) is its own entry
 * @param occurrence this occurrence's id ({@code christmas@2026-12-25}): occasion quests start once per occurrence
 * @param kind {@link #HOLIDAY} or {@link #PERSONAL}
 * @param people for a personal occasion, the player ids it's on for; empty for a holiday
 */
public record Occasion(String id, String occurrence, String kind, List<String> people) {
    public static final String HOLIDAY = "holiday";
    public static final String PERSONAL = "personal";

    public Occasion {
        people = people == null ? List.of() : List.copyOf(people);
    }

    /** Whether it's on for this player (null: for anyone). */
    public boolean onFor(String player) {
        return !PERSONAL.equals(kind) || player == null || people.contains(player);
    }
}
