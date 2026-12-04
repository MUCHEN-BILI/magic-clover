package com.muchen.magicclover.items;

import com.muchen.magicclover.util.Msg;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Consumer;

/**
 * 重锤幸运草：三阶工具型技能草。
 *
 * <p>统一 500 耐久，每次攻击消耗 1 点；耐久耗尽后不消失，而是进入钝化地面模式。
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

	private final Tier tier;

	public MaceCloverItem(Properties properties, Tier tier) {
		super(properties.stacksTo(1).durability(MAX_DURABILITY));
		this.tier = tier;
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);

		// 潜行 + 副手重锤 = 修补
		if (player.isShiftKeyDown() && hand == InteractionHand.MAIN_HAND
				&& player.getOffhandItem().getItem() == Items.MACE) {
			return repair(level, player, stack);
		}

		if (level.isClientSide()) return InteractionResult.PASS;
		ServerLevel serverLevel = (ServerLevel) level;

		boolean blunted = stack.getDamageValue() >= stack.getMaxDamage();
		int height = blunted ? 0 : heightAboveGround(level, player);
		float damage = blunted ? GROUND_DAMAGE : rollDamage(height);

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
			if (living.hurtServer(serverLevel, source, damage)) {
				hit = true;
				Vec3 away = e.position().subtract(player.position()).normalize();
				living.push(away.x * 0.9, 0.35, away.z * 0.9);
				serverLevel.sendParticles(ParticleTypes.CRIT,
						e.getX(), e.getY() + e.getBbHeight() * 0.5, e.getZ(),
						12, 0.35, 0.35, 0.35, 0.05);
			}
		}

		level.playSound(null, player.blockPosition(),
				blunted ? SoundEvents.MACE_SMASH_GROUND
						: (damage >= 200 ? SoundEvents.MACE_SMASH_GROUND_HEAVY : SoundEvents.MACE_SMASH_AIR),
				SoundSource.PLAYERS, 1.4f, 1.0f);
		serverLevel.sendParticles(ParticleTypes.CLOUD,
				player.getX(), player.getY() + 0.2, player.getZ(),
				18, 0.45, 0.15, 0.45, 0.08);

		// 空中攻击模仿重锤的短时滞空与下落高度重置
		if (!blunted) {
			player.setDeltaMovement(player.getDeltaMovement().x, 0.01, player.getDeltaMovement().z);
			player.fallDistance = 0.0f;
			if (player instanceof ServerPlayer serverPlayer) {
				serverPlayer.setSpawnExtraParticlesOnFall(true);
			}
			stack.setDamageValue(Math.min(stack.getMaxDamage(), stack.getDamageValue() + 1));
		}

		Msg.send(player, Component.translatable(hit
						? "msg.magicclover.mace_clover.hit"
						: "msg.magicclover.mace_clover.swing",
				(int) Math.round(damage), height, blunted
						? Component.translatable("msg.magicclover.mace_clover.mode.ground")
						: Component.translatable("msg.magicclover.mace_clover.mode.air")));
		return InteractionResult.SUCCESS;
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

	private float rollDamage(int height) {
		int randomPart = (int) (Math.random() * (tier.randomRange + 1));
		return tier.minDamage + randomPart + (float) height * tier.heightScale;
	}

	/** 离地高度：脚下第一个实体方块到脚底的垂直距离，不是世界 Y 坐标。 */
	private static int heightAboveGround(Level level, Player player) {
		BlockPos pos = player.blockPosition();
		int feetY = pos.getY();
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos(pos.getX(), feetY, pos.getZ());
		for (int i = 0; i < 128; i++) {
			BlockState state = level.getBlockState(cursor);
			if (!state.isAir() && state.getBlock() != Blocks.BARRIER) {
				return Math.max(0, feetY - cursor.getY() - 1);
			}
			cursor.move(0, -1, 0);
		}
		return 128;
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
