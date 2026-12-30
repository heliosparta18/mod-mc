package com.aibuilder.hud;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

public final class ModKeybinds {
	public static KeyMapping openPanel;
	public static KeyMapping rotateBlueprint;
	public static KeyMapping layerNext;
	public static KeyMapping layerPrev;
	public static KeyMapping undoAction;
	public static KeyMapping toggleHologram;
	public static KeyMapping anchorLook;
	public static KeyMapping toggleMining;
	public static KeyMapping quickPickBlock;

	private ModKeybinds() {
	}

	public static void register() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("aibuilder", "general"));
		openPanel = reg("key.aibuilder.open_assistant", GLFW.GLFW_KEY_K, category);
		rotateBlueprint = reg("key.aibuilder.rotate_hologram", GLFW.GLFW_KEY_R, category);
		layerNext = reg("key.aibuilder.next_layer", GLFW.GLFW_KEY_PAGE_UP, category);
		layerPrev = reg("key.aibuilder.prev_layer", GLFW.GLFW_KEY_PAGE_DOWN, category);
		undoAction = reg("key.aibuilder.undo_action", GLFW.GLFW_KEY_U, category);
		toggleHologram = reg("key.aibuilder.toggle_hologram", GLFW.GLFW_KEY_H, category);
		anchorLook = reg("key.aibuilder.anchor_look", GLFW.GLFW_KEY_J, category);
		toggleMining = reg("key.aibuilder.toggle_mining", GLFW.GLFW_KEY_UNKNOWN, category);
		quickPickBlock = reg("key.aibuilder.quick_pick_block", GLFW.GLFW_KEY_UNKNOWN, category);
	}

	private static KeyMapping reg(String key, int code, KeyMapping.Category cat) {
		return KeyBindingHelper.registerKeyBinding(new KeyMapping(key, InputConstants.Type.KEYSYM, code, cat));
	}
}
