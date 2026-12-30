package com.daffacandi.honor.client;

import com.daffacandi.honor.ReputationTier;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.RenderPipelines;

/**
 * Dramatically differentiated 5-tier cinematic RDR2 renderer:
 * - OFF (MATI): Instant flat static box. 0 anim, 0 glow, 0 particles, 0 screen FX.
 * - LOW: Clean 200ms fade only + faint inner crest glow (alpha ~0.18).
 * - MEDIUM: Slide + 5-band wipe + soft outer glow (~0.35) + ~7 basic particles + subtle bob.
 * - HIGH: 8-band wipe + stagger + rich bloom (~0.60) + crest halo + 1 sweep + ~20 particles + vignette + slam/shake.
 * - ULTRA: 14-band wipe + brush-head ink burst + dual breathing bloom (~0.92) + double crest halo + hot white core
 *          + 2 sweeps + ~42 layered particles (tails, cross-glints, foreground bokeh) + letterbox + edge flash + heavy shake.
 */
public final class HonorCinematicFx {
	public static final long INTRO_MS = 400L;
	public static final long OUTRO_MS = 400L;
	public static final long LOW_FADE_MS = 200L;
	public static final long STAGGER_MS = 100L;

	private HonorCinematicFx() {}

	private static float easeOut(float t) {
		float c = Math.max(0.0f, Math.min(1.0f, t));
		return 1.0f - (float) Math.pow(1.0f - c, 3.0);
	}

	private static float easeIn(float t) {
		float c = Math.max(0.0f, Math.min(1.0f, t));
		return c * c * c;
	}

	private static float bristleLag(int band, float timeSec) {
		double s = Math.sin(band * 2.37 + 0.5) * 0.65 + Math.cos(band * 4.91 + timeSec * 0.2) * 0.35;
		return (float) (s * 0.18);
	}

	public static void renderScreenVignette(GuiGraphics g, int rgb, float intensity) {
		HonorSoftTextures.drawVignette(g, rgb, intensity);
	}

