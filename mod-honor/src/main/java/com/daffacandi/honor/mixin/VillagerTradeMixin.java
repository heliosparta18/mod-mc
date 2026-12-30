package com.daffacandi.honor.mixin;

import com.daffacandi.honor.PlayerReputationState;
import com.daffacandi.honor.ReputationConfig;
import com.daffacandi.honor.ReputationManager;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Overrides vanilla gossip / Hero of the Village pricing after Villager#updateSpecialPrices
 * so prices strictly match mod-honor tiers (and Neutral is guaranteed 0% diff).
 */
@Mixin(Villager.class)
public abstract class VillagerTradeMixin {
	@Inject(method = "updateSpecialPrices", at = @At("TAIL"))
	private void honor$applyExactTierPricing(Player player, CallbackInfo ci) {
		if (player instanceof ServerPlayer sp) {
			ReputationManager.applyHonorTradePricing((Villager) (Object) this, sp);
		}
	}

	@Inject(method = "rewardTradeXp", at = @At("TAIL"))
	private void honor$awardFairTradePoints(MerchantOffer offer, CallbackInfo ci) {
		Villager self = (Villager) (Object) this;
		if (self.getTradingPlayer() instanceof ServerPlayer sp) {
			PlayerReputationState st = ReputationManager.get(sp.getUUID());
			ReputationConfig cfg = ReputationConfig.get();
			long now = System.currentTimeMillis();
			if (now - st.lastTradePointMs >= cfg.tradeCooldownSeconds * 1000L) {
				st.lastTradePointMs = now;
				ReputationManager.addHonor(sp, ReputationManager.randBetween(cfg.fairTradeMin, cfg.fairTradeMax), false, false, "Berdagang adil");
			}
		}
	}
}
