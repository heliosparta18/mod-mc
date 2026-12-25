package com.aibuilder.local;

import java.util.Locale;

public final class KeywordIntentParser {
	public enum Intent {
		GREETING,
		ABOUT_AI,
		WAYPOINT,
		LAYER_CONTROL,
		BLUEPRINT,
		CRAFTING,
		MINING,
		CLOUD_CHAT
	}

	private KeywordIntentParser() {
	}

	public static Intent classify(String input) {
		if (input == null || input.isBlank()) {
			return Intent.CLOUD_CHAT;
		}
		String p = input.toLowerCase(Locale.ROOT).trim();
		String clean = p.replaceAll("[!?.,]+$", "").trim();

		if (isGreeting(clean)) {
			return Intent.GREETING;
		}
		if (containsAny(p, "kamu siapa", "siapa kamu", "siapa lu", "clarity ai", "ai apa", "mod apa",
				"ini ai", "ini mod", "fitur apa", "bisa apa", "cara pakai", "cara guna", "cara kerja",
				"hotkey", "tombol apa", "command apa", "perintah apa", "tentang mod", "apa itu clarity",
				"gimana kuota", "cara kerja kuota")) {
			return Intent.ABOUT_AI;
		}

		boolean isMiningTopic = containsAny(p, "mining", "tambang", "ore", "diamond", "berlian", "iron", "besi",
				"coal", "batubara", "gold", "emas", "netherite", "ancient debris", "debris", "copper", "redstone", "lapis", "emerald", "zamrud");

		if (containsAny(p, "survival", "hardcore", "menang", "strategi",
				"tolong dong", "saran", "gimana cara", "jelasin", "ender dragon", "evaluasi")
				|| (p.contains("tips") && !isMiningTopic)) {
			return Intent.CLOUD_CHAT;
		}
		if (containsAny(p, "tandai", "simpan lokasi", "save pos", "save waypoint", "waypoint", " wp ")) {
			return Intent.WAYPOINT;
		}
		if (containsAny(p, "next layer", "prev layer", "putar 90", "rotate", "geser hologram", "lock hologram")) {
			return Intent.LAYER_CONTROL;
		}
		if (containsAny(p, "buatkan rumah", "bikin rumah", "buat rumah", "bikin gubuk", "rumah",
				"bangun", "base", "markas", "istana", "blueprint", "hologram", "menara", "tower",
				"gudang", "storage", "jembatan", "bridge", "farm", "house", "villa", "cabin", "kabin",
				"pagoda", "jepang", "greenhouse", "bunker", "blacksmith", "windmill", "cottage")) {
			return Intent.BLUEPRINT;
		}
		if (containsAny(p, "hitung bahan", "cek bahan", "list blok", "kurang apa", "craft", "resep", "recipe", "bahan", "inventory")) {
			return Intent.CRAFTING;
		}
		if (containsAny(p, "cari", "nyari", "carikan", "find", "dimana", "di mana", "lokasi",
				"mining", "tambang", "ore", "diamond", "berlian", "iron", "besi",
				"coal", "batubara", "gold", "emas", "netherite", "ancient debris", "debris",
				"copper", "redstone", "lapis", "emerald", "zamrud", "ketinggian")) {
			return Intent.MINING;
		}
		return Intent.CLOUD_CHAT;
	}

	private static boolean isGreeting(String clean) {
		if (clean.length() > 28) return false;
		return clean.equals("halo") || clean.equals("hai") || clean.equals("hi") || clean.equals("hello")
				|| clean.equals("p") || clean.equals("yo") || clean.equals("test") || clean.equals("tes")
				|| clean.equals("pagi") || clean.equals("siang") || clean.equals("sore") || clean.equals("malam")
				|| clean.equals("selamat pagi") || clean.equals("selamat siang") || clean.equals("selamat malam")
				|| clean.equals("assalamualaikum") || clean.equals("permisi") || clean.equals("halo clarity")
				|| clean.equals("hai clarity") || clean.equals("clarity");
	}

	private static boolean containsAny(String text, String... keys) {
		for (String k : keys) {
			if (text.contains(k)) return true;
		}
		return false;
	}
}