	public static void renderBanner(
			GuiGraphics g,
			Font font,
			int baseX,
			int baseY,
			float cfgScale,
			HonorThemeRegistry.ThemeDef def,
			int accent,
			ReputationTier tier,
			String text,
			boolean isWarEvent,
			long elapsedMs,
			long totalMs
	) {
		HonorUiConfig cfg = HonorUiConfig.get();
		HonorUiConfig.EffectQuality q = cfg.effectQuality == null ? HonorUiConfig.EffectQuality.ULTRA : cfg.effectQuality;
		boolean isOff = q == HonorUiConfig.EffectQuality.OFF;
		boolean isLowQ = q == HonorUiConfig.EffectQuality.LOW;
		boolean isMed = q == HonorUiConfig.EffectQuality.MEDIUM;
		boolean isHigh = q == HonorUiConfig.EffectQuality.HIGH;
		boolean isUltra = q == HonorUiConfig.EffectQuality.ULTRA;

		boolean anim = !isOff && cfg.enableAnimations;
		boolean particles = (isMed || isHigh || isUltra) && cfg.enableParticles;
		boolean screenFx = (isHigh || isUltra) && cfg.enableScreenEffects;
		boolean bloom = !isOff && cfg.enableScreenEffects;

		boolean hasIcon = def.crest() != null;
		int bw = HonorHudOverlay.computeNotifBoxWidth(font, text, hasIcon);
		int bh = isWarEvent ? 28 : HonorHudOverlay.notifBoxHeight();

		// === LEVEL 0: MATI (instant flat static box, zero effects) ===
		if (isOff) {
			g.pose().pushMatrix();
			g.pose().translate(baseX, baseY);
			g.pose().scale(cfgScale, cfgScale);
			g.fill(0, 0, bw, bh, 0xEE000000 | def.bg1());
			g.fill(0, 0, bw, 1, 0xFF000000 | accent);
			g.fill(0, bh - 1, bw, bh, 0xFF000000 | accent);
			g.fill(0, 0, 1, bh, 0xFF000000 | accent);
			g.fill(bw - 1, 0, bw, bh, 0xFF000000 | accent);
			int tx = 8;
			if (hasIcon) {
				g.blit(RenderPipelines.GUI_TEXTURED, def.crest(), 8, (bh - 14) / 2,
						0.0f, 0.0f, 14, 14, 14, 14, 0xFFFFFFFF);
				tx = 8 + 14 + 6;
			}
			HonorFont.drawBold(g, font, text, tx, (bh - 9) / 2, 0xFF000000 | def.textAccent(), false);
			g.pose().popMatrix();
			return;
		}

		long introDur = isLowQ ? LOW_FADE_MS : INTRO_MS;
		long outroDur = isLowQ ? LOW_FADE_MS : OUTRO_MS;
		float introT = anim ? Math.min(1.0f, elapsedMs / (float) introDur) : 1.0f;
		long holdEnd = totalMs - (anim ? outroDur : 80L);
		float outroT = elapsedMs > holdEnd ? Math.min(1.0f, (elapsedMs - holdEnd) / (float) (anim ? outroDur : 80L)) : 0.0f;
		boolean inIntro = anim && elapsedMs < introDur;
		boolean inOutro = anim && elapsedMs > holdEnd;

		int brushBands = isUltra ? 14 : (isHigh ? 8 : (isMed ? 5 : 0));
		boolean useBrushWipe = brushBands > 0 && (inIntro || inOutro);

		float baseAlpha = !anim ? 1.0f : (inIntro ? easeOut(introT) : (inOutro ? 1.0f - easeIn(outroT) : 1.0f));
		baseAlpha = Math.max(0.0f, Math.min(1.0f, baseAlpha));

		boolean isLowTier = isWarEvent || tier == ReputationTier.OUTLAW || tier == ReputationTier.DISTRUSTED;
		boolean isHighTier = !isWarEvent && (tier == ReputationTier.RESPECTED || tier == ReputationTier.HERO);
		float timeSec = elapsedMs / 1000.0f;

		// Dramatic entry motion (MEDIUM slide, HIGH slam+light shake, ULTRA slam+heavy shake)
		float offX = 0.0f;
		float offY = 0.0f;
		float animScale = 1.0f;
		if (anim && inIntro) {
			if (isMed) {
				offY = -(1.0f - easeOut(introT)) * 4.0f;
			} else if (isHigh || isUltra) {
				if (isLowTier) {
					float slam = 1.0f - easeOut(introT);
					offY = -slam * (isUltra ? (isWarEvent ? 14.0f : 10.0f) : 8.0f);
					if (screenFx) {
						float shake = (1.0f - introT) * (isUltra ? (isWarEvent ? 4.2f : 3.2f) : (isWarEvent ? 2.4f : 1.8f));
						offX = (float) Math.sin(elapsedMs * 0.105) * shake;
					}
					animScale = 1.0f + slam * (isUltra ? 0.12f : 0.06f);
				} else if (isHighTier) {
					animScale = (isUltra ? 0.84f : 0.90f) + (isUltra ? 0.16f : 0.10f) * easeOut(introT);
					offY = (1.0f - easeOut(introT)) * (isUltra ? 6.0f : 4.0f);
				}
			}
		}

		// Smooth radial screen-edge vignette (HIGH & ULTRA) + smooth letterbox (ULTRA) + intro edge flash (ULTRA)
		if (screenFx && anim) {
			if (isWarEvent) {
				float pulse = (float) Math.abs(Math.sin(elapsedMs * 0.008));
				float vigBase = switch (tier) {
					case OUTLAW -> 0.34f + 0.34f * pulse;
					case DISTRUSTED -> 0.24f + 0.24f * pulse;
					case NEUTRAL -> 0.16f + 0.16f * pulse;
					case RESPECTED -> 0.18f + 0.20f * pulse;
					case HERO -> 0.22f + 0.26f * pulse;
				};
				renderScreenVignette(g, accent, baseAlpha * vigBase * (isUltra ? 1.30f : 0.85f));
				if (isUltra) {
					HonorSoftTextures.drawLetterbox(g, 34, baseAlpha * 0.95f);
				}
			} else if (tier == ReputationTier.OUTLAW || tier == ReputationTier.DISTRUSTED) {
				float vigFade = inIntro ? easeOut(introT) : (isUltra ? Math.max(0.25f, 1.0f - elapsedMs / 4500.0f) : Math.max(0.0f, 1.0f - elapsedMs / 2000.0f));
				renderScreenVignette(g, accent, baseAlpha * vigFade * (isUltra ? 0.56f : 0.30f));
				if (isUltra && tier == ReputationTier.OUTLAW) {
					HonorSoftTextures.drawLetterbox(g, 24, baseAlpha * 0.72f);
				}
			} else if (isUltra && tier == ReputationTier.HERO) {
				float pulse = 0.75f + 0.25f * (float) Math.sin(elapsedMs * 0.004);
				renderScreenVignette(g, accent, baseAlpha * pulse * 0.22f);
			}
			// Brief bright edge flash on intro (ULTRA only)
			if (isUltra && elapsedMs < 180L) {
				float ft = 1.0f - (elapsedMs / 180.0f);
				renderScreenVignette(g, 0xFFFFFF, ft * 0.38f);
			}
		}

		int drawX = Math.round(baseX + offX);
		int drawY = Math.round(baseY + offY);
		int scaledW = Math.round(bw * cfgScale);
		int scaledH = Math.round(bh * cfgScale);

		// Outer smooth radial ambient bloom (MEDIUM soft, HIGH rich, ULTRA dual breathing + hot core)
		if (bloom && (isMed || isHigh || isUltra)) {
			float pulse = anim ? (0.76f + 0.24f * (float) Math.sin(elapsedMs * (isWarEvent ? 0.010 : 0.0045))) : 0.85f;
			if (isUltra) {
				float breathe = 1.0f + 0.12f * (float) Math.sin(elapsedMs * 0.0032);
				int outerA = Math.round(baseAlpha * pulse * 135.0f);
				int innerA = Math.round(baseAlpha * pulse * 215.0f);
				int hotA = Math.round(baseAlpha * pulse * 105.0f);
				HonorSoftTextures.drawRadialGlow(g, drawX + scaledW * 0.5f, drawY + scaledH * 0.5f,
						(scaledW * 0.95f + 34.0f) * breathe, (scaledH * 1.55f + 22.0f) * breathe, (outerA << 24) | accent);
				HonorSoftTextures.drawRadialGlow(g, drawX + scaledW * 0.5f, drawY + scaledH * 0.5f,
						scaledW * 0.68f + 16.0f, scaledH * 1.05f + 12.0f, (innerA << 24) | accent);
				HonorSoftTextures.drawRadialGlow(g, drawX + scaledW * 0.5f, drawY + scaledH * 0.5f,
						scaledW * 0.42f + 8.0f, scaledH * 0.65f + 6.0f, (hotA << 24) | 0xFFFFFF);
			} else if (isHigh) {
				int gA = Math.round(baseAlpha * pulse * 150.0f);
				HonorSoftTextures.drawRadialGlow(g, drawX + scaledW * 0.5f, drawY + scaledH * 0.5f,
						scaledW * 0.68f + 16.0f, scaledH * 0.98f + 11.0f, (gA << 24) | accent);
			} else {
				// MEDIUM: single soft radial glow (~0.35)
				int gA = Math.round(baseAlpha * 88.0f);
				HonorSoftTextures.drawRadialGlow(g, drawX + scaledW * 0.5f, drawY + scaledH * 0.5f,
						scaledW * 0.58f + 10.0f, scaledH * 0.78f + 6.0f, (gA << 24) | accent);
			}
		}

		// Matrix transform for banner scaling
		g.pose().pushMatrix();
		g.pose().translate(drawX + scaledW * 0.5f, drawY + scaledH * 0.5f);
		g.pose().scale(cfgScale * animScale, cfgScale * animScale);
		g.pose().translate(-bw * 0.5f, -bh * 0.5f);

		if (useBrushWipe) {
			int bandH = Math.max(2, (int) Math.ceil(bh / (float) brushBands));
			for (int b = 0; b < brushBands; b++) {
				int by1 = b * bandH;
				int by2 = Math.min(bh, by1 + bandH);
				if (by1 >= bh) break;
				float lag = bristleLag(b, timeSec);
				int sx1, sx2;
				if (inIntro) {
					float bt = Math.max(0.0f, Math.min(1.0f, easeOut(introT) + lag * (1.0f - introT)));
					sx1 = 0;
					sx2 = Math.round(bw * bt);
				} else {
					float bt = Math.max(0.0f, Math.min(1.0f, easeIn(outroT) + lag * (1.0f - outroT)));
					sx1 = Math.round(bw * bt);
					sx2 = bw;
				}
				if (sx2 > sx1) {
					int scX1 = Math.round(drawX + sx1 * cfgScale);
					int scX2 = Math.round(drawX + sx2 * cfgScale);
					int scY1 = Math.round(drawY + by1 * cfgScale);
					int scY2 = Math.round(drawY + by2 * cfgScale);
					g.enableScissor(scX1, scY1, scX2, scY2);
					try {
						drawCardBody(g, font, bw, bh, def, accent, tier, text, isWarEvent, baseAlpha, elapsedMs, anim, screenFx, bloom, q);
					} finally {
						g.disableScissor();
					}
					// ULTRA-only bright trailing ink & spark burst along brush wipe front
					if (isUltra && particles) {
						int headX = inIntro ? sx2 : sx1;
						int inkA = Math.round(baseAlpha * 245.0f);
						g.fill(headX - 5, by1, headX + 5, by2, (Math.round(inkA * 0.40f) << 24) | accent);
						g.fill(headX - 2, by1, headX + 2, by2, (inkA << 24) | accent);
						g.fill(headX - 1, by1, headX + 1, by2, (inkA << 24) | 0xFFFFFF);
						if (b % 2 == 0) {
							int spOff = Math.round((float) Math.sin(elapsedMs * 0.04 + b) * 9.0f);
							int spY = (by1 + by2) / 2 + spOff;
							g.fill(headX + (inIntro ? 3 : -5), spY, headX + (inIntro ? 6 : -2), spY + 2, (inkA << 24) | 0xFFFFFF);
							g.fill(headX + (inIntro ? 1 : -3), spY + 2, headX + (inIntro ? 3 : -1), spY + 4, (inkA << 24) | accent);
						}
					}
				}
			}
		} else {
			drawCardBody(g, font, bw, bh, def, accent, tier, text, isWarEvent, baseAlpha, elapsedMs, anim, screenFx, bloom, q);
		}

		// War event horizontal flash line on intro (HIGH & ULTRA)
		if (isWarEvent && screenFx && elapsedMs < (isUltra ? 360L : 220L)) {
			float ft = 1.0f - (elapsedMs / (float) (isUltra ? 360L : 220L));
			int fA = Math.round(ft * (isUltra ? 250.0f : 185.0f));
			g.fill(isUltra ? -36 : -12, bh / 2 - 1, bw + (isUltra ? 36 : 12), bh / 2 + 1, (fA << 24) | 0xFFFFFF);
		}

		// Quality-tiered particles (back + ULTRA foreground bokeh)
		if (particles) {
			renderParticles(g, bw, bh, accent, tier, isWarEvent, elapsedMs, baseAlpha, inIntro, inOutro, q);
		}

		g.pose().popMatrix();
	}

