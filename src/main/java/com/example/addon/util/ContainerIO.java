package com.example.addon.util;

import com.example.addon.data.ItemEntry;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.SlotUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

public class ContainerIO {
    public static AbstractContainerMenu menu() {
        return MeteorClient.mc.player.containerMenu;
    }

    public static boolean isPlayerMenu() {
        return menu() instanceof InventoryMenu;
    }

    public static boolean isChest() {
        return menu() instanceof ChestMenu;
    }

    public static boolean isShulker() {
        return menu() instanceof ShulkerBoxMenu;
    }

    public static boolean isFurnace() {
        return menu() instanceof FurnaceMenu;
    }

    public static boolean isAnyContainer() {
        var m = menu();
        return !(m instanceof InventoryMenu);
    }

    public static void close() {
        MeteorClient.mc.player.closeContainer();
    }

    public static InteractionResult interact(BlockPos pos) {
        var mc = MeteorClient.mc;
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
        return mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
    }

    public static void click(int id) {
        InvUtils.click().slotId(id);
    }

    public static void move(int fromId, int toId) {
        InvUtils.move().fromId(fromId).toId(toId);
    }

    public static void shiftClick(int id) {
        InvUtils.shiftClick().slotId(id);
    }

    public static int playerSlotId(int invIndex) {
        return SlotUtils.indexToId(invIndex);
    }

    public static class SlotRef {
        public final int id;
        public final ItemStack stack;

        public SlotRef(int id, ItemStack stack) {
            this.id = id;
            this.stack = stack;
        }
    }

    public static List<SlotRef> containerSlots(int count) {
        var m = menu();
        List<SlotRef> out = new ArrayList<>();
        for (int i = 0; i < count && i < m.slots.size(); i++) {
            var s = m.slots.get(i);
            if (s.hasItem()) out.add(new SlotRef(s.index, s.getItem()));
        }
        return out;
    }

    public static List<SlotRef> chestSlots() {
        return containerSlots(27);
    }

    public static List<SlotRef> furnaceSlots() {
        return containerSlots(3);
    }

    public static int emptyPlayerSlotId() {
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            if (inv.getItem(i).isEmpty()) {
                int id = SlotUtils.indexToId(i);
                if (id >= 0) return id;
            }
        }
        return -1;
    }

    public static int playerInvCount(ItemStack match) {
        int total = 0;
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            var s = inv.getItem(i);
            if (!s.isEmpty() && s.is(match.getItem())) total += s.getCount();
        }
        return total;
    }

    public static boolean hasPlayerItem(ItemStack match) {
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            var s = inv.getItem(i);
            if (!s.isEmpty() && s.is(match.getItem())) return true;
        }
        return false;
    }
}
