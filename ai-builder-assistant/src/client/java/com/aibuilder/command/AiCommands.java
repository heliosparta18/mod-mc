package com.aibuilder.command;

import com.aibuilder.AiBuilderClient;
import com.aibuilder.ai.AssistantRouter;
import com.aibuilder.ai.ChatMemory;
import com.aibuilder.blueprint.Blueprint;
import com.aibuilder.blueprint.BlueprintExporter;
import com.aibuilder.blueprint.BlueprintManager;
import com.aibuilder.blueprint.BlueprintRegistry;
import com.aibuilder.blueprint.UndoManager;
import com.aibuilder.config.ModConfig;
import com.aibuilder.hud.ClarityDashboardScreen;
import com.aibuilder.hud.MiningHudOverlay;
import com.aibuilder.hud.UiSounds;
import com.aibuilder.render.HologramRenderer;
import com.aibuilder.render.OreScanner;
import com.aibuilder.render.hologram.EasyPlaceHandler;
import com.aibuilder.render.hologram.LayerRange;
import com.aibuilder.render.hologram.LitematicFormatIO;
import com.aibuilder.render.hologram.SchematicWorldRenderer;
import com.aibuilder.ui.AiBuilderScreen;
import com.mojang.brigadier.arguments.FloatArgumentType;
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
					.then(ClientCommandManager.literal("panel").executes(ctx -> {
						Minecraft mc = Minecraft.getInstance();
						mc.execute(() -> mc.setScreen(new AiBuilderScreen(AiBuilderScreen.Tab.CHAT)));
						return 1;
					}))
					.then(ClientCommandManager.literal("settings").executes(ctx -> {
						Minecraft mc = Minecraft.getInstance();
						mc.execute(() -> mc.setScreen(new AiBuilderScreen(AiBuilderScreen.Tab.PREFS)));
						return 1;
					}))
					.then(ClientCommandManager.literal("blueprint").executes(ctx -> {
						Minecraft mc = Minecraft.getInstance();
						mc.execute(() -> mc.setScreen(new AiBuilderScreen(AiBuilderScreen.Tab.BUILD, AiBuilderScreen.BuildSub.HOLO)));
						return 1;
					}))
					.then(ClientCommandManager.literal("finder").executes(ctx -> {
						Minecraft mc = Minecraft.getInstance();
						mc.execute(() -> mc.setScreen(new ClarityDashboardScreen(ClarityDashboardScreen.Section.FINDER)));
						return 1;
					}))
					.then(ClientCommandManager.literal("reset").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						ChatMemory.get().clear();
						ctx.getSource().sendFeedback(Component.literal("§e[AI] Memori percakapan direset."));
						return 1;
					}))
					.then(ClientCommandManager.literal("status").executes(ctx -> {
						ModConfig cfg = ModConfig.get();
						boolean sp = ModConfig.isSingleplayerAllowed();
						ctx.getSource().sendFeedback(Component.literal(
								"§b[AI Status] Mode: §fHybrid (Local + Proxy)"
										+ " §7| Singleplayer: " + (sp ? "§aAktif" : "§eMultiplayer (Hologram/Sensor Nonaktif)")));
						return 1;
					}))
					.then(ClientCommandManager.literal("clear").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						OreScanner.clear();
						BlueprintManager.clear();
						HologramRenderer.resetCircuitBreaker();
						ctx.getSource().sendFeedback(Component.literal("§e[AI] Finder & hologram dibersihkan."));
						return 1;
					}))
					.then(ClientCommandManager.literal("panic").executes(ctx -> {
						HologramRenderer.panicReset();
						ctx.getSource().sendFeedback(Component.literal("§e[AI] Panic Reset: overlay dimatikan & renderer direset."));
						return 1;
					}))
					.then(ClientCommandManager.literal("undo").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						String label = UndoManager.undo();
						ctx.getSource().sendFeedback(Component.literal(label != null
								? "§e[AI] Undo: §f" + label : "§7[AI] Tidak ada aksi untuk di-undo."));
						return 1;
					}))
					.then(ClientCommandManager.literal("reload").executes(ctx -> {
						BlueprintRegistry.reload();
						ModConfig.load();
						ctx.getSource().sendFeedback(Component.literal("§a[AI] Blueprint custom & config dimuat ulang."));
						return 1;
					}))
					.then(ClientCommandManager.literal("l+").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						int l = BlueprintManager.nextLayer();
						ctx.getSource().sendFeedback(Component.literal("§a[AI] Layer Y: §f" + l));
						return 1;
					}))
					.then(ClientCommandManager.literal("l-").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						int l = BlueprintManager.prevLayer();
						ctx.getSource().sendFeedback(Component.literal("§a[AI] Layer Y: §f" + l));
						return 1;
					}))
					.then(ClientCommandManager.literal("r").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						int rot = BlueprintManager.rotate90();
						ctx.getSource().sendFeedback(Component.literal("§a[AI] Rotasi: §f" + rot + "°"));
						return 1;
					}))
					.then(ClientCommandManager.literal("mat").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						if (BlueprintManager.getActive() == null) {
							ctx.getSource().sendError(Component.literal("Belum ada blueprint aktif."));
							return 0;
						}
						for (var m : BlueprintManager.calculateMaterials()) {
							String c = m.missing() == 0 ? "§a" : "§c";
							ctx.getSource().sendFeedback(Component.literal(c + m.displayName() + " §7" + m.owned() + "/" + m.required() + " (" + c + "-" + m.missing() + "§7)"));
						}
						return 1;
					}))
					.then(ClientCommandManager.literal("pos1").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						Minecraft mc = Minecraft.getInstance();
						if (mc.player != null) {
							BlockPos p = mc.player.blockPosition();
							BlueprintExporter.setPos1(p);
							ctx.getSource().sendFeedback(Component.literal("§a[AI] Pos1 diset ke §f" + p.toShortString()));
						}
						return 1;
					}))
					.then(ClientCommandManager.literal("pos2").executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						Minecraft mc = Minecraft.getInstance();
						if (mc.player != null) {
							BlockPos p = mc.player.blockPosition();
							BlueprintExporter.setPos2(p);
							ctx.getSource().sendFeedback(Component.literal("§a[AI] Pos2 diset ke §f" + p.toShortString()));
						}
						return 1;
					}))
					.then(ClientCommandManager.literal("save")
							.then(ClientCommandManager.argument("nama", StringArgumentType.word()).executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								String res = BlueprintExporter.saveFromWorld(Minecraft.getInstance(), StringArgumentType.getString(ctx, "nama"));
								ctx.getSource().sendFeedback(Component.literal("§b[AI] §f" + res));
								return 1;
							})))
					.then(ClientCommandManager.literal("f")
							.then(ClientCommandManager.argument("block", StringArgumentType.word()).executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								String target = StringArgumentType.getString(ctx, "block");
								boolean ok = OreScanner.setTarget(target);
								ctx.getSource().sendFeedback(Component.literal(ok
										? "§b[Finder] Mencari §f" + OreScanner.getTargetKey() + " §7(" + OreScanner.getCachedPositions().size() + " terdeteksi)"
										: "§e[Finder] Target tidak valid atau dibersihkan."));
								return ok ? 1 : 0;
							})))
					.then(ClientCommandManager.literal("find")
							.then(ClientCommandManager.argument("block", StringArgumentType.word()).executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								String target = StringArgumentType.getString(ctx, "block");
								boolean ok = OreScanner.setTarget(target);
								ctx.getSource().sendFeedback(Component.literal(ok
										? "§b[Finder] Mencari §f" + OreScanner.getTargetKey() + " §7(" + OreScanner.getCachedPositions().size() + " terdeteksi)"
										: "§e[Finder] Target tidak valid atau dibersihkan."));
								return ok ? 1 : 0;
							})))
					.then(ClientCommandManager.argument("pesan", StringArgumentType.greedyString()).executes(ctx -> {
						if (!checkSingleplayer(ctx.getSource())) return 0;
						String msg = StringArgumentType.getString(ctx, "pesan");
						ChatMemory.get().add("USER", msg, "USER", null);
						UiSounds.playSend();
						AssistantRouter.handleInput(msg).thenAccept(res -> {
							Minecraft mc = Minecraft.getInstance();
							mc.execute(() -> {
								ChatMemory.get().add(res.fromCloud() ? "AI_CLOUD" : "AI_LOCAL", res.text(), res.sourceTag(), res.blueprintId());
								UiSounds.playReceive();
								MiningHudOverlay.showToast(res.text());
							});
						});
						return 1;
					}))
			);

			dispatcher.register(ClientCommandManager.literal("aibuild")
					.then(ClientCommandManager.literal("ui").executes(ctx -> {
						Minecraft mc = Minecraft.getInstance();
						mc.execute(() -> mc.setScreen(new AiBuilderScreen()));
						return 1;
					}))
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
					.then(ClientCommandManager.literal("holo")
							.then(ClientCommandManager.literal("toggle").executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								boolean vis = BlueprintManager.toggleVisible();
								ctx.getSource().sendFeedback(Component.literal("§a[Holo] Tampilan: §f" + (vis ? "ON" : "OFF")));
								return 1;
							}))
							.then(ClientCommandManager.literal("layer")
									.then(ClientCommandManager.literal("all").executes(ctx -> {
										if (!checkSingleplayer(ctx.getSource())) return 0;
										SchematicWorldRenderer.setLayerOverride(LayerRange.Mode.ALL, 0);
										ctx.getSource().sendFeedback(Component.literal("§a[Holo] Layer: §fALL"));
										return 1;
									}))
									.then(ClientCommandManager.literal("single")
											.then(ClientCommandManager.argument("y", IntegerArgumentType.integer(0, 64)).executes(ctx -> {
												if (!checkSingleplayer(ctx.getSource())) return 0;
												int y = IntegerArgumentType.getInteger(ctx, "y");
												SchematicWorldRenderer.setLayerOverride(LayerRange.Mode.SINGLE_LAYER, y);
												ctx.getSource().sendFeedback(Component.literal("§a[Holo] Layer: §fSINGLE Y=" + y));
												return 1;
											})))
									.then(ClientCommandManager.literal("below")
											.then(ClientCommandManager.argument("y", IntegerArgumentType.integer(0, 64)).executes(ctx -> {
												if (!checkSingleplayer(ctx.getSource())) return 0;
												int y = IntegerArgumentType.getInteger(ctx, "y");
												SchematicWorldRenderer.setLayerOverride(LayerRange.Mode.ALL_BELOW, y);
												ctx.getSource().sendFeedback(Component.literal("§a[Holo] Layer: §fBELOW Y=" + y));
												return 1;
											})))
									.then(ClientCommandManager.literal("above")
											.then(ClientCommandManager.argument("y", IntegerArgumentType.integer(0, 64)).executes(ctx -> {
												if (!checkSingleplayer(ctx.getSource())) return 0;
												int y = IntegerArgumentType.getInteger(ctx, "y");
												SchematicWorldRenderer.setLayerOverride(LayerRange.Mode.ALL_ABOVE, y);
												ctx.getSource().sendFeedback(Component.literal("§a[Holo] Layer: §fABOVE Y=" + y));
												return 1;
											}))))
							.then(ClientCommandManager.literal("rotate").executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								int rot = BlueprintManager.rotate90();
								ctx.getSource().sendFeedback(Component.literal("§a[Holo] Rotasi: §f" + rot + "°"));
								return 1;
							}))
							.then(ClientCommandManager.literal("mirror").executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								boolean m = BlueprintManager.toggleMirror();
								ctx.getSource().sendFeedback(Component.literal("§a[Holo] Mirror: §f" + (m ? "LEFT_RIGHT" : "NONE")));
								return 1;
							}))
							.then(ClientCommandManager.literal("here").executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								BlockPos anchor = computeFrontAnchor();
								BlueprintManager.setAnchor(anchor);
								ctx.getSource().sendFeedback(Component.literal("§a[Holo] Anchor dipindah ke §f" + anchor.toShortString()));
								return 1;
							}))
							.then(ClientCommandManager.literal("move")
									.then(ClientCommandManager.argument("x", StringArgumentType.word())
											.then(ClientCommandManager.argument("y", StringArgumentType.word())
													.then(ClientCommandManager.argument("z", StringArgumentType.word()).executes(ctx -> {
														if (!checkSingleplayer(ctx.getSource())) return 0;
														BlockPos cur = BlueprintManager.getAnchor();
														try {
															int nx = parseCoord(StringArgumentType.getString(ctx, "x"), cur.getX());
															int ny = parseCoord(StringArgumentType.getString(ctx, "y"), cur.getY());
															int nz = parseCoord(StringArgumentType.getString(ctx, "z"), cur.getZ());
															BlockPos next = new BlockPos(nx, ny, nz);
															BlueprintManager.setAnchor(next);
															ctx.getSource().sendFeedback(Component.literal("§a[Holo] Anchor: §f" + next.toShortString()));
															return 1;
														} catch (NumberFormatException e) {
															ctx.getSource().sendError(Component.literal("Format koordinat tidak valid."));
															return 0;
														}
													})))))
							.then(ClientCommandManager.literal("alpha")
									.then(ClientCommandManager.argument("val", FloatArgumentType.floatArg(0.1f, 1.0f)).executes(ctx -> {
										if (!checkSingleplayer(ctx.getSource())) return 0;
										float v = FloatArgumentType.getFloat(ctx, "val");
										SchematicWorldRenderer.setGhostAlpha(v);
										ctx.getSource().sendFeedback(Component.literal("§a[Holo] Alpha: §f" + String.format("%.2f", v)));
										return 1;
									})))
							.then(ClientCommandManager.literal("verifier")
									.then(ClientCommandManager.literal("on").executes(ctx -> {
										SchematicWorldRenderer.setVerifierEnabled(true);
										ctx.getSource().sendFeedback(Component.literal("§a[Holo] Verifier: §fON"));
										return 1;
									}))
									.then(ClientCommandManager.literal("off").executes(ctx -> {
										SchematicWorldRenderer.setVerifierEnabled(false);
										ctx.getSource().sendFeedback(Component.literal("§e[Holo] Verifier: §fOFF"));
										return 1;
									})))
							.then(ClientCommandManager.literal("extra")
									.then(ClientCommandManager.literal("on").executes(ctx -> {
										SchematicWorldRenderer.setShowExtraBlocks(true);
										ctx.getSource().sendFeedback(Component.literal("§a[Holo] Extra Block Overlay: §fON"));
										return 1;
									}))
									.then(ClientCommandManager.literal("off").executes(ctx -> {
										SchematicWorldRenderer.setShowExtraBlocks(false);
										ctx.getSource().sendFeedback(Component.literal("§e[Holo] Extra Block Overlay: §fOFF"));
										return 1;
									})))
							.then(ClientCommandManager.literal("innersides")
									.then(ClientCommandManager.literal("on").executes(ctx -> {
										SchematicWorldRenderer.setTranslucentInnerSides(true);
										ctx.getSource().sendFeedback(Component.literal("§a[Holo] Translucent Inner Sides: §fON"));
										return 1;
									}))
									.then(ClientCommandManager.literal("off").executes(ctx -> {
										SchematicWorldRenderer.setTranslucentInnerSides(false);
										ctx.getSource().sendFeedback(Component.literal("§e[Holo] Translucent Inner Sides: §fOFF"));
										return 1;
									})))
							.then(ClientCommandManager.literal("easyplace")
									.then(ClientCommandManager.literal("on").executes(ctx -> {
										EasyPlaceHandler.setEnabled(true);
										ctx.getSource().sendFeedback(Component.literal("§a[Holo] Easy Place Mode: §fON"));
										return 1;
									}))
									.then(ClientCommandManager.literal("off").executes(ctx -> {
										EasyPlaceHandler.setEnabled(false);
										ctx.getSource().sendFeedback(Component.literal("§e[Holo] Easy Place Mode: §fOFF"));
										return 1;
									})))
							.then(ClientCommandManager.literal("verify").executes(ctx -> {
								var s = SchematicWorldRenderer.getVerifierSummary();
								int total = s.matched() + s.missing() + s.wrongState() + s.wrongBlock();
								int pct = total > 0 ? Math.round((s.matched() * 100.0f) / total) : 0;
								ctx.getSource().sendFeedback(Component.literal(
										"§b[Holo Verifier] §aMatch: " + s.matched() + " (" + pct + "%)"
												+ " §7| §bMissing: " + s.missing()
												+ " §7| §6WrongState: " + s.wrongState()
												+ " §7| §cWrongBlock: " + s.wrongBlock()
												+ " §7| §eExtra: " + s.extra()));
								return 1;
							}))
							.then(ClientCommandManager.literal("export")
									.then(ClientCommandManager.argument("nama", StringArgumentType.word()).executes(ctx -> {
										Blueprint bp = BlueprintManager.getActive();
										if (bp == null) {
											ctx.getSource().sendError(Component.literal("Belum ada blueprint aktif."));
											return 0;
										}
										try {
											var out = LitematicFormatIO.exportBlueprint(bp, StringArgumentType.getString(ctx, "nama"));
											ctx.getSource().sendFeedback(Component.literal("§a[Holo] Exported ke §f" + out.getFileName()));
											return 1;
										} catch (Exception ex) {
											ctx.getSource().sendError(Component.literal("Gagal export: " + ex.getMessage()));
											return 0;
										}
									})))
							.then(ClientCommandManager.literal("import")
									.then(ClientCommandManager.argument("nama", StringArgumentType.word()).executes(ctx -> {
										try {
											Blueprint bp = LitematicFormatIO.importLitematic(StringArgumentType.getString(ctx, "nama"));
											if (bp == null) {
												ctx.getSource().sendError(Component.literal("File .litematic tidak ditemukan di folder schematics/."));
												return 0;
											}
											BlockPos anchor = computeFrontAnchor();
											BlueprintManager.setActive(bp, anchor);
											ctx.getSource().sendFeedback(Component.literal("§a[Holo] Imported §f" + bp.name + " §7di " + anchor.toShortString()));
											return 1;
										} catch (Exception ex) {
											ctx.getSource().sendError(Component.literal("Gagal import: " + ex.getMessage()));
											return 0;
										}
									})))
							.then(ClientCommandManager.literal("clear").executes(ctx -> {
								if (!checkSingleplayer(ctx.getSource())) return 0;
								SchematicWorldRenderer.clearAll();
								BlueprintManager.clear();
								ctx.getSource().sendFeedback(Component.literal("§e[Holo] Hologram & cache dibersihkan."));
								return 1;
							})))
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
						cfg.enableMiningGuide = !cfg.enableMiningGuide;
						cfg.save();
						ctx.getSource().sendFeedback(Component.literal("§a[AI Mine] HUD: §f" + (cfg.enableMiningGuide ? "ON" : "OFF")));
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