	private static void drawCardBody(
			GuiGraphics g,
			Font font,
			int bw,
			int bh,
			HonorThemeRegistry.ThemeDef def,
			int accent,
			ReputationTier tier,
			String text,
			boolean isWarEvent,
			float alpha,
			long elapsedMs,
			boolean anim,
			boolean screenFx,
			boolean bloom,
			HonorUiConfig.EffectQuality q
	) {
		boolean isLowQ = q == HonorUiConfig.EffectQuality.LOW;
		boolean isMed = q == HonorUiConfig.EffectQuality.MEDIUM;
		boolean isHigh = q == HonorUiConfig.EffectQuality.HIGH;
		boolean isUltra = q == HonorUiConfig.EffectQuality.ULTRA;
		float pulse = anim ? (0.82f + 0.18f * (float) Math.sin(elapsedMs * 0.008)) : 1.0f;

		float borderMod = 1.0f;
		if (anim && (isHigh || isUltra)) {
			if (isWarEvent && elapsedMs < 1300L) {
				borderMod = 0.60f + 0.40f * (float) Math.abs(Math.sin(elapsedMs * 0.017));
			} else if (tier == ReputationTier.OUTLAW) {
				borderMod = (Math.sin(elapsedMs * 0.043) > (isUltra ? 0.65 : 0.78)) ? 0.50f : 1.0f;
			} else if (tier == ReputationTier.DISTRUSTED) {
				borderMod = 0.78f + 0.22f * (float) Math.sin(elapsedMs * 0.011);
			}
		}

		int bgTop = (Math.round(alpha * 238.0f) << 24) | def.bg1();
		int bgBot = (Math.round(alpha * 238.0f) << 24) | def.bg2();
		int brdCol = (Math.round(alpha * borderMod * 250.0f) << 24) | accent;
		HonorHudOverlay.drawBeveledGradient(g, 0, 0, bw, bh, 3, bgTop, bgBot, brdCol);

		// LOW: only a faint inner glow strip inside card (alpha ~0.18)
		if (isLowQ && bloom) {
			HonorSoftTextures.drawRadialGlow(g, bw * 0.5f, bh * 0.5f, bw * 0.45f, bh * 0.45f,
					(Math.round(alpha * 46.0f) << 24) | accent);
		}

		// Flowing fog / mist layer behind content (HIGH & ULTRA)
		if (anim && (isHigh || isUltra) && (tier == ReputationTier.NEUTRAL || tier == ReputationTier.OUTLAW || isWarEvent)) {
			int shift = Math.round((float) Math.sin(elapsedMs * 0.0016) * 10.0f);
			int smokeA = Math.round(alpha * pulse * (isUltra ? 130.0f : 82.0f));
			g.blit(RenderPipelines.GUI_TEXTURED, HonorThemeRegistry.AURA_SMOKE, -8 + shift, 1,
					0.0f, 0.0f, bw + 16, bh - 2, bw + 16, bh - 2, (smokeA << 24) | def.bg2());
		}

		// Optional hazard stripes
		if (def.stripes()) {
			for (int sx = 4; sx < bw - 4; sx += 12) {
				g.fill(sx, 1, Math.min(bw - 4, sx + 6), 3, (Math.round(alpha * 220.0f) << 24) | accent);
				g.fill(sx, bh - 3, Math.min(bw - 4, sx + 6), bh - 1, (Math.round(alpha * 220.0f) << 24) | accent);
			}
		}

		// Flowing border shimmer & energy corners (HIGH & ULTRA; ULTRA brighter + all 4 corners)
		if (anim && (isHigh || isUltra)) {
			float loop = (elapsedMs % (isUltra ? 1500L : 2400L)) / (isUltra ? 1500.0f : 2400.0f);
			int sx = Math.round(loop * (bw + 28)) - 14;
			int swA = Math.round(alpha * (isUltra ? 235.0f : 150.0f));
			int x1 = Math.max(3, sx);
			int x2 = Math.min(bw - 3, sx + (isUltra ? 30 : 18));
			if (x2 > x1) {
				g.fill(x1, 0, x2, 2, (swA << 24) | 0xFFFFFF);
				g.fill(bw - x2, bh - 2, bw - x1, bh, (swA << 24) | accent);
			}
			if (isUltra) {
				int corner = (Math.round(alpha * 255.0f) << 24) | accent;
				int white = (Math.round(alpha * 230.0f) << 24) | 0xFFFFFF;
				g.fill(bw - 16, 0, bw - 2, 2, corner);
				g.fill(bw - 2, 2, bw, 11, corner);
				g.fill(2, bh - 2, 16, bh, corner);
				g.fill(0, bh - 11, 2, bh - 2, corner);
				g.fill(2, 0, 10, 1, white);
				g.fill(bw - 10, bh - 1, bw - 2, bh, white);
			}
		}

		// Crest / icon with exact-centered circular radial halo (double pulsing + white core on ULTRA)
		int tx = 8;
		if (def.crest() != null) {
			float bob = (anim && (isMed || isHigh || isUltra))
					? (float) Math.sin((elapsedMs / (isMed ? 4000.0 : 2800.0)) * Math.PI * 2.0) * (isMed ? 1.2f : (isUltra ? 2.6f : 2.0f)) : 0.0f;
			int cxCrest = 8 + 7;
			int cyCrest = bh / 2 + Math.round(bob);
			if (bloom && (isHigh || isUltra)) {
				int haloA = Math.round(alpha * pulse * (isUltra ? 185.0f : 110.0f));
				if (isUltra) {
					float hPulse = 1.0f + 0.16f * (float) Math.sin(elapsedMs * 0.007);
					HonorSoftTextures.drawRadialGlow(g, cxCrest, cyCrest, 18.0f * hPulse, 18.0f * hPulse, (Math.round(haloA * 0.50f) << 24) | accent);
					HonorSoftTextures.drawRadialGlow(g, cxCrest, cyCrest, 9.0f, 9.0f, (Math.round(alpha * 140.0f) << 24) | 0xFFFFFF);
				}
				HonorSoftTextures.drawRadialGlow(g, cxCrest, cyCrest, 12.0f, 12.0f, (haloA << 24) | accent);
			}
			int cy = (bh - 14) / 2 + Math.round(bob);
			g.blit(RenderPipelines.GUI_TEXTURED, def.crest(), 8, cy,
					0.0f, 0.0f, 14, 14, 14, 14, (Math.round(alpha * 255.0f) << 24) | 0xFFFFFF);
			tx = 8 + 14 + 6;
		}

		// Staggered text slide-in (HIGH & ULTRA)
		float textT = (anim && (isHigh || isUltra)) ? Math.max(0.0f, Math.min(1.0f, (elapsedMs - STAGGER_MS) / 220.0f)) : 1.0f;
		float textEased = easeOut(textT);
		int slideX = Math.round((1.0f - textEased) * 6.0f);
		int txtCol = (Math.round(alpha * textEased * 255.0f) << 24) | def.textAccent();
		HonorFont.drawBold(g, font, text, tx + slideX, (bh - 9) / 2, txtCol, !isLowQ);

		// MEDIUM: 1 soft slow text shimmer
		if (anim && isMed && elapsedMs >= 260L && elapsedMs <= 980L) {
			drawSweep(g, bw, bh, (elapsedMs - 260L) / 720.0f, 12, alpha * 55.0f, 0xFFFFFF);
		}
		// HIGH: 1 crisp diagonal shine sweep | ULTRA: 2 sweeps (white-hot primary + accent secondary)
		if (anim && (isHigh || isUltra) && elapsedMs >= 160L && elapsedMs <= 780L) {
			drawSweep(g, bw, bh, (elapsedMs - 160L) / 500.0f, isUltra ? 26 : 18, alpha * (isUltra ? 185.0f : (screenFx ? 120.0f : 80.0f)), 0xFFFFFF);
			if (isUltra && elapsedMs >= 270L) {
				drawSweep(g, bw, bh, (elapsedMs - 270L) / 480.0f, 14, alpha * 140.0f, accent);
			}
		}
	}

