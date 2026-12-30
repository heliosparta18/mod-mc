package com.daffacandi.honor.mixin;

import com.daffacandi.honor.ReputationManager;
import com.daffacandi.honor.ReputationTier;
import com.daffacandi.honor.VillageRandomEventManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.golem.IronGolem;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts all IronGolem targeting paths (RevengeGoal, DefendVillageTargetGoal,
 * sweep-attack retaliation, vanilla gossip) so Iron Golems never attack players
 * at Neutral or higher reputation, or while a temporary truce/grace period is active.
 */
@Mixin(Mob.class)
public abstract class IronGolemMixin {
	@Inject(method = "setTarget", at = @At("HEAD"), cancellable = true)
	private void honor$blockGolemTargetOnGoodPlayer(@Nullable LivingEntity target, CallbackInfo ci) {
		if (!((Object) this instanceof IronGolem golem) || !(target instanceof ServerPlayer sp)) {
			return;
		}
		ReputationTier tier = ReputationTier.fromScore(ReputationManager.get(sp.getUUID()).honorScore);
		String vKey = VillageRandomEventManager.villageKey(sp.blockPosition());
		boolean protectedPlayer = tier == ReputationTier.NEUTRAL
				|| tier == ReputationTier.RESPECTED
				|| tier == ReputationTier.HERO
				|| VillageRandomEventManager.isTruceOrGraceActive(vKey, sp.level().getGameTime());
		if (protectedPlayer) {
			golem.setPersistentAngerTarget(null);
			golem.stopBeingAngry();
			golem.setLastHurtByMob(null);
			ci.cancel();
		}
	}
}
