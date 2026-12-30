package com.daffacandi.honor;

public enum VillageEventType {
	NONE(""),
	ZOMBIE_AMBUSH("Ancaman Malam: Gerombolan di Tepi Desa"),
	SLEEP_INTERRUPTION("Terbangun: Pergerakan di Luar Rumah!"),
	PILLAGER_PATROL("Peringatan: Patroli Pillager Mendekat"),
	MINI_RAID("Darurat Desa: Serangan Pillager & Sekutu!"),
	VILLAGE_ASSAULT("PERANG DESA: Pasukan Musuh Menerobos Masuk!");

	public final String bannerText;

	VillageEventType(String bannerText) {
		this.bannerText = bannerText;
	}

	public static VillageEventType fromOrdinal(int ord) {
		VillageEventType[] vals = values();
		return (ord >= 0 && ord < vals.length) ? vals[ord] : NONE;
	}

	public static VillageEventType parse(String name) {
		if (name == null) return null;
		for (VillageEventType t : values()) {
			if (t != NONE && t.name().equalsIgnoreCase(name.trim())) {
				return t;
			}
		}
		return null;
	}
}
