package com.aibuilder.blueprint;

import com.aibuilder.ui.AiUiConfig;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Local Blueprint Library wrapper over config/ai-builder/blueprints/
 * exposing save, list, load-to-holo, and delete actions for the UI.
 */
public final class BlueprintLibrary {
	public record Entry(String id, String name, int w, int h, int l, int blockCount) {}

	private BlueprintLibrary() {}

	public static List<Entry> listEntries() {
		List<Entry> out = new ArrayList<>();
		for (String name : BlueprintManager.listNames()) {
			Blueprint bp = BlueprintManager.load(name);
			if (bp == null) continue;
			out.add(new Entry(name, bp.name == null ? name : bp.name,
					bp.size[0], bp.size[1], bp.size[2], bp.blocks.size()));
		}
		return out;
	}

	public static String saveActive() {
		Blueprint bp = BlueprintManager.getActive();
		if (bp == null) return null;
		BlueprintManager.save(bp);
		return bp.name;
	}

	public static boolean loadToHolo(String name, BlockPos anchor) {
		Blueprint bp = BlueprintManager.load(name);
		if (bp == null) return false;
		BlueprintManager.setActive(bp, anchor);
		if (!BlueprintManager.isVisible()) BlueprintManager.toggleVisible();
		if (AiUiConfig.get().snapYToFeet) {
			// Already anchored at anchor.getY()
		}
		return true;
	}

	public static boolean delete(String name) {
		return BlueprintManager.delete(name);
	}
}
