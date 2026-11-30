package dev.yucktheslime.tradeofimmersion.villager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The actions an MCA villager may take from an AI conversation turn (0.6.3). Every one is a command of MCA Reborn's own
 * interaction handler ({@code VillagerCommandHandler#handle}), the same command MCA's Interact screen sends, so no
 * parallel villager action system exists here. This class is pure (no Minecraft types): names, aliases, the allowlist,
 * the Kagrenac protocol mapping and reply validation. {@link McaVillagerActions} runs the result through MCA.
 *
 * <p>Only commands that are safe for an NPC to decide on in conversation are listed. MCA commands that open a screen
 * or inventory (trade, inventory), take or give the player's items (gift, divorce papers, hire), change relationships
 * or family (procreate, divorce, adopt), punish (execute, pardon, slap), or rewrite the villager's home/workplace
 * (sethome, setworkplace) are refused even when a config names them ({@link #FORBIDDEN}).
 */
public final class McaActions {
    private McaActions() {
    }

    /** Who may ask for this action through the AI, mirroring the constraints on MCA's own Interact buttons. */
    public enum Gate {
        /** MCA shows the button to every player (follow, stay, move, go home, ride along). */
        ANYONE,
        /** MCA's Work menu: the villager is family (and not a baby) or a hired mercenary. */
        FAMILY_OR_HIRED
    }

    /**
     * One villager action.
     *
     * @param name       the name the AI and the config use
     * @param mcaCommand the MCA interaction command ({@code null} for {@code work}, whose command is the chore)
     * @param needsValue whether it takes one argument
     * @param gate       who may ask for it
     * @param hint       when the model should use it
     */
    public record Spec(String name, String mcaCommand, boolean needsValue, Gate gate, String hint) {
    }

    /** One validated action, ready for MCA: its name, the MCA command to send, and the argument (or ""). */
    public record Planned(String action, String mcaCommand, String value, String proto) {
    }

    public record Rejected(String action, String reason, String proto) {
    }

    public record Plan(List<Planned> actions, List<Rejected> rejected) {
    }

    public static final String FOLLOW = "follow", STAY = "stay", WANDER = "wander", GO_HOME = "go_home",
            RIDE_ALONG = "ride_along", STOP_RIDING = "stop_riding", WORK = "work", STOP_WORKING = "stop_working";

    private static final Map<String, Spec> SPECS = new LinkedHashMap<>();

    static {
        add(new Spec(FOLLOW, "follow", false, Gate.ANYONE, "only when you agree to come along with and follow the player"));
        add(new Spec(STAY, "stay", false, Gate.ANYONE, "only when you agree to wait right here"));
        add(new Spec(WANDER, "move", false, Gate.ANYONE, "only when you stop following or waiting and go back to your own day"));
        add(new Spec(GO_HOME, "gohome", false, Gate.ANYONE, "only when you decide to go home now"));
        add(new Spec(RIDE_ALONG, "ridehorse", false, Gate.ANYONE, "only when you agree to ride along with the player on their mount, boat or a saddled mount nearby"));
        add(new Spec(STOP_RIDING, "ridehorse", false, Gate.ANYONE, "only when you get off the mount or boat you are riding"));
        add(new Spec(WORK, null, true, Gate.FAMILY_OR_HIRED, "only when you agree to do a chore for the player: harvesting, chopping, hunting or fishing"));
        add(new Spec(STOP_WORKING, "stopworking", false, Gate.FAMILY_OR_HIRED, "only when you agree to stop the chore you are doing"));
    }

    private static void add(Spec s) {
        SPECS.put(s.name(), s);
    }

    /** MCA chores ({@code Chore} friendly names), the only values {@code work} takes. */
    public static final List<String> CHORES = List.of("harvesting", "chopping", "hunting", "fishing");

    /** Names a model or a player might use for the same action. */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("follow_player", FOLLOW), Map.entry("follow_me", FOLLOW),
            Map.entry("hold_position", STAY), Map.entry("wait", STAY),
            Map.entry("move", WANDER), Map.entry("roam", WANDER), Map.entry("stop_following", WANDER),
            Map.entry("gohome", GO_HOME), Map.entry("home", GO_HOME),
            Map.entry("ridehorse", RIDE_ALONG), Map.entry("ride", RIDE_ALONG), Map.entry("mount", RIDE_ALONG),
            Map.entry("dismount", STOP_RIDING),
            Map.entry("chore", WORK), Map.entry("mca_chore", WORK),
            Map.entry("stopworking", STOP_WORKING), Map.entry("stop_job", STOP_WORKING), Map.entry("stop_chore", STOP_WORKING));

    private static final Map<String, String> CHORE_ALIASES = Map.ofEntries(
            Map.entry("harvest", "harvesting"), Map.entry("farm", "harvesting"), Map.entry("farming", "harvesting"),
            Map.entry("chop", "chopping"), Map.entry("woodcutting", "chopping"), Map.entry("lumber", "chopping"),
            Map.entry("hunt", "hunting"), Map.entry("fish", "fishing"));

    /** MCA interaction commands never run from an AI turn, whatever a config says. */
    public static final Set<String> FORBIDDEN = Set.of("trade", "inventory", "gift", "adopt", "procreate", "divorcepapers",
            "divorceconfirm", "divorce", "execute", "pardon", "stay_in_village", "hire_short", "hire_long", "hire", "infected",
            "slap", "apologize", "sethome", "setworkplace", "pick_up", "armor", "profession", "location", "marry");

    /** The default allowlist: every listed action. */
    public static final List<String> DEFAULT_ALLOWED = List.copyOf(SPECS.keySet());

    /** Max actions run from one villager reply. */
    public static final int HARD_MAX_PER_REPLY = 3;

    /** Movement actions: one reply may carry at most one of these (they replace each other in MCA). */
    private static final Set<String> MOVEMENT = Set.of(FOLLOW, STAY, WANDER, GO_HOME);

    public static Spec spec(String name) {
        return SPECS.get(name);
    }

    public static List<Spec> specs() {
        return List.copyOf(SPECS.values());
    }

    /** The canonical action name for a name or alias, or null when it is not a villager action. */
    public static String canonical(String raw) {
        if (raw == null) return null;
        String n = raw.trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_');
        if (n.isEmpty() || FORBIDDEN.contains(n)) return null;
        if (SPECS.containsKey(n)) return n;
        String a = ALIASES.get(n);
        if (a != null) return a;
        String chore = CHORE_ALIASES.getOrDefault(n, n);
        return CHORES.contains(chore) ? WORK : null;
    }

    /** The MCA chore for a value ("fish", "Fishing", "farm"...), or null. */
    public static String chore(String raw) {
        if (raw == null) return null;
        String n = raw.trim().toLowerCase(Locale.ROOT);
        n = CHORE_ALIASES.getOrDefault(n, n);
        return CHORES.contains(n) ? n : null;
    }

    /** The configured allowlist as canonical names, in catalog order; unknown and forbidden names are dropped. */
    public static List<String> allowed(List<String> configured) {
        if (configured == null) return List.of();
        List<String> want = new ArrayList<>();
        for (String s : configured) {
            String c = canonical(s);
            if (c != null && !want.contains(c)) want.add(c);
        }
        List<String> out = new ArrayList<>();
        for (String n : SPECS.keySet()) if (want.contains(n)) out.add(n);
        return out;
    }

    /** The MCA command for a planned action: the spec's command, or the chore for {@code work}. */
    public static String mcaCommand(String action, String value) {
        Spec s = SPECS.get(action);
        if (s == null) return null;
        if (WORK.equals(action)) return chore(value);
        return s.mcaCommand();
    }

    /**
     * Validates the actions of one villager reply ({@code {"action": name, "value": arg}} objects, the shape
     * {@code AiReply} parses; {@code chore}, {@code target} and {@code item} are accepted for the argument too).
     * Keeps only allowed names, a valid chore for {@code work}, no repeats, at most one movement action and at
     * most {@code max} actions (capped at {@link #HARD_MAX_PER_REPLY}).
     */
    public static Plan plan(List<JsonObject> raw, List<String> allowed, int max) {
        List<Planned> ok = new ArrayList<>();
        List<Rejected> bad = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return new Plan(ok, bad);
        int cap = Math.max(0, Math.min(HARD_MAX_PER_REPLY, max));
        List<String> allow = allowed == null ? List.of() : allowed;
        for (JsonObject a : raw) {
            String rawName = str(a, "action");
            if (rawName.isEmpty()) rawName = str(a, "name");
            String proto = str(a, "_proto");
            if (rawName.isEmpty()) continue;
            String n = canonical(rawName);
            if (n == null) {
                bad.add(new Rejected(rawName, "not a villager action", proto));
                continue;
            }
            String value = str(a, "value");
            if (value.isEmpty()) value = str(a, "chore");
            if (value.isEmpty()) value = str(a, "target");
            if (value.isEmpty()) value = str(a, "item");
            // "fish" as the action itself means work: fishing
            if (WORK.equals(n) && chore(value) == null && chore(rawName) != null) value = chore(rawName);
            if (!allow.contains(n)) {
                bad.add(new Rejected(n, "not on the villager allowlist", proto));
                continue;
            }
            if (WORK.equals(n)) {
                String c = chore(value);
                if (c == null) {
                    bad.add(new Rejected(n, value.isEmpty() ? "missing chore" : "unknown chore " + value, proto));
                    continue;
                }
                value = c;
            } else {
                value = "";
            }
            String finalN = n;
            if (ok.stream().anyMatch(p -> p.action().equals(finalN))) {
                bad.add(new Rejected(n, "repeated", proto));
                continue;
            }
            if (MOVEMENT.contains(n) && ok.stream().anyMatch(p -> MOVEMENT.contains(p.action()))) {
                bad.add(new Rejected(n, "only one of follow, stay, wander, go_home per reply", proto));
                continue;
            }
            if (ok.size() >= cap) {
                bad.add(new Rejected(n, "more than " + cap + " actions", proto));
                continue;
            }
            ok.add(new Planned(n, mcaCommand(n, value), value, proto));
        }
        return new Plan(ok, bad);
    }

    // ------------------------------------------------------------------ Kagrenac protocol

    /**
     * Protocol names a villager turn offers to the Kagrenac server for these allowed villager actions. Existing
     * protocol names are reused where they mean the same thing (follow_player, hold_position, mount, dismount, farm,
     * chop, stop_job), so the shipped server allowlist already covers them; {@code wander}, {@code go_home} and
     * {@code mca_chore} are new catalog names a server only returns once its {@code allowed_actions} lists them.
     */
    public static List<String> protocolNames(List<String> allowedCanonical) {
        List<String> out = new ArrayList<>();
        if (allowedCanonical == null) return out;
        for (String n : allowedCanonical) {
            switch (n) {
                case FOLLOW -> out.add("follow_player");
                case STAY -> out.add("hold_position");
                case WANDER -> out.add("wander");
                case GO_HOME -> out.add("go_home");
                case RIDE_ALONG -> out.add("mount");
                case STOP_RIDING -> out.add("dismount");
                case WORK -> {
                    out.add("farm");
                    out.add("chop");
                    out.add("mca_chore");
                }
                case STOP_WORKING -> out.add("stop_job");
                default -> {
                }
            }
        }
        return out;
    }

    /** Protocol actions whose argument is required for a villager turn. */
    public static boolean protocolNeedsValue(String proto) {
        return "mca_chore".equals(proto);
    }

    /** One protocol action as the villager action JSON ({@code action}, {@code value}, {@code _proto}), or null. */
    public static JsonObject fromProtocol(String proto, String value) {
        if (proto == null) return null;
        String v = value == null ? "" : value.trim();
        String action;
        String arg = "";
        switch (proto) {
            case "follow_player" -> action = FOLLOW;
            case "hold_position" -> action = STAY;
            case "wander" -> action = WANDER;
            case "go_home" -> action = GO_HOME;
            case "mount" -> action = RIDE_ALONG;
            case "dismount" -> action = STOP_RIDING;
            case "farm" -> {
                action = WORK;
                arg = "harvesting";
            }
            case "chop" -> {
                action = WORK;
                arg = "chopping";
            }
            case "mca_chore" -> {
                action = WORK;
                arg = v;
            }
            case "stop_job" -> action = STOP_WORKING;
            default -> {
                return null;
            }
        }
        JsonObject o = new JsonObject();
        o.addProperty("action", action);
        if (!arg.isEmpty()) o.addProperty("value", arg);
        o.addProperty("_proto", proto);
        return o;
    }

    /** The action list for an OpenAI-style villager prompt (one line per allowed action). */
    public static String promptList(List<String> allowedCanonical) {
        StringBuilder b = new StringBuilder();
        for (String n : allowedCanonical) {
            Spec s = SPECS.get(n);
            if (s == null) continue;
            b.append("- ").append(n);
            if (WORK.equals(n)) b.append(" (\"value\": ").append(String.join(" | ", CHORES)).append(")");
            b.append(": ").append(s.hint()).append('\n');
        }
        return b.toString();
    }

    private static String str(JsonObject o, String key) {
        if (o == null || !o.has(key)) return "";
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString().trim() : "";
    }
}
