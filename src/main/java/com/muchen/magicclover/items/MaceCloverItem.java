package com.muchen.magicclover.items;

import com.muchen.magicclover.util.Msg;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;

/**
 * 重锤幸运草：三阶工具型技能草。
 *
 * <p><b>左键攻击</b>（和原版重锤一致），猛击判定沿用原版的
 * {@code fallDistance > 1.5 且非鞘翅飞行}——不是去数脚下有多少格空气。
 * 统一 500 耐久，命中消耗 1 点；耐久耗尽不消失，进入钝化地面模式。
 * 潜行 + 副手持重锤右键可用一把重锤恢复 50% 耐久。</p>
 */
public class MaceCloverItem extends Item {
	public enum Tier {
		T1(12, 20, 3),
		T2(60, 80, 10),
		T3(300, 500, 30);

		final int minDamage;
		final int randomRange;
		final int heightScale;

		Tier(int minDamage, int randomRange, int heightScale) {
			this.minDamage = minDamage;
			this.randomRange = randomRange;
			this.heightScale = heightScale;
		}
	}

	private static final int GROUND_DAMAGE = 6;
	private static final int MAX_DURABILITY = 500;
	private static final int REPAIR_PERCENT = 50;
	private static final double ATTACK_RADIUS = 3.5;
	/** 与原版 MaceItem.SMASH_ATTACK_FALL_THRESHOLD 一致 */
	private static final float SMASH_FALL_THRESHOLD = 1.5f;

	private final Tier tier;

	public MaceCloverItem(Properties properties, Tier tier) {
		super(properties.stacksTo(1).durability(MAX_DURABILITY));
		this.tier = tier;
	}

	/** 是否处于原版意义上的「猛击状态」：真实下落超过 1.5 格且没在鞘翅飞行。 */
	public static boolean canSmash(Player player) {
		return player.fallDistance > SMASH_FALL_THRESHOLD && !player.isFallFlying();
	}

	/**
	 * 由 {@code AttackEntityCallback} 在玩家左键打到实体时调用。
	 * 自己走全部伤害/耐久/特效逻辑，并取消原版攻击（由回调返回 SUCCESS）。
	 */
	public void onLeftClickAttack(ServerLevel level, ServerPlayer player, ItemStack stack) {
		boolean blunted = stack.getDamageValue() >= stack.getMaxDamage();
		boolean smash = !blunted && canSmash(player);
		int fall = smash ? Math.max(0, (int) Math.floor(player.fallDistance)) : 0;
		float damage = blunted ? GROUND_DAMAGE : rollDamage(fall);

		DamageSource source = level.damageSources().mace(player);
		Vec3 look = player.getLookAngle();
		AABB box = player.getBoundingBox().inflate(ATTACK_RADIUS);
		boolean hit = false;

		List<Entity> entities = level.getEntities(player, box,
				e -> e instanceof LivingEntity && e != player);
		for (Entity e : entities) {
			Vec3 to = e.getBoundingBox().getCenter().subtract(player.getEyePosition());
			if (to.dot(look) < 0.0) continue;
			LivingEntity living = (LivingEntity) e;
			if (living.hurtServer(level, source, damage)) {
				hit = true;
				Vec3 away = e.position().subtract(player.position()).normalize();
				living.push(away.x * 0.9, 0.35, away.z * 0.9);
				level.sendParticles(ParticleTypes.CRIT,
						e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(),
						12, 0.35, 0.35, 0.35, 0.05);
			}
		}

		level.playSound(null, player.blockPosition(),
				blunted ? SoundEvents.MACE_SMASH_GROUND
						: (smash ? SoundEvents.MACE_SMASH_GROUND_HEAVY : SoundEvents.MACE_SMASH_AIR),
				SoundSource.PLAYERS, 1.4f, 1.0f);
		level.sendParticles(ParticleTypes.CLOUD,
				player.getX(), player.getY() + 0.2, player.getZ(),
				18, 0.45, 0.15, 0.45, 0.08);

		// 模仿原版重锤：猛击后清空下落动量并重置 fallDistance
		if (smash) {
			Vec3 v = player.getDeltaMovement();
			player.setDeltaMovement(v.x, 0.01, v.z);
			player.resetFallDistance();
			player.setSpawnExtraParticlesOnFall(true);
		}
		// 每次命中消耗 1 点耐久（挥空不扣）
		if (hit) {
			stack.setDamageValue(Math.min(stack.getMaxDamage(), stack.getDamageValue() + 1));
		}

		String modeKey = blunted || !smash
				? "msg.magicclover.mace_clover.mode.ground"
				: "msg.magicclover.mace_clover.mode.air";
		Msg.send(player, Component.translatable(hit
						? "msg.magicclover.mace_clover.hit"
						: "msg.magicclover.mace_clover.swing",
				(int) Math.round(damage), fall, Component.translatable(modeKey)));
	}

	/** 右键现在只保留「潜行 + 副手重锤」修补，不再攻击。 */
	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		if (player.isShiftKeyDown() && hand == InteractionHand.MAIN_HAND
				&& player.getOffhandItem().getItem() == Items.MACE) {
			return repair(level, player, stack);
		}
		return InteractionResult.PASS;
	}

	private InteractionResult repair(Level level, Player player, ItemStack stack) {
		if (level.isClientSide()) return InteractionResult.PASS;
		if (!stack.isDamaged()) {
			Msg.send(player, Component.translatable("msg.magicclover.mace_clover.repair.full"));
			return InteractionResult.SUCCESS;
		}
		int restore = Math.max(1, stack.getMaxDamage() * REPAIR_PERCENT / 100);
		stack.setDamageValue(Math.max(0, stack.getDamageValue() - restore));
		player.getOffhandItem().consume(1, player);
		level.playSound(null, player.blockPosition(), SoundEvents.ANVIL_USE,
				SoundSource.PLAYERS, 1.0f, 1.0f);
		Msg.send(player, Component.translatable("msg.magicclover.mace_clover.repair", restore));
		return InteractionResult.SUCCESS;
	}

	private float rollDamage(int fall) {
		int randomPart = (int) (Math.random() * (tier.randomRange + 1));
		return tier.minDamage + randomPart + (float) fall * tier.heightScale;
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context,
								TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
		super.appendHoverText(stack, context, display, tooltip, flag);
		tooltip.accept(Component.translatable("tooltip.magicclover.mace_clover.tier",
				tier.minDamage, tier.minDamage + tier.randomRange, tier.heightScale));
		tooltip.accept(Component.translatable("tooltip.magicclover.mace_clover.ground", GROUND_DAMAGE));
		tooltip.accept(Component.translatable("tooltip.magicclover.mace_clover.repair"));
		if (stack.getDamageValue() >= stack.getMaxDamage()) {
			tooltip.accept(Component.translatable("tooltip.magicclover.mace_clover.blunted"));
		}
	}
}