	private static void drawSweep(GuiGraphics g, int bw, int bh, float st, int swW, float maxA, int rgb) {
		if (st < 0.0f || st > 1.0f) return;
		int swX = Math.round(st * (bw + swW * 2)) - swW;
		int swA = Math.round((float) Math.sin(st * Math.PI) * maxA);
		int c = (swA << 24) | (rgb & 0xFFFFFF);
		for (int row = 2; row < bh - 2; row++) {
			int x1 = Math.max(2, swX - row / 2);
			int x2 = Math.min(bw - 2, swX + swW - row / 2);
			if (x2 > x1) g.fill(x1, row, x2, row + 1, c);
		}
	}

	private static void renderParticles(
			GuiGraphics g,
			int bw,
			int bh,
			int accent,
			ReputationTier tier,
			boolean isWarEvent,
			long elapsedMs,
			float alpha,
			boolean inIntro,
			boolean inOutro,
			HonorUiConfig.EffectQuality q
	) {
		int count = switch (q) {
			case ULTRA -> isWarEvent ? 46 : 38;
			case HIGH -> isWarEvent ? 24 : 18;
			case MEDIUM -> 7;
			default -> 0;
		};
		if (count <= 0) return;

		boolean isUltra = q == HonorUiConfig.EffectQuality.ULTRA;
		boolean isEmber = tier == ReputationTier.OUTLAW || tier == ReputationTier.DISTRUSTED;
		float speed = isWarEvent ? 0.0018f : (tier == ReputationTier.NEUTRAL ? 0.0005f : 0.0011f);
		for (int i = 0; i < count; i++) {
			float p = ((elapsedMs * speed) + i * (1.0f / count) + (i * 0.13f)) % 1.0f;
			int px = Math.round(((i * 31 + (int) (p * (isUltra ? 26 : 16))) % Math.max(12, bw + 20)) - 10);
			int py;
			if (isEmber) {
				py = bh + 4 - Math.round(p * (bh + (isUltra ? 24 : 16)));
			} else if (tier == ReputationTier.NEUTRAL) {
				py = 2 + Math.round(((i * 11) % Math.max(6, bh - 4)) + (float) Math.sin(p * Math.PI * 2.0) * 2.5f);
			} else {
				py = (i % 2 == 0) ? (3 - Math.round(p * (isUltra ? 20.0f : 14.0f))) : (bh - 3 + Math.round(p * (isUltra ? 18.0f : 12.0f)));
			}
			float pa = (float) Math.sin(p * Math.PI) * alpha;
			if (inIntro) pa *= 1.25f;
			if (inOutro) pa *= 0.8f;
			int aByte = Math.max(0, Math.min(255, Math.round(pa * (isUltra ? 245.0f : 210.0f))));
			if (aByte < 8) continue;
			int rgb = (tier == ReputationTier.HERO && i % 2 == 0) ? 0xFFF1C1 : accent;
			int col = (aByte << 24) | rgb;
			int sz = isUltra && i % 5 == 0 ? 3 : 2;
			g.fill(px, py, px + sz, py + sz, col);

			if (isUltra) {
				if (isEmber && i % 2 == 0) {
					// Long glowing ember tail
					g.fill(px, py + sz, px + 1, py + sz + 6, (Math.round(aByte * 0.55f) << 24) | rgb);
					g.fill(px, py + sz + 6, px + 1, py + sz + 9, (Math.round(aByte * 0.25f) << 24) | rgb);
				} else if (!isEmber && tier != ReputationTier.NEUTRAL && i % 3 == 0) {
					// Rotating/pulsing 4-point cross star glint
					int arm = 2 + (int) Math.round(Math.abs(Math.sin(elapsedMs * 0.008 + i)) * 2.0);
					int glint = (Math.round(aByte * 0.90f) << 24) | 0xFFFFFF;
					g.fill(px - arm, py + 1, px + sz + arm, py + 2, glint);
					g.fill(px + 1, py - arm, px + 2, py + sz + arm, glint);
				}
				// Foreground larger soft bokeh spark (ULTRA exclusive)
				if (i % 7 == 0) {
					HonorSoftTextures.drawRadialGlow(g, px + 1, py + 1, 6.0f, 6.0f, (Math.round(aByte * 0.45f) << 24) | rgb);
				}
			}
		}
	}
}
