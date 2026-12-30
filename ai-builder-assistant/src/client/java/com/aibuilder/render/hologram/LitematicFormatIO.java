package com.aibuilder.render.hologram;

import com.aibuilder.blueprint.Blueprint;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Pure vanilla NBT reader/writer for standard .litematic schematic files
 * (Metadata, Regions, BlockStatePalette, bit-packed BlockStates long array).
 * Zero external dependencies on Litematica or MaLiLib.
 */
public final class LitematicFormatIO {
	private static final Path SCHEMATICS_DIR = FabricLoader.getInstance().getGameDir().resolve("schematics");

	private LitematicFormatIO() {}

	public static Path getSchematicsDir() {
		return SCHEMATICS_DIR;
	}

	public static Path exportBlueprint(Blueprint bp, String fileName) throws Exception {
		Files.createDirectories(SCHEMATICS_DIR);
		String safe = (fileName == null || fileName.isBlank()) ? bp.name : fileName.trim();
		if (!safe.endsWith(".litematic")) safe = safe + ".litematic";
		Path out = SCHEMATICS_DIR.resolve(safe).normalize();
		if (!out.startsWith(SCHEMATICS_DIR.normalize())) {
			throw new IllegalArgumentException("Invalid file name");
		}

		int sx = Math.max(1, bp.size[0]);
		int sy = Math.max(1, bp.size[1]);
		int sz = Math.max(1, bp.size[2]);

		// Build palette (index 0 = minecraft:air)
		List<BlockState> palette = new ArrayList<>();
		Map<BlockState, Integer> paletteIdx = new LinkedHashMap<>();
		BlockState air = Blocks.AIR.defaultBlockState();
		palette.add(air);
		paletteIdx.put(air, 0);

		int volume = sx * sy * sz;
		int[] indices = new int[volume];
		for (Blueprint.BlockEntry e : bp.blocks) {
			if (e.dx() < 0 || e.dx() >= sx || e.dy() < 0 || e.dy() >= sy || e.dz() < 0 || e.dz() >= sz) continue;
			BlockState st = e.state() != null ? e.state() : air;
			int idx = paletteIdx.computeIfAbsent(st, s -> {
				int next = palette.size();
				palette.add(s);
				return next;
			});
			int flat = (e.dy() * sz + e.dz()) * sx + e.dx();
			indices[flat] = idx;
		}

		int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, palette.size() - 1)));
		long[] packed = packIndices(indices, bits);

		CompoundTag root = new CompoundTag();
		root.putInt("Version", 6);
		root.putInt("MinecraftDataVersion", 4189);

		CompoundTag meta = new CompoundTag();
		meta.putString("Name", bp.name);
		meta.putString("Author", "AI Builder");
		meta.putString("Description", "Exported from AI Builder Assistant");
		long now = System.currentTimeMillis();
		meta.putLong("TimeCreated", now);
		meta.putLong("TimeModified", now);
		meta.putInt("TotalBlocks", bp.blocks.size());
		meta.putInt("TotalVolume", volume);
		meta.putInt("RegionCount", 1);
		CompoundTag enc = new CompoundTag();
		enc.putInt("x", sx); enc.putInt("y", sy); enc.putInt("z", sz);
		meta.put("EnclosingSize", enc);
		root.put("Metadata", meta);

		CompoundTag region = new CompoundTag();
		CompoundTag posTag = new CompoundTag();
		posTag.putInt("x", 0); posTag.putInt("y", 0); posTag.putInt("z", 0);
		region.put("Position", posTag);
		CompoundTag sizeTag = new CompoundTag();
		sizeTag.putInt("x", sx); sizeTag.putInt("y", sy); sizeTag.putInt("z", sz);
		region.put("Size", sizeTag);

		ListTag palTag = new ListTag();
		for (BlockState st : palette) {
			palTag.add(encodeState(st));
		}
		region.put("BlockStatePalette", palTag);
		region.putLongArray("BlockStates", packed);
		region.put("Entities", new ListTag());
		region.put("TileEntities", new ListTag());

		CompoundTag regions = new CompoundTag();
		regions.put("Main", region);
		root.put("Regions", regions);

		NbtIo.writeCompressed(root, out);
		return out;
	}

	public static Blueprint importLitematic(String fileName) throws Exception {
		String safe = fileName.trim();
		if (!safe.endsWith(".litematic")) safe = safe + ".litematic";
		Path in = SCHEMATICS_DIR.resolve(safe).normalize();
		if (in.startsWith(SCHEMATICS_DIR.normalize()) && Files.isRegularFile(in)) {
			CompoundTag root = NbtIo.readCompressed(in, NbtAccounter.unlimitedHeap());
			return parseRoot(root, fileName);
		}
		// Fallback: load bundled .litematic directly from mod JAR resources
		String resPath = "/assets/ai-builder-assistant/schematics/" + safe.toLowerCase();
		try (var stream = LitematicFormatIO.class.getResourceAsStream(resPath)) {
			if (stream == null) return null;
			CompoundTag root = NbtIo.readCompressed(stream, NbtAccounter.unlimitedHeap());
			return parseRoot(root, fileName);
		}
	}

	private static Blueprint parseRoot(CompoundTag root, String fileName) {
		CompoundTag regions = root.getCompoundOrEmpty("Regions");
		if (regions.isEmpty()) return null;

		String firstKey = regions.keySet().iterator().next();
		CompoundTag reg = regions.getCompoundOrEmpty(firstKey);
		CompoundTag szTag = reg.getCompoundOrEmpty("Size");
		int sx = Math.abs(szTag.getIntOr("x", 1));
		int sy = Math.abs(szTag.getIntOr("y", 1));
		int sz = Math.abs(szTag.getIntOr("z", 1));

		ListTag palTag = reg.getListOrEmpty("BlockStatePalette");
		List<BlockState> palette = new ArrayList<>();
		for (Tag t : palTag) {
			if (t instanceof CompoundTag ct) {
				palette.add(decodeState(ct));
			}
		}
		if (palette.isEmpty()) return null;

		long[] packed = reg.getLongArray("BlockStates").orElse(new long[0]);
		int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, palette.size() - 1)));
		int volume = sx * sy * sz;
		int[] indices = unpackIndices(packed, volume, bits);

		List<Blueprint.BlockEntry> entries = new ArrayList<>();
		for (int y = 0; y < sy; y++) {
			for (int z = 0; z < sz; z++) {
				for (int x = 0; x < sx; x++) {
					int idx = indices[(y * sz + z) * sx + x];
					if (idx < 0 || idx >= palette.size()) continue;
					BlockState st = palette.get(idx);
					if (st == null || st.isAir()) continue;
					String id = BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
					entries.add(new Blueprint.BlockEntry(x, y, z, id, st));
				}
			}
		}
		String bpName = root.getCompoundOrEmpty("Metadata").getStringOr("Name", fileName);
		return new Blueprint(bpName, new int[]{sx, sy, sz}, entries);
	}

	private static long[] packIndices(int[] indices, int bits) {
		int totalBits = indices.length * bits;
		long[] data = new long[(totalBits + 63) / 64];
		long mask = (1L << bits) - 1L;
		for (int i = 0; i < indices.length; i++) {
			int bitIdx = i * bits;
			int arrIdx = bitIdx >>> 6;
			int bitOff = bitIdx & 63;
			long val = indices[i] & mask;
			data[arrIdx] |= val << bitOff;
			if (bitOff + bits > 64 && arrIdx + 1 < data.length) {
				data[arrIdx + 1] |= val >>> (64 - bitOff);
			}
		}
		return data;
	}

	private static int[] unpackIndices(long[] data, int count, int bits) {
		int[] out = new int[count];
		long mask = (1L << bits) - 1L;
		for (int i = 0; i < count; i++) {
			int bitIdx = i * bits;
			int arrIdx = bitIdx >>> 6;
			if (arrIdx >= data.length) break;
			int bitOff = bitIdx & 63;
			long val = data[arrIdx] >>> bitOff;
			if (bitOff + bits > 64 && arrIdx + 1 < data.length) {
				val |= data[arrIdx + 1] << (64 - bitOff);
			}
			out[i] = (int) (val & mask);
		}
		return out;
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static CompoundTag encodeState(BlockState st) {
		CompoundTag tag = new CompoundTag();
		tag.putString("Name", BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString());
		if (!st.getValues().isEmpty()) {
			CompoundTag props = new CompoundTag();
			for (var e : st.getValues().entrySet()) {
				Property p = e.getKey();
				props.putString(p.getName(), p.getName(e.getValue()));
			}
			tag.put("Properties", props);
		}
		return tag;
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static BlockState decodeState(CompoundTag tag) {
		String name = tag.getStringOr("Name", "minecraft:air");
		Optional<BlockState> opt = Blueprint.tryResolveState(name);
		if (opt.isEmpty()) return Blocks.AIR.defaultBlockState();
		BlockState st = opt.get();
		Block b = st.getBlock();
		CompoundTag props = tag.getCompoundOrEmpty("Properties");
		for (String k : props.keySet()) {
			Property p = b.getStateDefinition().getProperty(k);
			if (p != null) {
				String valStr = props.getStringOr(k, "");
				Optional val = p.getValue(valStr);
				if (val.isPresent()) {
					st = st.setValue(p, (Comparable) val.get());
				}
			}
		}
		return st;
	}
}
