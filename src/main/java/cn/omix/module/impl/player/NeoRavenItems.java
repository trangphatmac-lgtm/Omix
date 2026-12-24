package cn.omix.module.impl.player;

import net.minecraft.block.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.AttributeModifiersComponent;
import net.minecraft.component.type.PotionContentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.attribute.EntityAttribute;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.*;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EmptyBlockView;

import java.util.Set;

/** Component-based equivalents of NeoRaven's ItemUtils, BlockUtils and InvItemUtil rules. */
final class NeoRavenItems {
    private NeoRavenItems() {}

    enum Gear {
        HELMET, CHESTPLATE, LEGGINGS, BOOTS, SWORD, PICKAXE, SHOVEL, AXE, BOW
    }

    private static final Set<RegistryEntry<StatusEffect>> KEPT_EFFECTS = Set.of(
            StatusEffects.SPEED, StatusEffects.HASTE, StatusEffects.STRENGTH, StatusEffects.INSTANT_HEALTH,
            StatusEffects.JUMP_BOOST, StatusEffects.REGENERATION, StatusEffects.RESISTANCE,
            StatusEffects.FIRE_RESISTANCE, StatusEffects.INVISIBILITY, StatusEffects.HEALTH_BOOST,
            StatusEffects.ABSORPTION);

    static Gear gear(ItemStack stack) {
        if (stack.isEmpty()) return null;
        if (stack.isIn(ItemTags.SWORDS)) return Gear.SWORD;
        if (stack.isIn(ItemTags.PICKAXES)) return Gear.PICKAXE;
        if (stack.isIn(ItemTags.SHOVELS)) return Gear.SHOVEL;
        if (stack.isIn(ItemTags.AXES)) return Gear.AXE;
        if (stack.getItem() instanceof BowItem) return Gear.BOW;
        if (stack.isIn(ItemTags.HEAD_ARMOR)) return Gear.HELMET;
        if (stack.isIn(ItemTags.CHEST_ARMOR)) return Gear.CHESTPLATE;
        if (stack.isIn(ItemTags.LEG_ARMOR)) return Gear.LEGGINGS;
        if (stack.isIn(ItemTags.FOOT_ARMOR)) return Gear.BOOTS;
        return null;
    }

    private static int level(ItemStack stack, RegistryKey<Enchantment> key) {
        var enchantments = stack.getEnchantments();
        for (var enchantment : enchantments.getEnchantments()) {
            if (enchantment.matchesKey(key)) return enchantments.getLevel(enchantment);
        }
        return 0;
    }

    private static double attribute(ItemStack stack, RegistryEntry<EntityAttribute> key) {
        var attributes = stack.getOrDefault(DataComponentTypes.ATTRIBUTE_MODIFIERS, AttributeModifiersComponent.DEFAULT);
        for (var entry : attributes.modifiers()) {
            if (entry.attribute().equals(key)) return entry.modifier().value();
        }
        return 0;
    }

    private static double swordDamage(ItemStack stack) {
        return attribute(stack, EntityAttributes.ATTACK_DAMAGE) + 1.25 * level(stack, Enchantments.SHARPNESS);
    }

    // ChestStealer compares raw mining speed against stone for all three tool families.
    static double chestValue(Gear gear, ItemStack stack) {
        return switch (gear) {
            case HELMET, CHESTPLATE, LEGGINGS, BOOTS -> {
                // 1.8 generic-damage protection modifier, capped before the averaging step.
                int level = level(stack, Enchantments.PROTECTION);
                int modifier = level == 0 ? 0 : Math.min(25, (6 + level * level) / 4);
                yield attribute(stack, EntityAttributes.ARMOR) + (3 * modifier + (modifier & 1)) / 4.0;
            }
            case SWORD -> {
                int fire = level(stack, Enchantments.FIRE_ASPECT);
                yield swordDamage(stack) + (fire > 0 ? fire * 4 - 1 : 0);
            }
            case BOW -> level(stack, Enchantments.POWER) + level(stack, Enchantments.PUNCH)
                    + level(stack, Enchantments.FLAME);
            case PICKAXE, SHOVEL, AXE -> stack.isDamageable() && stack.getMaxDamage() - stack.getDamage() < stack.getMaxDamage() * .3
                    ? 0 : stack.getMiningSpeedMultiplier(Blocks.STONE.getDefaultState());
        };
    }

