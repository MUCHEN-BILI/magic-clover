package com.muchen.magicclover.data;

import com.mojang.serialization.Codec;
import com.muchen.magicclover.util.ModItemFilterRules;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 每玩家独立的模组物品过滤覆盖表。
 *
 * <p>不存“全量白名单”，只存玩家改过的物品：true=强制允许，false=强制剔除。
 * 没改过的物品走智能默认（可疑物品默认剔除，其余默认允许）。</p>
 */
public class ModItemFilterData extends SavedData {
	private static final Codec<Map<UUID, Map<String, Boolean>>> CONTENT_CODEC =
			Codec.unboundedMap(
					Codec.STRING.xmap(UUID::fromString, UUID::toString),
					Codec.unboundedMap(Codec.STRING, Codec.BOOL));

	public static final Codec<ModItemFilterData> CODEC =
			CONTENT_CODEC.xmap(ModItemFilterData::new, data -> data.overrides);

	public static final SavedDataType<ModItemFilterData> TYPE = new SavedDataType<>(
			"magicclover_item_filter", ModItemFilterData::new, CODEC, DataFixTypes.LEVEL);

	private final Map<UUID, Map<String, Boolean>> overrides = new HashMap<>();

	public ModItemFilterData() {}

	private ModItemFilterData(Map<UUID, Map<String, Boolean>> loaded) {
		loaded.forEach((uuid, map) -> overrides.put(uuid, new LinkedHashMap<>(map)));
	}

	public static ModItemFilterData get(ServerLevel level) {
		return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
	}

	private Map<String, Boolean> map(UUID owner) {
		return overrides.computeIfAbsent(owner, k -> new LinkedHashMap<>());
	}

	public Map<String, Boolean> getOverrides(UUID owner) {
		return new LinkedHashMap<>(map(owner));
	}

	public void setOverride(UUID owner, String id, boolean allowed) {
		map(owner).put(id, allowed);
		setDirty();
	}

	public void clear(UUID owner) {
		overrides.remove(owner);
		setDirty();
	}

	/** 玩家实际抽卡时用的最终判定。 */
	public boolean isAllowed(UUID owner, Item item, Identifier id) {
		if (!ModItemFilterRules.isCandidate(item, id)) return false;
		Boolean explicitly = map(owner).get(id.toString());
		if (explicitly != null) return explicitly;
		return !ModItemFilterRules.isSuspicious(item, id);
	}

	/** 供服务端奖池构建使用。 */
	public boolean isAllowed(UUID owner, Item item) {
		return isAllowed(owner, item, BuiltInRegistries.ITEM.getKey(item));
	}
}
