package com.aibuilder.render.hologram;

/**
 * Analog of Litematica's LayerRange: filters visible vertical blueprint layers
 * independently from the underlying schematic block data.
 */
public final class LayerRange {
	public enum Mode {
		ALL,
		SINGLE_LAYER,
		ALL_BELOW,
		ALL_ABOVE
	}

	private Mode mode = Mode.ALL;
	private int activeY = 0;

	public Mode getMode() {
		return mode;
	}

	public int getActiveY() {
		return activeY;
	}

	public void setAll() {
		this.mode = Mode.ALL;
	}

	public void setSingleLayer(int y) {
		this.mode = Mode.SINGLE_LAYER;
		this.activeY = y;
	}

	public void setAllBelow(int y) {
		this.mode = Mode.ALL_BELOW;
		this.activeY = y;
	}

	public void setAllAbove(int y) {
		this.mode = Mode.ALL_ABOVE;
		this.activeY = y;
	}

	public boolean isVisible(int dy) {
		return switch (mode) {
			case ALL -> true;
			case SINGLE_LAYER -> dy == activeY;
			case ALL_BELOW -> dy <= activeY;
			case ALL_ABOVE -> dy >= activeY;
		};
	}

	public String describe() {
		return switch (mode) {
			case ALL -> "ALL";
			case SINGLE_LAYER -> "SINGLE Y=" + activeY;
			case ALL_BELOW -> "BELOW Y=" + activeY;
			case ALL_ABOVE -> "ABOVE Y=" + activeY;
		};
	}
}
