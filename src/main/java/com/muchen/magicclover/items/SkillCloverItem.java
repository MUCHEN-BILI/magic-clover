package com.muchen.magicclover.items;

import com.muchen.magicclover.ModDataComponents;
import com.muchen.magicclover.util.Fx;
import com.muchen.magicclover.util.Msg;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.function.Consumer;

/**
 * 技能幸运草的公共骨架。
 *
 * <p>右键释放技能；每次消耗一点饥饿（消耗度），有小概率碎裂。
 * 碎裂概率随使用次数递增，但不显示耐久条，保持“赌博草”的调性。</p>
 */
public abstract class SkillCloverItem extends Item {
	private final float exhaustion;
	private final int cooldownTicks;

	protected SkillCloverItem(Properties properties, float exhaustion, int cooldownTicks) {
		super(properties.component(ModDataComponents.SKILL_USES, 0).stacksTo(1));
		this.exhaustion = exhaustion;
		this.cooldownTicks = cooldownTicks;
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		if (level.isClientSide()) return InteractionResult.PASS;
		ServerLevel server = (ServerLevel) level;
		ItemStack stack = player.getItemInHand(hand);
		if (player.getCooldowns().isOnCooldown(stack)) return InteractionResult.PASS;

		int uses = stack.getOrDefault(ModDataComponents.SKILL_USES, 0);
		boolean boosted = consumeBoost(player);
		cast(server, (net.minecraft.server.level.ServerPlayer) player, boosted);
		player.causeFoodExhaustion(exhaustion);
		player.getCooldowns().addCooldown(stack, cooldownTicks);

		if (shouldBreak(uses)) {
			breakClover(server, player, hand, stack);
		} else {
			stack.set(ModDataComponents.SKILL_USES, uses + 1);
		}
		return InteractionResult.SUCCESS;
	}

	/** 消耗强化材料（如有）；返回是否成功强化。 */
	protected abstract boolean consumeBoost(Player player);

	/** 释放技能。 */
	protected abstract void cast(ServerLevel level, net.minecraft.server.level.ServerPlayer player, boolean boosted);

	/** 第 1 次必不碎；之后 8% + 2%/次，上限 20%。 */
	private static boolean shouldBreak(int uses) {
		if (uses <= 0) return false;
		double chance = Math.min(0.20, 0.08 + uses * 0.02);
		return Math.random() < chance;
	}

	private static void breakClover(ServerLevel level, Player player, InteractionHand hand, ItemStack stack) {
		stack.shrink(1);
		Fx.burst(level, player, ParticleTypes.SMOKE, 20);
		if (FabricLoader.getInstance().isModLoaded("lumenfly")) {
			Item stardust = BuiltInRegistries.ITEM.get(Identifier.fromNamespaceAndPath("lumenfly", "stardust"))
					.map(Holder::value).orElse(Items.AIR);
			if (stardust != Items.AIR) {
				Fx.dropItem(level, player.getX(), player.getY() + 0.6, player.getZ(),
						new ItemStack(stardust), 8);
				Msg.send(player, Component.translatable("msg.magicclover.skill.break.stardust"));
				return;
			}
		}
		Msg.send(player, Component.translatable("msg.magicclover.skill.break.micro"));
	}

	/** 从背包里消耗一个指定物品；找不到就不消耗任何东西。 */
	protected static boolean consumeOne(Player player, Item item) {
		var inv = player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack stack = inv.getItem(i);
			if (!stack.isEmpty() && stack.getItem() == item) {
				stack.shrink(1);
				return true;
			}
		}
		return false;
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context,
								TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
		super.appendHoverText(stack, context, display, tooltip, flag);
		tooltip.accept(Component.translatable("tooltip.magicclover.skill.break"));
	}
}
