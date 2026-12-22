package com.aibuilder.command;

import com.aibuilder.AiBuilderClient;
import com.aibuilder.ai.ChatMemory;
import com.aibuilder.ai.GeminiClient;
import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.config.ModConfig;
import com.aibuilder.render.OreScanner;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.List;

public final class AiCommands {
	private AiCommands() {
	}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
			dispatcher.register(ClientCommandManager.literal("ai")
					.executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						boolean active = AiBuilderClient.toggleAiChatMode();
						ctx.getSource().sendFeedback(Component.literal(active
								? "§a[AI] Mode Chat AI: §fON §7(tekan T & ketik langsung tanpa /ai)"
								: "§e[AI] Mode Chat AI: §fOFF"));
						return 1;
					})
					.then(ClientCommandManager.literal("on").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						AiBuilderClient.setAiChatMode(true);
						ctx.getSource().sendFeedback(Component.literal("§a[AI] Mode Chat AI: §fON §7(tekan T & ketik langsung tanpa /ai)"));
						return 1;
					}))
					.then(ClientCommandManager.literal("off").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						AiBuilderClient.setAiChatMode(false);
						ctx.getSource().sendFeedback(Component.literal("§e[AI] Mode Chat AI: §fOFF"));
						return 1;
					}))
					.then(ClientCommandManager.literal("reset").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						GeminiClient.cancelActive();
						ChatMemory.get().clear();
						ctx.getSource().sendFeedback(Component.literal("§e[AI] Memori percakapan direset."));
						return 1;
					}))
					.then(ClientCommandManager.literal("model")
							.then(ClientCommandManager.argument("nama_model", StringArgumentType.word()).executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								String model = StringArgumentType.getString(ctx, "nama_model");
								ModConfig cfg = ModConfig.get();
								cfg.geminiModel = model;
								cfg.save();
								ctx.getSource().sendFeedback(Component.literal("§a[AI] Model diubah ke: §f" + model));
								return 1;
							})))
					.then(ClientCommandManager.literal("status").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						ModConfig cfg = ModConfig.get();
						boolean hasKey = cfg.geminiApiKey != null && !cfg.geminiApiKey.isBlank();
						int histCount = ChatMemory.get().snapshot().size();
						ctx.getSource().sendFeedback(Component.literal(
								"§b[AI Status] Model: §f" + cfg.geminiModel
										+ " §7| API Key: " + (hasKey ? "§aTerisi" : "§cKosong")
										+ " §7| Memori: §f" + histCount + "/" + cfg.maxHistoryMessages
										+ " §7| Status: " + (GeminiClient.isBusy() ? "§eBerpikir" : "§aSiap")));
						return 1;
					}))
					.then(ClientCommandManager.argument("pesan", StringArgumentType.greedyString()).executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						String msg = StringArgumentType.getString(ctx, "pesan");
						GeminiClient.askAsync(msg);
						return 1;
					}))
			);

			dispatcher.register(ClientCommandManager.literal("aibuild")
					.then(ClientCommandManager.literal("list").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						List<String> names = BlueprintManager.listNames();
						ctx.getSource().sendFeedback(Component.literal("§b[AI Builder] Blueprints: §f" + String.join(", ", names)));
						return 1;
					}))
					.then(ClientCommandManager.literal("load")
							.then(ClientCommandManager.argument("nama", StringArgumentType.word()).executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								String name = StringArgumentType.getString(ctx, "nama");
								Blueprint bp = BlueprintManager.load(name);
								if (bp == null) {
									ctx.getSource().sendError(Component.literal("Blueprint tidak ditemukan: " + name));
									return 0;
								}
								BlockPos anchor = computeFrontAnchor();
								BlueprintManager.setActive(bp, anchor);
								ctx.getSource().sendFeedback(Component.literal("§a[AI Builder] Loaded §f" + bp.name + " §7di " + anchor.toShortString()));
								return 1;
							})))
					.then(ClientCommandManager.literal("move")
							.then(ClientCommandManager.argument("x", StringArgumentType.word())
									.then(ClientCommandManager.argument("y", StringArgumentType.word())
											.then(ClientCommandManager.argument("z", StringArgumentType.word()).executes(ctx -> {
												if (!checkSingleplayer(ctx.getSource())) return 0;
												if (BlueprintManager.getActive() == null) {
													ctx.getSource().sendError(Component.literal("Belum ada blueprint aktif."));
													return 0;
												}
												BlockPos cur = BlueprintManager.getAnchor();
												try {
													int nx = parseCoord(StringArgumentType.getString(ctx, "x"), cur.getX());
													int ny = parseCoord(StringArgumentType.getString(ctx, "y"), cur.getY());
													int nz = parseCoord(StringArgumentType.getString(ctx, "z"), cur.getZ());
													BlockPos next = new BlockPos(nx, ny, nz);
													BlueprintManager.setAnchor(next);
													ctx.getSource().sendFeedback(Component.literal("§a[AI Builder] Anchor digeser ke §f" + next.toShortString()));
													return 1;
												} catch (NumberFormatException e) {
													ctx.getSource().sendError(Component.literal("Format koordinat tidak valid (angka atau ~angka)."));
													return 0;
												}
											})))))
					.then(ClientCommandManager.literal("rotate")
							.then(ClientCommandManager.argument("deg", IntegerArgumentType.integer(0, 270)).executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								int deg = IntegerArgumentType.getInteger(ctx, "deg");
								if (deg != 0 && deg != 90 && deg != 180 && deg != 270) {
									ctx.getSource().sendError(Component.literal("Gunakan rotasi 0, 90, 180, atau 270."));
									return 0;
								}
								BlueprintManager.setRotation(deg);
								ctx.getSource().sendFeedback(Component.literal("§a[AI Builder] Rotasi hologram: §f" + deg + "°"));
								return 1;
							})))
					.then(ClientCommandManager.literal("toggle").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						boolean vis = BlueprintManager.toggleVisible();
						ctx.getSource().sendFeedback(Component.literal("§a[AI Builder] Hologram: §f" + (vis ? "ON" : "OFF")));
						return 1;
					}))
					.then(ClientCommandManager.literal("clear").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						BlueprintManager.clear();
						ctx.getSource().sendFeedback(Component.literal("§e[AI Builder] Hologram dihapus."));
						return 1;
					}))
					.then(ClientCommandManager.literal("materials").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						Blueprint bp = BlueprintManager.getActive();
						if (bp == null) {
							ctx.getSource().sendError(Component.literal("Belum ada blueprint aktif."));
							return 0;
						}
						List<BlueprintManager.MaterialLine> mats = BlueprintManager.calculateMaterials();
						ctx.getSource().sendFeedback(Component.literal("§b[AI Builder] Material §f" + bp.name + "§b:"));
						for (BlueprintManager.MaterialLine m : mats) {
							String color = m.missing() == 0 ? "§a" : "§c";
							ctx.getSource().sendFeedback(Component.literal(
									color + m.displayName() + " §7— Butuh " + m.required()
											+ " | Ada " + m.owned() + " | " + color + "Kurang " + m.missing()));
						}
						return 1;
					}))
					.then(ClientCommandManager.literal("delete")
							.then(ClientCommandManager.argument("nama", StringArgumentType.word()).executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								String name = StringArgumentType.getString(ctx, "nama");
								boolean deleted = BlueprintManager.delete(name);
								ctx.getSource().sendFeedback(Component.literal(deleted
										? "§e[AI Builder] Blueprint dihapus: §f" + name
										: "§c[AI Builder] Blueprint tidak ditemukan: " + name));
								return deleted ? 1 : 0;
							})))
			);

			dispatcher.register(ClientCommandManager.literal("aimine")
					.then(ClientCommandManager.literal("hud").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						ModConfig cfg = ModConfig.get();
						cfg.showMiningHelper = !cfg.showMiningHelper;
						cfg.save();
						ctx.getSource().sendFeedback(Component.literal("§a[AI Mine] HUD: §f" + (cfg.showMiningHelper ? "ON" : "OFF")));
						return 1;
					}))
					.then(ClientCommandManager.literal("find")
							.then(ClientCommandManager.argument("ore", StringArgumentType.word()).executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								String ore = StringArgumentType.getString(ctx, "ore");
								OreScanner.setTarget(ore);
								if (!OreScanner.hasTarget()) {
									ctx.getSource().sendFeedback(Component.literal("§e[AI Mine] Scan ore dimatikan."));
								} else {
									ctx.getSource().sendFeedback(Component.literal("§b[AI Mine] Scan §f" + OreScanner.getTargetKey()
											+ "§b: §f" + OreScanner.getCachedPositions().size() + " §7blok ditemukan di sekitar Anda."));
								}
								return 1;
							})))
					.then(ClientCommandManager.literal("waypoint")
							.then(ClientCommandManager.literal("add")
									.then(ClientCommandManager.argument("nama", StringArgumentType.word()).executes(ctx -> {
										if (!checkSingleplayer(ctx.getSource())) return 0;
										Minecraft mc = Minecraft.getInstance();
										if (mc.player == null || mc.level == null) return 0;
										String name = StringArgumentType.getString(ctx, "nama");
										BlockPos p = mc.player.blockPosition();
										String dim = mc.level.dimension().identifier().toString();
										ModConfig cfg = ModConfig.get();
										cfg.waypoints.removeIf(w -> w.name.equalsIgnoreCase(name));
										cfg.waypoints.add(new ModConfig.Waypoint(name, dim, p.getX(), p.getY(), p.getZ()));
										if (cfg.activeWaypoint.isBlank()) {
											cfg.activeWaypoint = name;
										}
										cfg.save();
										ctx.getSource().sendFeedback(Component.literal("§a[AI Mine] Waypoint §f" + name + " §7disimpan di " + p.toShortString()));
										return 1;
									})))
							.then(ClientCommandManager.literal("list").executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								ModConfig cfg = ModConfig.get();
								if (cfg.waypoints.isEmpty()) {
									ctx.getSource().sendFeedback(Component.literal("§e[AI Mine] Belum ada waypoint."));
									return 1;
								}
								ctx.getSource().sendFeedback(Component.literal("§b[AI Mine] Waypoints:"));
								for (ModConfig.Waypoint wp : cfg.waypoints) {
									String mark = wp.name.equalsIgnoreCase(cfg.activeWaypoint) ? " §a[TRACKED]" : "";
									ctx.getSource().sendFeedback(Component.literal(" - §f" + wp.name + " §7(" + wp.x + ", " + wp.y + ", " + wp.z + ")" + mark));
								}
								return 1;
							}))
							.then(ClientCommandManager.literal("track")
									.then(ClientCommandManager.argument("nama", StringArgumentType.word()).executes(ctx -> {
										if (!checkSingleplayer(ctx.getSource())) return 0;
										String name = StringArgumentType.getString(ctx, "nama");
										ModConfig cfg = ModConfig.get();
										boolean exists = cfg.waypoints.stream().anyMatch(w -> w.name.equalsIgnoreCase(name));
										if (!exists) {
											ctx.getSource().sendError(Component.literal("Waypoint tidak ditemukan: " + name));
											return 0;
										}
										cfg.activeWaypoint = name;
										cfg.save();
										ctx.getSource().sendFeedback(Component.literal("§a[AI Mine] Tracking waypoint: §f" + name));
										return 1;
									})))
							.then(ClientCommandManager.literal("remove")
									.then(ClientCommandManager.argument("nama", StringArgumentType.word()).executes(ctx -> {
										if (!checkSingleplayer(ctx.getSource())) return 0;
										String name = StringArgumentType.getString(ctx, "nama");
										ModConfig cfg = ModConfig.get();
										boolean removed = cfg.waypoints.removeIf(w -> w.name.equalsIgnoreCase(name));
										if (removed && name.equalsIgnoreCase(cfg.activeWaypoint)) {
											cfg.activeWaypoint = "";
										}
										cfg.save();
										ctx.getSource().sendFeedback(Component.literal(removed
												? "§e[AI Mine] Waypoint dihapus: §f" + name
												: "§c[AI Mine] Waypoint tidak ditemukan: " + name));
										return removed ? 1 : 0;
									}))))
			);
		});
	}

	private static boolean checkSingleplayer(FabricClientCommandSource src) {
		if (!ModConfig.isSingleplayerAllowed()) {
			src.sendError(Component.literal("[AI Builder] Fitur hanya aktif di Singleplayer."));
			return false;
		}
		return true;
	}

	private static BlockPos computeFrontAnchor() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) {
			return BlockPos.ZERO;
		}
		return mc.player.blockPosition().relative(mc.player.getDirection(), 3);
	}

	private static int parseCoord(String token, int base) {
		if (token.startsWith("~")) {
			String rest = token.substring(1);
			return base + (rest.isEmpty() ? 0 : Integer.parseInt(rest));
		}
		return Integer.parseInt(token);
	}
}
