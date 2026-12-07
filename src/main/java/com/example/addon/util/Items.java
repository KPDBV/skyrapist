package com.example.addon.util;

import com.example.addon.data.SkyrapistData;
import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public class Items {
    public static String id(ItemStack stack) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    public static Item byId(String id) {
        if (id == null) return null;
        String[] parts = id.split(":", 2);
        Identifier key = parts.length == 2 ? Identifier.fromNamespaceAndPath(parts[0], parts[1]) : Identifier.fromNamespaceAndPath("minecraft", id);
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(key).orElse(null);
    }

    public static String dimId() {
        return "minecraft:overworld";
    }

    public static boolean isShulker(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var item = stack.getItem();
        if (!(item instanceof net.minecraft.world.item.BlockItem blockItem)) return false;
        return blockItem.getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock;
    }

    public static boolean isChestBlock(net.minecraft.world.level.block.state.BlockState state) {
        var block = state.getBlock();
        return block instanceof net.minecraft.world.level.block.ChestBlock
            || block instanceof net.minecraft.world.level.block.TrappedChestBlock;
    }
}
