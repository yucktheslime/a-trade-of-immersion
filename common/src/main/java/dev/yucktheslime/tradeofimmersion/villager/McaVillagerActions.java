package dev.yucktheslime.tradeofimmersion.villager;

import dev.yucktheslime.tradeofimmersion.TradeOfImmersion;
import dev.yucktheslime.tradeofimmersion.action.ActionExecutor;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.MoveState;
import net.conczin.mca.entity.interaction.Constraint;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Runs validated villager actions ({@link McaActions}) through MCA Reborn's own interaction handler,
 * {@code VillagerEntityMCA#getInteractions().handle(player, command)}: the same call MCA makes when the player presses
 * the button in the Interact screen ({@code InteractionVillagerMessage}). The player the villager answered is the one
 * MCA acts for (the villager follows them, works for them). Every MCA call lives here so an MCA change breaks one file.
 *
 * <p>Unlike MCA's packet handler this never calls {@code stopInteracting()}, so it cannot close a screen the player
 * has open. Gates mirror MCA's button constraints: chores need the villager to be family (not a baby) or a hired
 * mercenary.
 */
public final class McaVillagerActions {
    private McaVillagerActions() {
    }

    /** Runs the planned actions in order; one result per action (rejected ones included as failures). */
    public static List<ActionExecutor.Result> run(VillagerEntityMCA v, ServerPlayer player, McaActions.Plan plan) {
        List<ActionExecutor.Result> out = new ArrayList<>();
        for (McaActions.Rejected r : plan.rejected()) out.add(new ActionExecutor.Result(r.action(), false, "not an allowed action: " + r.reason()));
        if (v == null || player == null || !v.isAlive()) return out;
        for (McaActions.Planned p : plan.actions()) out.add(runOne(v, player, p));
        return out;
    }

    static ActionExecutor.Result runOne(VillagerEntityMCA v, ServerPlayer player, McaActions.Planned p) {
        McaActions.Spec spec = McaActions.spec(p.action());
        if (spec == null || p.mcaCommand() == null) return new ActionExecutor.Result(p.action(), false, "not an allowed action");
        try {
            if (spec.gate() == McaActions.Gate.FAMILY_OR_HIRED && !familyOrHired(v, player)) {
                return new ActionExecutor.Result(p.action(), false, "only family or a hired villager does chores for you");
            }
            String already = alreadyDone(v, player, p.action());
            if (already != null) return new ActionExecutor.Result(p.action(), true, already);
            if (McaActions.RIDE_ALONG.equals(p.action()) && v.isPassenger()) return new ActionExecutor.Result(p.action(), true, "already riding");
            if (McaActions.STOP_RIDING.equals(p.action()) && !v.isPassenger()) return new ActionExecutor.Result(p.action(), true, "not riding anything");
            v.getInteractions().handle(player, p.mcaCommand());
            return new ActionExecutor.Result(p.action(), true, describe(v, player, p));
        } catch (Throwable t) {
            TradeOfImmersion.LOGGER.debug("MCA villager action {} failed", p.action(), t);
            return new ActionExecutor.Result(p.action(), false, "MCA refused: " + t.getClass().getSimpleName());
        }
    }

    private static boolean familyOrHired(VillagerEntityMCA v, ServerPlayer player) {
        try {
            if (Constraint.MERCENARY.test(v, player)) return true;
            return Constraint.FAMILY.test(v, player) && Constraint.NOT_BABY.test(v, player);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Null, or why the action is already the villager's state (reported as handled, nothing sent to MCA). */
    private static String alreadyDone(VillagerEntityMCA v, ServerPlayer player, String action) {
        MoveState m;
        try {
            m = v.getVillagerBrain().getMoveState();
        } catch (Throwable t) {
            return null;
        }
        return switch (action) {
            case McaActions.FOLLOW -> m == MoveState.FOLLOW && Constraint.FOLLOWING.test(v, player) ? "already following" : null;
            case McaActions.STAY -> m == MoveState.STAY ? "already staying" : null;
            case McaActions.WANDER -> m == MoveState.MOVE ? "already going about their day" : null;
            default -> null;
        };
    }

    private static String describe(VillagerEntityMCA v, ServerPlayer player, McaActions.Planned p) {
        String who = player.getGameProfile().getName();
        return switch (p.action()) {
            case McaActions.FOLLOW -> "follows " + who;
            case McaActions.STAY -> "waits here";
            case McaActions.WANDER -> "goes about their day";
            case McaActions.GO_HOME -> "heads home";
            case McaActions.RIDE_ALONG -> v.isPassenger() ? "rides along" : "found nothing to ride";
            case McaActions.STOP_RIDING -> "gets off";
            case McaActions.WORK -> "starts " + p.value() + " for " + who;
            case McaActions.STOP_WORKING -> "stops working";
            default -> p.action();
        };
    }

    /** A note for the villager's own log about what it did ("(follows Steve)"); empty when nothing happened. */
    public static String logNote(List<ActionExecutor.Result> results) {
        List<String> parts = new ArrayList<>();
        for (ActionExecutor.Result r : results) if (r.ok()) parts.add(r.text());
        return parts.isEmpty() ? "" : "(" + String.join("; ", parts) + ")";
    }

}
