package com.daffacandi.honor.client;

import com.daffacandi.honor.HonorMod;
import com.daffacandi.honor.ReputationTier;
import net.minecraft.resources.Identifier;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Defines 5 reputation roles x 3 selectable UI themes (15 presets total).
 * Reuses existing banner crest/aura PNG textures; falls back to procedural 2D
 * rendering when theme-specific PNG files are absent (zero crash, zero log spam).
 */
public final class HonorThemeRegistry {
	public static final Identifier CREST_OUTLAW = id("textures/gui/banners/crest_outlaw.png");
	public static final Identifier CREST_DISTRUSTED = id("textures/gui/banners/crest_distrusted.png");
	public static final Identifier CREST_TRUSTED = id("textures/gui/banners/crest_trusted.png");
	public static final Identifier CREST_HERO = id("textures/gui/banners/crest_hero.png");
	public static final Identifier AURA_SMOKE = id("textures/gui/banners/aura_smoke.png");
	public static final Identifier AURA_FLAME = id("textures/gui/banners/aura_flame_dark.png");
	public static final Identifier AURA_SPARKLE = id("textures/gui/banners/aura_sparkle.png");

	public record ThemeDef(
			String id,
			ReputationTier tier,
			String name,
			String desc,
			int bg1,
			int bg2,
			int accent,
			int textAccent,
			Identifier crest,
			boolean flame,
			boolean sparkles,
			boolean stripes
	) {}

	private static final Map<ReputationTier, List<ThemeDef>> BY_TIER = new EnumMap<>(ReputationTier.class);

	static {
		BY_TIER.put(ReputationTier.OUTLAW, List.of(
				new ThemeDef("kof97_blood_flame", ReputationTier.OUTLAW, "KOF '97 Blood Flame",
						"Obsidian & api crimson", 0x0B0810, 0x3D1216, 0xEF4444, 0xFFE3E3, CREST_OUTLAW, true, true, false),
				new ThemeDef("rogue_cyberpunk", ReputationTier.OUTLAW, "Rogue Cyberpunk",
						"Neon magenta & ungu", 0x140B1A, 0x2E1542, 0xC26BFF, 0xE3B8FF, CREST_OUTLAW, true, true, false),
				new ThemeDef("wanted_outlaw", ReputationTier.OUTLAW, "Wanted Outlaw",
						"Poster buronan merah-kuning", 0x231914, 0x3B2418, 0xF59E0B, 0xFFE8A3, CREST_OUTLAW, false, false, true)
		));
		BY_TIER.put(ReputationTier.DISTRUSTED, List.of(
				new ThemeDef("rust_and_smoke", ReputationTier.DISTRUSTED, "Rust & Smoke",
						"Arang & tembaga karat", 0x181414, 0x5E2318, 0xE87A35, 0xFFC39B, CREST_DISTRUSTED, true, false, false),
				new ThemeDef("abyssal_bronze", ReputationTier.DISTRUSTED, "Abyssal Bronze",
						"Ungu pekat & perunggu", 0x1B141D, 0x452A1D, 0xB87333, 0xE6C2A3, CREST_DISTRUSTED, false, false, false),
				new ThemeDef("steel_warning", ReputationTier.DISTRUSTED, "Steel Warning",
						"Baja gelap & hazard", 0x1A1D21, 0x2F353D, 0xFACC15, 0xFEF08A, CREST_DISTRUSTED, false, false, true)
		));
		BY_TIER.put(ReputationTier.NEUTRAL, List.of(
				new ThemeDef("classic_blue_layla", ReputationTier.NEUTRAL, "Classic Blue (Layla)",
						"Slate biru & perak", 0x1A2026, 0x3C4650, 0xC2CBD4, 0xE2E8EE, null, false, false, false),
				new ThemeDef("arcade_quartz", ReputationTier.NEUTRAL, "Arcade Quartz",
						"Abu kebiruan & cyan", 0x1E262E, 0x3A4E5E, 0x67E8F9, 0xE0F2FE, null, false, true, false),
				new ThemeDef("rustic_village", ReputationTier.NEUTRAL, "Rustic Village",
						"Kayu desa & besi", 0x2B231D, 0x473A30, 0xA8A29E, 0xE7E5E4, null, false, false, false)
		));
		BY_TIER.put(ReputationTier.RESPECTED, List.of(
				new ThemeDef("golden_vanguard", ReputationTier.RESPECTED, "Golden Vanguard",
						"Pinus gelap & teal", 0x0C1A17, 0x1A4D46, 0x62D6C0, 0xB9F5E8, CREST_TRUSTED, false, true, false),
				new ThemeDef("emerald_honor", ReputationTier.RESPECTED, "Emerald Honor",
						"Zamrud gelap & hijau", 0x092218, 0x14532D, 0x2ECC71, 0xBBF7D0, CREST_TRUSTED, false, true, false),
				new ThemeDef("solar_crest", ReputationTier.RESPECTED, "Solar Crest",
						"Teal gelap & emas", 0x0F2626, 0x2D4A3E, 0xE6B85C, 0xFDE68A, CREST_TRUSTED, false, true, false)
		));
		BY_TIER.put(ReputationTier.HERO, List.of(
				new ThemeDef("kof_champion_layla_star", ReputationTier.HERO, "KOF Champion / Layla Star",
						"Sapphire & emas megah", 0x0E1730, 0x22396B, 0xF4C95D, 0xFFF1C1, CREST_HERO, false, true, false),
				new ThemeDef("paladin_radiance", ReputationTier.HERO, "Paladin Radiance",
						"Emas lembut & terang", 0x1F1B12, 0x4A3E21, 0xFFE599, 0xFFF8DC, CREST_HERO, false, true, false),
				new ThemeDef("cyber_heroic", ReputationTier.HERO, "Cyber Heroic",
						"Holografik cyan-emas", 0x10162E, 0x2C1B4D, 0x38BDF8, 0xF5D0FE, CREST_HERO, false, true, false)
		));
	}

	private HonorThemeRegistry() {}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(HonorMod.MOD_ID, path);
	}

	public static List<ThemeDef> listFor(ReputationTier tier) {
		return BY_TIER.getOrDefault(tier, BY_TIER.get(ReputationTier.NEUTRAL));
	}

	public static ThemeDef defaultFor(ReputationTier tier) {
		return listFor(tier).get(0);
	}

	public static ThemeDef find(ReputationTier tier, String id) {
		if (id != null && !id.isEmpty()) {
			for (ThemeDef t : listFor(tier)) {
				if (t.id.equals(id)) return t;
			}
		}
		return defaultFor(tier);
	}

	public static ThemeDef resolve(ReputationTier tier) {
		return find(tier, HonorUiConfig.get().getThemeId(tier));
	}

	public static int resolveAccent(ReputationTier tier) {
		ThemeDef def = resolve(tier);
		return HonorUiConfig.parseHexRgb(HonorUiConfig.get().getCustomAccent(tier), def.accent);
	}

	public static int resolveAccent(ThemeDef def, String hexOverride) {
		return HonorUiConfig.parseHexRgb(hexOverride, def.accent);
	}
}
