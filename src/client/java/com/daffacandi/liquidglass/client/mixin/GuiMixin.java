package com.daffacandi.liquidglass.client.mixin;

import com.daffacandi.liquidglass.client.config.GlassConfig;
import com.daffacandi.liquidglass.client.render.GlassAnimator;
import com.daffacandi.liquidglass.client.render.GlassRenderer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
public abstract class GuiMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	// Sliding active slot state (interruptible 95ms ease_out_cubic)
	@Unique private int liquidglass$lastSlot = -1;
	@Unique private float liquidglass$slotStartX = -1.0f;
	@Unique private float liquidglass$slotCurrentX = -1.0f;
	@Unique private float liquidglass$slotTargetX = -1.0f;
	@Unique private long liquidglass$slotAnimStartMs = 0L;

	// Idle / active capsule morph state
	@Unique private long liquidglass$lastActivityMs = 0L;
	@Unique private boolean liquidglass$wasActive = true;
	@Unique private float liquidglass$morphStartScale = 1.0f;
	@Unique private float liquidglass$morphStartAlpha = 1.0f;
	@Unique private float liquidglass$morphScale = 1.0f;
	@Unique private float liquidglass$morphAlpha = 1.0f;
	@Unique private long liquidglass$morphStartMs = 0L;

	// Slot feedback state (error/cooldown shake & success/buff glow)
	@Unique private long liquidglass$errorFlashStartMs = 0L;
	@Unique private long liquidglass$successFlashStartMs = 0L;
	@Unique private int liquidglass$successRgb = 0x34D399;
	@Unique private float liquidglass$lastHealth = -1.0f;
	@Unique private int liquidglass$lastEffectCount = 0;
	@Unique private boolean liquidglass$lastCooldownState = false;

	// Status morph pill state (compact capsule above hotbar, auto-return 1200ms)
	@Unique private String liquidglass$statusText = "";
	@Unique private int liquidglass$statusAccentRgb = 0xFFFFFF;
	@Unique private long liquidglass$statusStartMs = 0L;
	@Unique private long liquidglass$statusUntilMs = 0L;
	@Unique private boolean liquidglass$posePushed = false;

	// Reactive physics state (background capsule & border ONLY; icon layer stays isolated)
	@Unique private final GlassAnimator.SpringValue liquidglass$fallSpringY = new GlassAnimator.SpringValue(0.0f);
	@Unique private boolean liquidglass$wasOnGround = true;
	@Unique private float liquidglass$lastFallVelY = 0.0f;
	@Unique private long liquidglass$damageStartMs = 0L;
	@Unique private float liquidglass$damageDirX = 1.0f;
	@Unique private int liquidglass$lastHurtTime = 0;

	@Inject(method = "renderItemHotbar", at = @At("HEAD"))
	private void liquidglass$renderHotbarGlass(GuiGraphics g, DeltaTracker tracker, CallbackInfo ci) {
		this.liquidglass$posePushed = false;
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled || !(this.minecraft.getCameraEntity() instanceof Player player)) {
			return;
		}
		GlassAnimator.tickFrame();
		long now = System.currentTimeMillis();

		int cx = g.guiWidth() / 2;
		int baseX = cx - 91;
		int baseY = g.guiHeight() - 22;
		int selectedSlot = player.getInventory().getSelectedSlot();
		ItemStack held = player.getMainHandItem();

		// 1. Track slot changes & interruptible 95ms ease_out_cubic slide
		float targetSlotX = baseX + selectedSlot * 20;
		boolean slotChanged = (this.liquidglass$lastSlot != -1 && this.liquidglass$lastSlot != selectedSlot);
		if (this.liquidglass$lastSlot == -1) {
			this.liquidglass$lastSlot = selectedSlot;
			this.liquidglass$slotStartX = targetSlotX;
			this.liquidglass$slotCurrentX = targetSlotX;
			this.liquidglass$slotTargetX = targetSlotX;
			this.liquidglass$lastActivityMs = now;
		} else if (slotChanged) {
			this.liquidglass$lastSlot = selectedSlot;
			this.liquidglass$slotStartX = this.liquidglass$slotCurrentX;
			this.liquidglass$slotTargetX = targetSlotX;
			this.liquidglass$slotAnimStartMs = now;
			this.liquidglass$lastActivityMs = now;
		} else if (Math.abs(this.liquidglass$slotTargetX - targetSlotX) > 0.5f) {
			this.liquidglass$slotStartX = this.liquidglass$slotCurrentX;
			this.liquidglass$slotTargetX = targetSlotX;
			this.liquidglass$slotAnimStartMs = now;
		}

		if (cfg.smoothTransition) {
			float st = Math.min(1.0f, (now - this.liquidglass$slotAnimStartMs) / 95.0f);
			float eased = GlassAnimator.easeOutCubic(st);
			this.liquidglass$slotCurrentX = this.liquidglass$slotStartX
					+ (this.liquidglass$slotTargetX - this.liquidglass$slotStartX) * eased;
		} else {
			this.liquidglass$slotCurrentX = targetSlotX;
		}

		// 2. Detect player activity, cooldown, critical durability, heal & buff
		boolean onCooldown = !held.isEmpty() && player.getCooldowns().isOnCooldown(held);
		boolean criticalDurability = !held.isEmpty() && held.isDamageableItem()
				&& (held.getMaxDamage() - held.getDamageValue()) <= Math.max(1, Math.round(held.getMaxDamage() * 0.15f));

		if (player.isUsingItem() || player.swinging) {
			this.liquidglass$lastActivityMs = now;
		}

		if (onCooldown && !this.liquidglass$lastCooldownState) {
			this.liquidglass$errorFlashStartMs = now;
			this.liquidglass$lastActivityMs = now;
			liquidglass$triggerStatus("Cooldown aktif", 0xEF4444, now);
		} else if (slotChanged && onCooldown) {
			this.liquidglass$errorFlashStartMs = now;
			liquidglass$triggerStatus("Cooldown aktif", 0xEF4444, now);
		} else if (slotChanged && criticalDurability) {
			this.liquidglass$errorFlashStartMs = now;
			liquidglass$triggerStatus("Durability kritis!", 0xEF4444, now);
		}
		this.liquidglass$lastCooldownState = onCooldown;

		float hp = player.getHealth();
		if (this.liquidglass$lastHealth >= 0.0f && hp > this.liquidglass$lastHealth + 0.4f) {
			this.liquidglass$successFlashStartMs = now;
			this.liquidglass$successRgb = 0x34D399;
			this.liquidglass$lastActivityMs = now;
			liquidglass$triggerStatus("+ Heal", 0x34D399, now);
		}
		this.liquidglass$lastHealth = hp;

		int effCount = player.getActiveEffects().size();
		if (effCount > this.liquidglass$lastEffectCount) {
			this.liquidglass$successFlashStartMs = now;
			this.liquidglass$successRgb = 0xFBBF24;
			this.liquidglass$lastActivityMs = now;
			liquidglass$triggerStatus("Buff aktif", 0xFBBF24, now);
		}
		this.liquidglass$lastEffectCount = effCount;

		// 3. Idle (0.96 scale, 0.85 alpha, 220ms) vs Active (1.0 scale, 1.0 alpha, 110ms)
		boolean isActive = (now - this.liquidglass$lastActivityMs) < 3000L;
		if (isActive != this.liquidglass$wasActive) {
			this.liquidglass$wasActive = isActive;
			this.liquidglass$morphStartScale = this.liquidglass$morphScale;
			this.liquidglass$morphStartAlpha = this.liquidglass$morphAlpha;
			this.liquidglass$morphStartMs = now;
		}
		float targetScale = isActive ? 1.0f : 0.96f;
		float targetAlpha = isActive ? 1.0f : 0.85f;
		float morphDur = isActive ? 110.0f : 220.0f;
		if (cfg.smoothTransition) {
			float mt = GlassAnimator.easeOutCubic(Math.min(1.0f, (now - this.liquidglass$morphStartMs) / morphDur));
			this.liquidglass$morphScale = this.liquidglass$morphStartScale + (targetScale - this.liquidglass$morphStartScale) * mt;
			this.liquidglass$morphAlpha = this.liquidglass$morphStartAlpha + (targetAlpha - this.liquidglass$morphStartAlpha) * mt;
		} else {
			this.liquidglass$morphScale = targetScale;
			this.liquidglass$morphAlpha = targetAlpha;
		}

		// 4. Error shake (180ms, amplitude 2px) & success glow (260ms)
		float errorT = (now - this.liquidglass$errorFlashStartMs) / 180.0f;
		boolean hasError = errorT >= 0.0f && errorT < 1.0f;
		float shakeX = (hasError && cfg.smoothTransition)
				? (float) (Math.sin(errorT * Math.PI * 4.0) * 2.0 * (1.0 - errorT))
				: 0.0f;
		float errorStrength = hasError ? (1.0f - errorT) : 0.0f;

		float successT = (now - this.liquidglass$successFlashStartMs) / 260.0f;
		float successStrength = (successT >= 0.0f && successT < 1.0f) ? (1.0f - successT) : 0.0f;

		boolean useLowEndFallback = cfg.blurRadius <= 0.01f;
		float panelAlpha = 0.92f * this.liquidglass$morphAlpha;

		// 5. Compute reactive physics (fall_motion + damage_impulse), disabled when dead or paused
		float physX = 0.0f;
		float physY = 0.0f;
		float hurtTintAlpha = 0.0f;
		if (cfg.smoothTransition && hp > 0.0f && !this.minecraft.isPaused()) {
			double vy = player.getDeltaMovement().y;
			boolean onGround = player.onGround();

			// Fall motion: lift slightly up while falling (max 2.5px)
			float fallTargetY = (!onGround && vy < -0.08)
					? Math.max(-2.5f, (float) (vy * 3.8))
					: 0.0f;
			// Landing bounce impulse (1.8px downward) on ground transition
			if (onGround && !this.liquidglass$wasOnGround && this.liquidglass$lastFallVelY < -0.18f) {
				float impact = Math.min(1.0f, -this.liquidglass$lastFallVelY / 0.8f);
				this.liquidglass$fallSpringY.velocity += 22.0f * (1.8f * impact);
			}
			this.liquidglass$wasOnGround = onGround;
			this.liquidglass$lastFallVelY = (float) vy;
			physY += Math.max(-2.5f, Math.min(1.8f, this.liquidglass$fallSpringY.update(fallTargetY, 180.0f, 18.0f)));

			// Damage impulse: trigger on hurtTime rising edge
			int ht = player.hurtTime;
			if (ht > this.liquidglass$lastHurtTime && ht > 0) {
				this.liquidglass$damageStartMs = now;
				this.liquidglass$damageDirX = (player.getDeltaMovement().x >= 0.0) ? 1.0f : -1.0f;
				this.liquidglass$lastActivityMs = now;
			}
			this.liquidglass$lastHurtTime = ht;

			float dtDmg = (now - this.liquidglass$damageStartMs) / 180.0f;
			if (dtDmg >= 0.0f && dtDmg < 1.0f) {
				float decay = 1.0f - dtDmg;
				physX += (float) (Math.sin(dtDmg * Math.PI * 3.0) * 2.5 * decay * this.liquidglass$damageDirX);
				physY += 1.5f * decay;
			}
			float dtFlash = (now - this.liquidglass$damageStartMs) / 220.0f;
			if (dtFlash >= 0.0f && dtFlash < 1.0f) {
				hurtTintAlpha = 0.22f * (1.0f - dtFlash);
			}
		} else {
			this.liquidglass$wasOnGround = player.onGround();
			this.liquidglass$lastHurtTime = player.hurtTime;
			this.liquidglass$fallSpringY.value = 0.0f;
			this.liquidglass$fallSpringY.velocity = 0.0f;
		}

		// 6. Apply idle/active scale + reactive physics (fall/bounce/damage shake/dip)
		// to the ENTIRE hotbar (capsule, offhand, highlight, icons, stack count, durability). Popped at RETURN.
		float pivotX = cx;
		float pivotY = baseY + 11.0f;
		g.pose().pushMatrix();
		this.liquidglass$posePushed = true;
		g.pose().translate(pivotX + shakeX + physX, pivotY + physY);
		g.pose().scale(this.liquidglass$morphScale, this.liquidglass$morphScale);
		g.pose().translate(-pivotX, -pivotY);

		if (useLowEndFallback) {
			int bg = GlassRenderer.computeTintColor(cfg, panelAlpha);
			GlassRenderer.renderGlassPanelWithColor(g, baseX, baseY, 182, 22, 11.0f, bg, cfg.borderHighlight * 0.5f * panelAlpha);
		} else {
			GlassRenderer.renderGlassPanel(g, baseX, baseY, 182, 22, cfg, panelAlpha, 11.0f);
		}

		if (hurtTintAlpha > 0.008f) {
			int dmgTint = (Math.round(hurtTintAlpha * 255.0f) << 24) | 0xFF4D4D;
			GlassRenderer.renderGlassPanelWithColor(g, baseX, baseY, 182, 22, 11.0f, dmgTint, hurtTintAlpha * 2.5f);
		} else if (errorStrength > 0.02f) {
			int redTint = (Math.round(errorStrength * 88.0f) << 24) | 0xEF4444;
			GlassRenderer.renderGlassPanelWithColor(g, baseX, baseY, 182, 22, 11.0f, redTint, errorStrength * 0.85f);
		} else if (successStrength > 0.02f) {
			int glowTint = (Math.round(successStrength * 52.0f) << 24) | this.liquidglass$successRgb;
			GlassRenderer.renderGlassPanelWithColor(g, baseX, baseY, 182, 22, 11.0f, glowTint, successStrength * 0.90f);
		}

		// Offhand glass pill
		if (!player.getOffhandItem().isEmpty()) {
			int offX = player.getMainArm().getOpposite() == HumanoidArm.LEFT ? cx - 91 - 29 : cx + 91 + 7;
			if (useLowEndFallback) {
				GlassRenderer.renderGlassPanelWithColor(g, offX, baseY, 22, 22, 11.0f,
						GlassRenderer.computeTintColor(cfg, panelAlpha), cfg.borderHighlight * 0.5f * panelAlpha);
			} else {
				GlassRenderer.renderGlassPanel(g, offX, baseY, 22, 22, cfg, panelAlpha, 11.0f);
			}
			if (hurtTintAlpha > 0.008f) {
				int dmgTint = (Math.round(hurtTintAlpha * 255.0f) << 24) | 0xFF4D4D;
				GlassRenderer.renderGlassPanelWithColor(g, offX, baseY, 22, 22, 11.0f, dmgTint, hurtTintAlpha * 2.5f);
			}
		}

		// Sliding active slot highlight (95ms ease_out_cubic)
		int hlBg = (Math.round(90.0f * (0.4f + cfg.opacity * 0.6f) * this.liquidglass$morphAlpha) << 24) | 0xFFFFFF;
		float hlRim = Math.min(1.0f, cfg.borderHighlight + 0.35f) * this.liquidglass$morphAlpha;
		if (hasError) {
			hlBg = (Math.round(110.0f * errorStrength) << 24) | 0xEF4444;
		}
		GlassRenderer.renderGlassPanelWithColor(g, Math.round(this.liquidglass$slotCurrentX) + 1, baseY + 1, 20, 20, 9.0f, hlBg, hlRim);
	}

	@Inject(method = "renderItemHotbar", at = @At("RETURN"))
	private void liquidglass$renderHotbarGlassEnd(GuiGraphics g, DeltaTracker tracker, CallbackInfo ci) {
		if (!this.liquidglass$posePushed) {
			return;
		}
		this.liquidglass$posePushed = false;
		g.pose().popMatrix();

		// 6. Status morph pill capsule (compact centered pill, unscaled, auto-return 1200ms)
		GlassConfig cfg = GlassConfig.get();
		long now = System.currentTimeMillis();
		if (cfg.enabled && now < this.liquidglass$statusUntilMs && !this.liquidglass$statusText.isEmpty()) {
			int cx = g.guiWidth() / 2;
			int baseY = g.guiHeight() - 22;
			long elapsed = now - this.liquidglass$statusStartMs;
			long remain = this.liquidglass$statusUntilMs - now;
			float fade = Math.min(1.0f, Math.min(elapsed / 120.0f, remain / 120.0f));
			int textW = this.minecraft.font.width(this.liquidglass$statusText);
			int pillW = textW + 20;
			int pillH = 16;
			int pillX = cx - pillW / 2;
			int pillY = baseY - 24 + Math.round((1.0f - fade) * 4.0f);
			int pillBg = GlassRenderer.computeTintColor(cfg, 0.88f * fade);
			GlassRenderer.renderGlassPanelWithColor(g, pillX, pillY, pillW, pillH, 8.0f, pillBg, 0.75f * fade);
			int dotCol = (Math.round(fade * 255.0f) << 24) | this.liquidglass$statusAccentRgb;
			g.fill(pillX + 6, pillY + 6, pillX + 10, pillY + 10, dotCol);
			int txtCol = (Math.round(fade * 255.0f) << 24) | 0xF8FAFC;
			g.drawString(this.minecraft.font, this.liquidglass$statusText, pillX + 13, pillY + 4, txtCol, true);
		}
	}

	@Unique
	private void liquidglass$triggerStatus(String text, int accentRgb, long now) {
		this.liquidglass$statusText = text;
		this.liquidglass$statusAccentRgb = accentRgb;
		this.liquidglass$statusStartMs = now;
		this.liquidglass$statusUntilMs = now + 1200L;
	}

	@Redirect(
			method = "renderItemHotbar",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V")
	)
	private void liquidglass$skipVanillaHotbarSprite(GuiGraphics g, com.mojang.blaze3d.pipeline.RenderPipeline pipeline,
													 Identifier sprite, int x, int y, int w, int h) {
		if (!GlassConfig.get().enabled) {
			g.blitSprite(pipeline, sprite, x, y, w, h);
		}
	}

	@Redirect(
			method = "displayScoreboardSidebar(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/world/scores/Objective;)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphics;fill(IIIII)V")
	)
	private void liquidglass$scoreboardGlassBg(GuiGraphics g, int x0, int y0, int x1, int y1, int color) {
		GlassConfig cfg = GlassConfig.get();
		if (!cfg.enabled) {
			g.fill(x0, y0, x1, y1, color);
			return;
		}
		GlassRenderer.renderGlassPanelWithColor(g, x0, y0, x1 - x0, y1 - y0, 4.0f,
				GlassRenderer.computeTintColor(cfg, 0.50f), cfg.borderHighlight * 0.35f);
	}
}