    static double inventoryValue(Gear gear, ItemStack stack) {
        return switch (gear) {
            case HELMET, CHESTPLATE, LEGGINGS, BOOTS -> attribute(stack, EntityAttributes.ARMOR)
                    + .8 * level(stack, Enchantments.PROTECTION) + .05 * level(stack, Enchantments.FEATHER_FALLING)
                    + .01 * level(stack, Enchantments.PROJECTILE_PROTECTION);
            case SWORD -> swordDamage(stack) + level(stack, Enchantments.FIRE_ASPECT);
            case BOW -> {
                int power = level(stack, Enchantments.POWER);
                yield 2 + (power > 0 ? (power + 1) * .25 : 0)
                        + .25 * level(stack, Enchantments.FLAME) + .05 * level(stack, Enchantments.INFINITY);
            }
            case PICKAXE, SHOVEL, AXE -> {
                var tool = stack.get(DataComponentTypes.TOOL);
                if (tool == null) yield 1;
                float speed = tool.defaultMiningSpeed();
                for (var rule : tool.rules()) speed = Math.max(speed, rule.speed().orElse(0f));
                int efficiency = level(stack, Enchantments.EFFICIENCY);
                yield speed > 1 && efficiency > 0 ? speed + efficiency * efficiency + 1 : speed;
            }
        };
    }

    static boolean tooDamaged(ItemStack stack) {
        return stack.isDamaged() && stack.getMaxDamage() - stack.getDamage() < 30;
    }

    static boolean goldenApple(ItemStack stack) {
        return stack.isOf(Items.GOLDEN_APPLE) || stack.isOf(Items.ENCHANTED_GOLDEN_APPLE);
    }

    static boolean projectile(ItemStack stack) {
        return stack.getItem() instanceof EggItem || stack.isOf(Items.SNOWBALL);
    }

    static boolean special(ItemStack stack) {
        if (stack.getItem() instanceof PotionItem) {
            var potion = stack.getOrDefault(DataComponentTypes.POTION_CONTENTS, PotionContentsComponent.DEFAULT);
            for (var effect : potion.getEffects()) {
                if (KEPT_EFFECTS.contains(effect.getEffectType())) return true;
            }
            return false;
        }
        return stack.isOf(Items.ENDER_PEARL) || stack.isOf(Items.NETHER_STAR)
                || stack.getItem() instanceof SpawnEggItem
                || stack.contains(DataComponentTypes.FOOD) && !stack.isOf(Items.SPIDER_EYE);
    }

    static boolean placeable(Block block) {
        return block == Blocks.GLASS || block.getDefaultState().isFullCube(EmptyBlockView.INSTANCE, BlockPos.ORIGIN)
                && block != Blocks.GRAVEL && block != Blocks.SAND && block != Blocks.RED_SAND
                && block != Blocks.SOUL_SAND && block != Blocks.TNT && block != Blocks.CRAFTING_TABLE
                && block != Blocks.FURNACE && block != Blocks.DISPENSER && block != Blocks.DROPPER
                && block != Blocks.NOTE_BLOCK && block != Blocks.COMMAND_BLOCK;
    }

    // InvManager2 has a different building-block exclusion list from ChestStealer.
    static boolean buildingBlock(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem item)) return false;
        Block block = item.getBlock();
        if (block instanceof BlockEntityProvider || block instanceof CraftingTableBlock || block instanceof AnvilBlock
                || block instanceof BedBlock || block instanceof LeverBlock || block instanceof JukeboxBlock
                || block instanceof DoorBlock && block != Blocks.IRON_DOOR || block instanceof TrapdoorBlock
                || block instanceof FenceGateBlock || block instanceof FenceBlock || block instanceof ButtonBlock) return false;
        return !(block instanceof StairsBlock || block instanceof SlabBlock || block instanceof EndPortalFrameBlock
                || block instanceof EndPortalBlock || block instanceof VineBlock || block instanceof PumpkinBlock
                || block instanceof CarvedPumpkinBlock || block instanceof CactusBlock || block instanceof PlantBlock
                || block instanceof FallingBlock || block instanceof CobwebBlock || block instanceof PaneBlock
                || block instanceof CarpetBlock || block instanceof SnowBlock || block instanceof WallBlock
                || block instanceof LadderBlock || block instanceof AbstractTorchBlock || block instanceof RedstoneWireBlock
                || block instanceof AbstractRedstoneGateBlock || block instanceof AbstractPressurePlateBlock
                || block instanceof TripwireBlock || block instanceof TripwireHookBlock || block instanceof AbstractRailBlock
                || block instanceof SlimeBlock || block instanceof TntBlock);
    }
}
