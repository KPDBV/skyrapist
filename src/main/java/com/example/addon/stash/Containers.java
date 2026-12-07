package com.example.addon.stash;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Small helpers for blocks that hold items, item ids and slot clicking. */
public final class Containers {
    private Containers() {
    }

    public record Click(int slot, int button, ContainerInput type) {
    }

    // ------------------------------------------------------------------
    // Blocks
    // ------------------------------------------------------------------

    public static String dim() {
        return mc.level.dimension().toString();
    }

    public static boolean isStorage(BlockState state) {
        Block block = state.getBlock();
        return block instanceof ChestBlock || block instanceof BarrelBlock || block instanceof ShulkerBoxBlock;
    }

    /** The other half of a double chest, or null. */
    public static BlockPos partner(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock
            && state.hasProperty(ChestBlock.TYPE)
            && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            return pos.relative(ChestBlock.getConnectedDirection(state));
        }
        return null;
    }

    /** Both halves of a double chest always give the same position, so one chest is never saved twice. */
    public static BlockPos canonical(Level level, BlockPos pos) {
        BlockPos other = partner(level, pos);
        if (other == null) return pos;

        boolean otherFirst = other.getX() < pos.getX() || (other.getX() == pos.getX() && other.getZ() < pos.getZ());
        return otherFirst ? other : pos;
    }

    public static List<BlockPos> parts(Level level, BlockPos pos) {
        List<BlockPos> list = new ArrayList<>(2);
        list.add(pos);
        BlockPos other = partner(level, pos);
        if (other != null) list.add(other);
        return list;
    }

    // ------------------------------------------------------------------
    // Items
    // ------------------------------------------------------------------

    public static String id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    public static String id(ItemStack stack) {
        return id(stack.getItem());
    }

    /** minecraft:oak_log -> oak_log */
    public static String path(String id) {
        int i = id.indexOf(':');
        return i < 0 ? id : id.substring(i + 1);
    }

    /** minecraft:oak_log -> oak log */
    public static String pretty(String id) {
        return path(id).replace('_', ' ');
    }

    public static String withNamespace(String id) {
        return id.contains(":") ? id : "minecraft:" + id;
    }

    public static boolean isShulker(ItemStack stack) {
        return stack.getItem() instanceof BlockItem blockItem && blockItem.getBlock() instanceof ShulkerBoxBlock;
    }

    /** What is inside a shulker box item, without opening it. */
    public static Map<String, Integer> shulkerContents(ItemStack stack) {
        Map<String, Integer> out = new LinkedHashMap<>();

        ItemContainerContents contents = stack.get(DataComponents.CONTAINER);
        if (contents == null) return out;

        for (var template : contents.nonEmptyItems()) {
            ItemStack inner = template.create();
            if (!inner.isEmpty()) out.merge(id(inner), inner.getCount(), Integer::sum);
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Player inventory
    // ------------------------------------------------------------------

    public static int count(String id) {
        int total = 0;
        Inventory inventory = mc.player.getInventory();

        for (int i = 0; i < 36; i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty() && id(stack).equals(id)) total += stack.getCount();
        }
        return total;
    }

    public static int countShulkers() {
        int total = 0;
        Inventory inventory = mc.player.getInventory();

        for (int i = 0; i < 36; i++) {
            if (isShulker(inventory.getItem(i))) total++;
        }
        return total;
    }

    public static int freeSlots() {
        int free = 0;
        Inventory inventory = mc.player.getInventory();

        for (int i = 0; i < 36; i++) {
            if (inventory.getItem(i).isEmpty()) free++;
        }
        return free;
    }

    // ------------------------------------------------------------------
    // Menus and clicks
    // ------------------------------------------------------------------

    public static boolean isOpen() {
        return mc.player != null && mc.player.containerMenu != mc.player.inventoryMenu;
    }

    public static AbstractContainerMenu menu() {
        return mc.player.containerMenu;
    }

    /** Number of slots that belong to the chest/furnace/table itself (before the player's own slots). */
    public static int containerSize(AbstractContainerMenu menu) {
        int n = 0;
        for (Slot slot : menu.slots) {
            if (slot.container instanceof Inventory) break;
            n++;
        }
        return n;
    }

    public static List<Slot> playerSlots(AbstractContainerMenu menu) {
        List<Slot> list = new ArrayList<>();
        for (Slot slot : menu.slots) {
            if (slot.container instanceof Inventory) list.add(slot);
        }
        return list;
    }

    public static void send(Click click) {
        AbstractContainerMenu menu = mc.player.containerMenu;
        mc.gameMode.handleContainerInput(menu.containerId, click.slot(), click.button(), click.type(), mc.player);
    }

    public static Click shift(int slot) {
        return new Click(slot, 0, ContainerInput.QUICK_MOVE);
    }

    public static Click pick(int slot) {
        return new Click(slot, 0, ContainerInput.PICKUP);
    }

    public static Click putOne(int slot) {
        return new Click(slot, 1, ContainerInput.PICKUP);
    }

    /**
     * Moves exactly n items from one slot to another:
     * pick the whole stack up, put n singles down, put the rest back.
     */
    public static List<Click> transfer(int from, int to, int n, int stackCount) {
        List<Click> clicks = new ArrayList<>();
        clicks.add(pick(from));

        if (n >= stackCount) {
            clicks.add(pick(to));
        } else {
            for (int i = 0; i < n; i++) clicks.add(putOne(to));
        }

        clicks.add(pick(from));
        return clicks;
    }

    /** First empty slot of the player's inventory in this menu, or -1. */
    public static int emptyPlayerSlot(AbstractContainerMenu menu) {
        for (Slot slot : playerSlots(menu)) {
            if (slot.getItem().isEmpty()) return slot.index;
        }
        return -1;
    }

    /** Takes n items out of a chest slot into the player's inventory. */
    public static List<Click> take(AbstractContainerMenu menu, Slot from, int n) {
        int count = from.getItem().getCount();
        if (n >= count) return List.of(shift(from.index));

        int dest = emptyPlayerSlot(menu);
        if (dest < 0) return List.of();

        return transfer(from.index, dest, n, count);
    }

    /** Shift-clicks every matching stack. playerSide = look in the player's inventory, otherwise in the chest. */
    public static List<Click> shiftAll(AbstractContainerMenu menu, Predicate<ItemStack> filter, boolean playerSide) {
        List<Click> clicks = new ArrayList<>();
        int size = containerSize(menu);

        for (Slot slot : menu.slots) {
            boolean isPlayer = slot.container instanceof Inventory;
            if (isPlayer != playerSide) continue;
            if (!playerSide && slot.index >= size) continue;

            ItemStack stack = slot.getItem();
            if (!stack.isEmpty() && filter.test(stack)) clicks.add(shift(slot.index));
        }
        return clicks;
    }
}
