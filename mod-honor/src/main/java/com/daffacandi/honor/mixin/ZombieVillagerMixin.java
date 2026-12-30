package com.daffacandi.honor.mixin;

import com.daffacandi.honor.ReputationManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(ZombieVillager.class)
public abstract class ZombieVillagerMixin {
	@Shadow
	private UUID conversionStarter;

	@Inject(method = "finishConversion", at = @At("HEAD"))
	private void honor$onCureZombieVillager(ServerLevel level, CallbackInfo ci) {
		if (this.conversionStarter != null) {
			ReputationManager.onCureZombieVillager(level, this.conversionStarter);
		}
	}
}
