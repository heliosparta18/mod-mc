package com.daffacandi.honor.mixin;

import com.daffacandi.honor.ReputationManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.raid.Raid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import java.util.UUID;

@Mixin(Raid.class)
public abstract class RaidMixin {
	@Shadow
	private Set<UUID> heroesOfTheVillage;

	@Shadow
	public abstract boolean isVictory();

	@Unique
	private boolean honor$wasNotVictory;

	@Unique
	private boolean honor$victoryRewarded;

	@Inject(method = "tick", at = @At("HEAD"))
	private void honor$captureRaidState(ServerLevel level, CallbackInfo ci) {
		this.honor$wasNotVictory = !this.isVictory();
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void honor$rewardRaidVictory(ServerLevel level, CallbackInfo ci) {
		if (this.honor$wasNotVictory && this.isVictory() && !this.honor$victoryRewarded) {
			this.honor$victoryRewarded = true;
			ReputationManager.onWinRaid(level, this.heroesOfTheVillage);
		}
	}
}
