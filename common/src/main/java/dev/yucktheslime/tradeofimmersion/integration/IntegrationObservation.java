package dev.yucktheslime.tradeofimmersion.integration;

import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Bounded, version-one game facts. Never arbitrary text or player-selected instructions. */
public record IntegrationObservation(UUID id, long time, String source, Kind kind, UUID subjectId,
                                     String previousName, String previousRace, Form previousForm,
                                     String currentName, String currentRace, Form currentForm,
                                     boolean monsterOrigin, UUID actorId, String actorName) {
    public enum Kind { NAMED, EVOLVED, TRANSFORMED, HELPED, ATTACKED }
    public enum Form { BEAST, HUMANOID, OTHER }
    private static final Pattern MOD = Pattern.compile("[a-z][a-z0-9_]{1,63}");
    private static final Pattern RACE = Pattern.compile("[a-z0-9_.-]{1,32}:[a-z0-9_./-]{1,48}");
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} _'’-]{0,39}");

    static boolean sourceId(String value) { return value != null && MOD.matcher(value).matches(); }
    static boolean raceId(String value) { return value != null && RACE.matcher(value).matches(); }
    static boolean name(String value) { return value != null && NAME.matcher(value).matches(); }
    private static boolean clean(String value, Predicate<String> sensitive) {
        return value != null && !sensitive.test(value);
    }

    public boolean valid(Predicate<String> sensitive) {
        if (id == null || time < 0 || !sourceId(source) || kind == null || subjectId == null
                || !raceId(previousRace) || !raceId(currentRace) || previousForm == null || currentForm == null
                || !name(previousName) || !name(currentName) || actorName == null
                || (actorId == null ? !actorName.isEmpty() : (!name(actorName) || actorId.equals(subjectId)))) return false;
        for (String value : List.of(source, previousName, previousRace, currentName, currentRace, actorName))
            if (!clean(value, sensitive)) return false;
        // Require evidence of a real state transition; never turn a repeating callback into a memory.
        return switch (kind) {
            case NAMED -> actorId != null && !previousName.equals(currentName);
            case EVOLVED -> !previousRace.equals(currentRace);
            case TRANSFORMED -> previousForm != currentForm;
            case HELPED, ATTACKED -> monsterOrigin && actorId != null
                    && previousName.equals(currentName) && previousRace.equals(currentRace) && previousForm == currentForm;
        };
    }

    private static String pretty(String id) {
        return id.substring(id.indexOf(':') + 1).replace('_', ' ').replace('/', ' ');
    }
    private static String form(Form form) { return form.name().toLowerCase(Locale.ROOT); }

    /** Keep UUIDs in local records, not in prose or backend context. */
    public String summary() {
        String actor = actorId == null ? "" : actorName;
        return switch (kind) {
            case NAMED -> actor + " named " + previousName + " (" + pretty(previousRace) + ") " + currentName + ".";
            case EVOLVED -> previousName + " (" + pretty(previousRace) + ") evolved into " + currentName
                    + " (" + pretty(currentRace) + ")" + (actor.isEmpty() ? "." : "; " + actor + " was involved.");
            case TRANSFORMED -> previousName + " (" + pretty(previousRace) + ") changed from " + form(previousForm)
                    + " to " + form(currentForm) + (previousRace.equals(currentRace) ? "" : " (" + pretty(currentRace) + ")")
                    + (actor.isEmpty() ? "." : "; " + actor + " was involved.");
            case HELPED -> currentName + " (" + pretty(currentRace) + ") helped " + actor + ".";
            case ATTACKED -> currentName + " (" + pretty(currentRace) + ") attacked " + actor + ".";
        };
    }
}
