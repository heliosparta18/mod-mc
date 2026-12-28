package com.daffacandi.honor;

public enum ReputationTier {
	OUTLAW(
			"Outlaw",
			"BURONAN BERDARAH",
			"Pembunuh & Pengkhianat Desa",
			"Trading diblokir • Golem & warga menyerang",
			-100, -50,
			0xFFEF4444, // accent
			0xFFDC2626, // barFill
			0xE01A0707, // bg
			0xFFB91C1C, // border
			0xFF7F1D1D  // trim
	),
	DISTRUSTED(
			"Distrusted",
			"PENJAHAT DICURIGAI",
			"Tangan Kotor • Diawasi Warga",
			"Harga mahal • Warga waspada & menyerang ringan",
			-49, -15,
			0xFFF59E0B,
			0xFFD97706,
			0xDF1C1006,
			0xFFB45309,
			0xFF78350F
	),
	NEUTRAL(
			"Neutral",
			"PENGEMBARA NETRAL",
			"Tanpa Catatan • Jalan Terbuka",
			"Interaksi & harga dagang normal",
			-14, 14,
			0xFFE4E4E7,
			0xFFA1A1AA,
			0xDC141518,
			0xFF71717A,
			0xFF3F3F46
	),
	RESPECTED(
			"Respected",
			"PELINDUNG WARGA",
			"Dipercaya & Dihormati Desa",
			"Diskon bertahap • Hadiah tiap 10 mnt",
			15, 59,
			0xFF34D399,
			0xFF10B981,
			0xDC081A14,
			0xFF059669,
			0xFF065F46
	),
	HERO(
			"Hero",
			"LEGENDA PAHLAWAN",
			"Cahaya Rakyat • Penjaga Desa",
			"Diskon maks • Golem mengawal • Hadiah langka",
			60, 100,
			0xFFFBBF24,
			0xFFF59E0B,
			0xE21A1406,
			0xFFD97706,
			0xFF92400E
	);

	public final String label;
	public final String rdrTitle;
	public final String subtitle;
	public final String effectSummary;
	public final int min;
	public final int max;
	public final int colorArgb;
	public final int barColorArgb;
	public final int bgArgb;
	public final int borderArgb;
	public final int trimArgb;

	ReputationTier(String label, String rdrTitle, String subtitle, String effectSummary,
				   int min, int max, int colorArgb, int barColorArgb,
				   int bgArgb, int borderArgb, int trimArgb) {
		this.label = label;
		this.rdrTitle = rdrTitle;
		this.subtitle = subtitle;
		this.effectSummary = effectSummary;
		this.min = min;
		this.max = max;
		this.colorArgb = colorArgb;
		this.barColorArgb = barColorArgb;
		this.bgArgb = bgArgb;
		this.borderArgb = borderArgb;
		this.trimArgb = trimArgb;
	}

	public static ReputationTier fromScore(int score) {
		if (score <= -50) return OUTLAW;
		if (score <= -15) return DISTRUSTED;
		if (score <= 14) return NEUTRAL;
		if (score <= 59) return RESPECTED;
		return HERO;
	}
}
