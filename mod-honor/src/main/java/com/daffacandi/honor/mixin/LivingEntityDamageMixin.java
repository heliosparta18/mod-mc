package com.daffacandi.honor.mixin;

import com.daffacandi.honor.VillageRandomEventManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.npc.villager.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Balances VILLAGE_ASSAULT damage:
 * - Caps damage against villagers to 0.5F-1.5F so residents survive tense fights.
 * - Scales damage slightly against well-geared players (+15% to +30%) based on armor/toughness.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityDamageMixin {
	@ModifyVariable(method = "hurtServer", at = @At("HEAD"), argsOnly = true)
	private float honor$scaleAssaultDamage(float amount, ServerLevel level, DamageSource source) {
		Entity attacker = source.getEntity();
		if (attacker == null || !VillageRandomEventManager.isAssaultMob(attacker.getUUID())) {
			return amount;
		}
		LivingEntity self = (LivingEntity) (Object) this;
		if (self instanceof Villager) {
			return Math.max(0.5f, Math.min(amount, 1.25f));
		}
		if (self instanceof ServerPlayer sp) {
			int armor = sp.getArmorValue();
			double toughness = sp.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
			if (armor >= 18 || toughness >= 4.0) {
				return amount * 1.30f; // Strong diamond/netherite gear (+30%)
			}
			if (armor >= 10) {
				return amount * 1.15f; // Mid iron gear (+15%)
			}
			return amount; // Early/minimal gear: standard damage
		}
		return amount;
	}
}
