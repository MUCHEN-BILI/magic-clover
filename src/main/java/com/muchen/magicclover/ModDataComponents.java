package com.muchen.magicclover;

import com.mojang.serialization.Codec;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;

/** 技能草的自定义数据组件：记录已使用次数（用于递增碎裂概率，不显示耐久条）。 */
public final class ModDataComponents {
	private ModDataComponents() {}

	public static final DataComponentType<Integer> SKILL_USES =
			DataComponentType.<Integer>builder()
					.persistent(Codec.INT)
					.networkSynchronized(ByteBufCodecs.INT)
					.build();

	public static void register() {
		Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,
				MagicCloverMod.id("skill_uses"), SKILL_USES);
	}
}
