package com.daffacandi.honor.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Expands Iron Golem detection range (44 blocks) to intercept hostile mobs & raiders
 * early, prioritizes enemies threatening villagers, ignores thin line-of-sight blocks,
 * and boosts chase speed slightly when target is > 20 blocks away.
 * Fully compatible with mod-honor's OUTLAW player aggro logic.
 */
@Mixin(IronGolem.class)
public abstract class IronGolemAiMixin {
	@Unique
	private static final double HONOR$DETECT_RADIUS = 44.0;
	@Unique
	private static final double HONOR$FAR_CHASE_DIST_SQ = 20.0 * 20.0;

	@Inject(method = "createAttributes", at = @At("RETURN"))
	private static void honor$expandGolemFollowRange(CallbackInfoReturnable<AttributeSupplier.Builder> cir) {
		cir.getReturnValue().add(Attributes.FOLLOW_RANGE, HONOR$DETECT_RADIUS);
	}

	@Inject(method = "aiStep", at = @At("TAIL"))
	private void honor$proactiveVillageDefense(CallbackInfo ci) {
		IronGolem golem = (IronGolem) (Object) this;
		if (!(golem.level() instanceof ServerLevel sl) || !golem.isAlive()) return;
		if ((golem.tickCount % 10) != 0) return;

		// Ensure existing golems from older saves also receive the expanded FOLLOW_RANGE
		AttributeInstance followAttr = golem.getAttribute(Attributes.FOLLOW_RANGE);
		if (followAttr != null && followAttr.getBaseValue() < HONOR$DETECT_RADIUS) {
			followAttr.setBaseValue(HONOR$DETECT_RADIUS);
		}

		LivingEntity cur = golem.getTarget();
		// Never override active OUTLAW player targeting
		if (cur instanceof Player && cur.isAlive()) return;

		// Drop current monster target immediately if it enters water or goes underground
		if (cur instanceof Monster cm && cm.isAlive() && !isValidSurfaceTarget(sl, golem, cm)) {
			golem.setTarget(null);
			golem.getNavigation().stop();
			cur = null;
		}

		if (cur == null || !cur.isAlive()) {
			AABB box = golem.getBoundingBox().inflate(HONOR$DETECT_RADIUS);
			List<Monster> hostiles = sl.getEntitiesOfClass(Monster.class, box,
					m -> m.isAlive() && !(m instanceof Creeper) && isValidSurfaceTarget(sl, golem, m));
			if (hostiles.isEmpty()) return;

			Monster best = null;
			double bestScore = Double.MAX_VALUE;
			for (Monster m : hostiles) {
				double distSq = golem.distanceToSqr(m);
				boolean attackingVillager = m.getTarget() instanceof Villager;
				double score = attackingVillager ? (distSq * 0.25) : distSq;
				if (!attackingVillager && !sl.getEntitiesOfClass(Villager.class, m.getBoundingBox().inflate(10.0), LivingEntity::isAlive).isEmpty()) {
					score *= 0.55;
				}
				if (score < bestScore) {
					bestScore = score;
					best = m;
				}
			}
			if (best != null) {
				golem.setTarget(best);
				cur = best;
			}
		}

		// Slight chase speed boost when intercepting distant threats (> 20 blocks)
		if (cur instanceof Monster && cur.isAlive() && golem.distanceToSqr(cur) > HONOR$FAR_CHASE_DIST_SQ) {
			golem.getNavigation().moveTo(cur, 1.30);
		}
	}

	@Unique
	private static boolean isValidSurfaceTarget(ServerLevel sl, IronGolem golem, Monster m) {
		if (m.isUnderWater() || m.isInWater()) return false;
		if (sl.getFluidState(m.blockPosition().below()).is(FluidTags.WATER)) return false;
		if (Math.abs(m.getY() - golem.getY()) > 6.5) return false;
		if (sl.canSeeSky(m.blockPosition())) return true;
		// Allow indoor targets only when directly threatening/close to a villager
		if (m.getTarget() instanceof Villager) return true;
		return !sl.getEntitiesOfClass(Villager.class, m.getBoundingBox().inflate(6.0), LivingEntity::isAlive).isEmpty();
	}
}
