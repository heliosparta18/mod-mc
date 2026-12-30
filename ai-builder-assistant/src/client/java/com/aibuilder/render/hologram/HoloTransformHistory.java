package com.aibuilder.render.hologram;

import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.ui.AiUiConfig;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Lightweight Undo/Redo stack (max 20 states) for hologram transforms
 * plus Center/Corner alignment anchor offset math.
 */
public final class HoloTransformHistory {
	public record Snapshot(BlockPos anchor, int rot, boolean mirrored, LayerRange.Mode mode, int layerY, String anchorMode) {}

	private static final int MAX_HISTORY = 20;
	private static final Deque<Snapshot> UNDO = new ArrayDeque<>();
	private static final Deque<Snapshot> REDO = new ArrayDeque<>();

	private HoloTransformHistory() {}

	public static void clear() {
		UNDO.clear();
		REDO.clear();
	}

	public static Snapshot capture() {
		HologramPlacement pl = SchematicWorldRenderer.getPlacement();
		LayerRange.Mode mode = pl != null ? pl.getLayerRange().getMode() : LayerRange.Mode.ALL;
		int y = pl != null ? pl.getLayerRange().getActiveY() : 0;
		return new Snapshot(BlueprintManager.getAnchor(), BlueprintManager.getRotation(),
				BlueprintManager.isMirrored(), mode, y, AiUiConfig.get().holoAnchorMode);
	}

	public static void pushCurrent() {
		if (BlueprintManager.getActive() == null) return;
		UNDO.push(capture());
		while (UNDO.size() > MAX_HISTORY) UNDO.removeLast();
		REDO.clear();
	}

	public static boolean canUndo() { return !UNDO.isEmpty(); }
	public static boolean canRedo() { return !REDO.isEmpty(); }

	public static boolean undo() {
		if (UNDO.isEmpty()) return false;
		REDO.push(capture());
		apply(UNDO.pop());
		return true;
	}

	public static boolean redo() {
		if (REDO.isEmpty()) return false;
		UNDO.push(capture());
		apply(REDO.pop());
		return true;
	}

	private static void apply(Snapshot s) {
		BlueprintManager.setAnchor(s.anchor);
		BlueprintManager.setRotation(s.rot);
		if (BlueprintManager.isMirrored() != s.mirrored) BlueprintManager.toggleMirror();
		SchematicWorldRenderer.setLayerOverride(s.mode, s.layerY);
		AiUiConfig.get().holoAnchorMode = s.anchorMode;
		AiUiConfig.get().save();
		SchematicWorldRenderer.markAllDirty();
	}

	public static BlockPos computeOriginForAnchor(BlockPos target, Blueprint bp, int rotDeg, String anchorMode) {
		if (bp == null) return target;
		int w = (rotDeg == 90 || rotDeg == 270) ? bp.size[2] : bp.size[0];
		int l = (rotDeg == 90 || rotDeg == 270) ? bp.size[0] : bp.size[2];
		return switch (anchorMode) {
			case "CENTER" -> target.offset(-w / 2, 0, -l / 2);
			case "FRONT_RIGHT" -> target.offset(-(w - 1), 0, 0);
			case "BACK_LEFT" -> target.offset(0, 0, -(l - 1));
			case "BACK_RIGHT" -> target.offset(-(w - 1), 0, -(l - 1));
			default -> target; // FRONT_LEFT
		};
	}
}
