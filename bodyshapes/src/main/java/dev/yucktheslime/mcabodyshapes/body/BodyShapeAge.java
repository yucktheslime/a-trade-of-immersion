package dev.yucktheslime.mcabodyshapes.body;

import dev.yucktheslime.mcabodyshapes.compat.ToiCompat;
import dev.yucktheslime.mcabodyshapes.compat.BodyOwnership;
import net.conczin.mca.entity.VillagerLike;
import net.conczin.mca.entity.ai.relationship.AgeState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * Hard adult-only rule for every body-shape write and render path.
 *
 * <p>Bust, seat, curves, hips, thighs, and the pregnancy belly must never
 * appear on MCA baby / toddler / child / teen villagers, or on a child
 * player / model. Non-MCA entities are also left alone, except an A Trade of
 * Immersion companion that is <b>explicitly female</b> and <b>explicitly adult</b>
 * ({@link ToiCompat}). A companion whose gender or age is unknown
 * stays unshaped; config defaults are not used. Only a fully
 * {@link AgeState#ADULT} villager (or a player whose MCA model is ADULT
 * or still {@link AgeState#UNASSIGNED}) is otherwise shapeable.
 */
public final class BodyShapeAge {
    private BodyShapeAge() {
    }

    /**
     * {@code true} only when this living entity may receive or render any
     * body-shape geometry. Config cannot override this.
     */
    public static boolean isShapeableAdult(Entity entity) {
        if (!BodyOwnership.owns(entity) || !(entity instanceof LivingEntity living) || living.isBaby()) {
            return false;
        }
        if (ToiCompat.isShapeable(entity)) {
            return true;
        }
        if (entity instanceof VillagerLike<?> villager) {
            AgeState age = villager.getAgeState();
            if (age == AgeState.ADULT) {
                return true;
            }
            // A player's MCA-styled model can be UNASSIGNED rather than ADULT.
            return false;
        }
        return false;
    }
}
