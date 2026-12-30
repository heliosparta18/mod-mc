package com.daffacandi.honor;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public final class HonorNetworking {
	private HonorNetworking() {}

	public record HonorSyncPayload(
			int score,
			int delta,
			int bountyRemaining,
			int emeraldCount,
			int pityCounter,
			boolean witnessAlert,
			boolean tierChanged,
			boolean truceActive,
			int personalBest,
			int personalWorst,
			String dynamicSubtitle,
			String recentLog
	) implements CustomPacketPayload {
		public static final Type<HonorSyncPayload> TYPE =
				new Type<>(Identifier.fromNamespaceAndPath("honor", "sync"));
		public static final StreamCodec<FriendlyByteBuf, HonorSyncPayload> CODEC = StreamCodec.of(
				(buf, p) -> {
					buf.writeInt(p.score);
					buf.writeInt(p.delta);
					buf.writeInt(p.bountyRemaining);
					buf.writeInt(p.emeraldCount);
					buf.writeInt(p.pityCounter);
					buf.writeBoolean(p.witnessAlert);
					buf.writeBoolean(p.tierChanged);
					buf.writeBoolean(p.truceActive);
					buf.writeInt(p.personalBest);
					buf.writeInt(p.personalWorst);
					buf.writeUtf(p.dynamicSubtitle == null ? "" : p.dynamicSubtitle);
					buf.writeUtf(p.recentLog == null ? "" : p.recentLog);
				},
				buf -> new HonorSyncPayload(
						buf.readInt(),
						buf.readInt(),
						buf.readInt(),
						buf.readInt(),
						buf.readInt(),
						buf.readBoolean(),
						buf.readBoolean(),
						buf.readBoolean(),
						buf.readInt(),
						buf.readInt(),
						buf.readUtf(),
						buf.readUtf()
				)
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	public record VillagerSwingPayload(int entityId) implements CustomPacketPayload {
		public static final Type<VillagerSwingPayload> TYPE =
				new Type<>(Identifier.fromNamespaceAndPath("honor", "villager_swing"));
		public static final StreamCodec<FriendlyByteBuf, VillagerSwingPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.INT, VillagerSwingPayload::entityId,
				VillagerSwingPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	public record VillagerAggroPayload(int entityId, boolean attacking) implements CustomPacketPayload {
		public static final Type<VillagerAggroPayload> TYPE =
				new Type<>(Identifier.fromNamespaceAndPath("honor", "villager_aggro"));
		public static final StreamCodec<FriendlyByteBuf, VillagerAggroPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.INT, VillagerAggroPayload::entityId,
				ByteBufCodecs.BOOL, VillagerAggroPayload::attacking,
				VillagerAggroPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	public record PayBountyPayload(int emeralds) implements CustomPacketPayload {
		public static final Type<PayBountyPayload> TYPE =
				new Type<>(Identifier.fromNamespaceAndPath("honor", "pay_bounty"));
		public static final StreamCodec<FriendlyByteBuf, PayBountyPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.INT, PayBountyPayload::emeralds,
				PayBountyPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	public record OpenScreenPayload(String leaderboard) implements CustomPacketPayload {
		public static final Type<OpenScreenPayload> TYPE =
				new Type<>(Identifier.fromNamespaceAndPath("honor", "open_screen"));
		public static final StreamCodec<FriendlyByteBuf, OpenScreenPayload> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, OpenScreenPayload::leaderboard,
				OpenScreenPayload::new
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	public record VillageEventBannerPayload(byte eventType, byte honorTier, boolean isVictory, String text) implements CustomPacketPayload {
		public static final Type<VillageEventBannerPayload> TYPE =
				new Type<>(Identifier.fromNamespaceAndPath("honor", "event_banner"));
		public static final StreamCodec<FriendlyByteBuf, VillageEventBannerPayload> CODEC = StreamCodec.of(
				(buf, p) -> {
					buf.writeByte(p.eventType);
					buf.writeByte(p.honorTier);
					buf.writeBoolean(p.isVictory);
					buf.writeUtf(p.text == null ? "" : p.text);
				},
				buf -> new VillageEventBannerPayload(
						buf.readByte(),
						buf.readByte(),
						buf.readBoolean(),
						buf.readUtf()
				)
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** kind: 1 = OUTLAW village entry banner (KOF '97 bevel), 2 = mini gift/milestone toast */
	public record HonorToastPayload(byte kind, byte honorTier, String title, String subtitle) implements CustomPacketPayload {
		public static final Type<HonorToastPayload> TYPE =
				new Type<>(Identifier.fromNamespaceAndPath("honor", "toast"));
		public static final StreamCodec<FriendlyByteBuf, HonorToastPayload> CODEC = StreamCodec.of(
				(buf, p) -> {
					buf.writeByte(p.kind);
					buf.writeByte(p.honorTier);
					buf.writeUtf(p.title == null ? "" : p.title);
					buf.writeUtf(p.subtitle == null ? "" : p.subtitle);
				},
				buf -> new HonorToastPayload(
						buf.readByte(),
						buf.readByte(),
						buf.readUtf(),
						buf.readUtf()
				)
		);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}
}
