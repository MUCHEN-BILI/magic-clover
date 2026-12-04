package com.muchen.magicclover.util;

import com.muchen.magicclover.MagicCloverMod;
import com.muchen.magicclover.config.ModConfig;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Locale;

/** 模组物品池的候选与「可疑物品」判定，服务端与客户端共用同一套规则。 */
public final class ModItemFilterRules {
	private ModItemFilterRules() {}

	/** 是否属于可被玩家勾选的模组候选物品。 */
	public static boolean isCandidate(Item item, Identifier id) {
		if (item == null || item == Items.AIR || id == null) return false;
		String ns = id.getNamespace();
		if (ns.equals("minecraft") || ns.equals(MagicCloverMod.MOD_ID)) return false;
		ModConfig cfg = ModConfig.get();
		if (cfg.modItemBlacklistNamespaces.contains(ns)) return false;
		if (cfg.modItemBlacklist.contains(id.toString())) return false;
		return true;
	}

	/** 疑似展示/占位/调试用物品：默认剔除，但玩家可以覆盖。 */
	public static boolean isSuspicious(Item item, Identifier id) {
		if (item == null || item == Items.AIR || id == null) return true;
		String ns = id.getNamespace();
		String path = id.getPath().toLowerCase(Locale.ROOT);
		if (ns.equals("items_displayed") || ns.equals("prefab")) return true;
		if (ns.contains("display") || path.contains("display")) return true;
		if (path.contains("debug") || path.contains("test") || path.contains("dummy")
				|| path.contains("placeholder") || path.contains("spawner")
				|| path.contains("command") || path.contains("barrier")
				|| path.contains("structure_block") || path.contains("jigsaw")
				|| path.contains("creative") || path.contains("missing")
				|| path.contains("item_proxy") || path.contains("fluid") && path.contains("block")) {
			return true;
		}
		try {
			String name = item.getName(new ItemStack(item)).getString();
			if (name.equals(id.toString()) || name.equals(path)) return true;
		} catch (Throwable ignored) {
			// 某些物品在没有注册表上下文时取名字会失败，忽略即可
		}
		return false;
	}
}
