package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.data.Highlight;
import com.example.addon.data.SkyrapistData;
import com.example.addon.util.ContainerIO;
import com.example.addon.util.Discord;
import com.example.addon.util.Items;
import com.example.addon.util.Navigator;
import com.google.gson.JsonObject;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.IntSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

public class AutoSmelter extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgCraft = settings.createGroup("Craft");

    private final Setting<Integer> startChest = sgGeneral.add(new IntSetting.Builder()
        .name("start-chest")
        .description("Highlight number of the chest with raw items.")
        .defaultValue(1)
        .range(1, 1000)
        .build());

    private final Setting<Integer> furnace = sgGeneral.add(new IntSetting.Builder()
        .name("furnace")
        .description("Highlight number of the furnace.")
        .defaultValue(2)
        .range(1, 1000)
        .build());

    private final Setting<Integer> endChest = sgGeneral.add(new IntSetting.Builder()
        .name("end-chest")
        .description("Highlight number of the chest for smelted items.")
        .defaultValue(3)
        .range(1, 1000)
        .build());

    private final Setting<String> item = sgGeneral.add(new StringSetting.Builder()
        .name("item")
        .description("Item id to smelt, e.g. minecraft:cobblestone.")
        .defaultValue("minecraft:cobblestone")
        .build());

    private final Setting<String> fuel = sgGeneral.add(new StringSetting.Builder()
        .name("fuel")
        .description("Fuel item id kept in the furnace. Empty = do not refuel.")
        .defaultValue("")
        .build());

    private final Setting<Boolean> craft = sgCraft.add(new BoolSetting.Builder()
        .name("craft")
        .description("Craft smelted items into something else before depositing (4 of input = 1 of output).")
        .defaultValue(false)
        .build());

    private final Setting<String> craftInput = sgCraft.add(new StringSetting.Builder()
        .name("craft-input")
        .description("Item id consumed by crafting, e.g. minecraft:stone.")
        .defaultValue("minecraft:stone")
        .build());

    private final Setting<String> craftOutput = sgCraft.add(new StringSetting.Builder()
        .name("craft-output")
        .description("Item id produced by crafting, e.g. minecraft:brick.")
        .defaultValue("minecraft:brick")
        .build());

    private static final int S_IDLE = 0;
    private static final int S_APPROACH_START = 1;
    private static final int S_ARRIVE_START = 2;
    private static final int S_OPEN_START = 3;
    private static final int S_OPEN_START_WAIT = 4;
    private static final int S_TAKE_START = 5;
    private static final int S_CLOSE_START = 6;
    private static final int S_APPROACH_FURNACE = 7;
    private static final int S_ARRIVE_FURNACE = 8;
    private static final int S_OPEN_FURNACE = 9;
    private static final int S_OPEN_FURNACE_WAIT = 10;
    private static final int S_REFUEL = 11;
    private static final int S_LOAD_INPUT = 12;
    private static final int S_WAIT_SMELT = 13;
    private static final int S_TAKE_OUTPUT = 14;
    private static final int S_CLOSE_FURNACE = 15;
    private static final int S_APPROACH_END = 16;
    private static final int S_ARRIVE_END = 17;
    private static final int S_OPEN_END = 18;
    private static final int S_OPEN_END_WAIT = 19;
    private static final int S_CRAFT_PREP = 20;
    private static final int S_CRAFT_GRID = 21;
    private static final int S_DEPOSIT_END = 22;
    private static final int S_CLOSE_END = 23;
    private static final int S_DONE = 24;

    private int state = S_IDLE;
    private boolean chestHasMore = false;
    private int tick;
    private Item itemType;
    private Item fuelType;
    private Item craftInputType;
    private Item craftOutputType;
    private int craftGridPos;
    private boolean didWork;
    private boolean continueSmelting;

    public AutoSmelter() {
        super(AddonTemplate.CATEGORY, "auto-smelter", "Takes items from a highlighted chest, smelts them in a highlighted furnace, and stores them in another highlighted chest.");
    }

    @Override
    public void onActivate() {
        state = S_IDLE;
        tick = 0;
        itemType = null;
        craftGridPos = 0;
    }

    @Override
    public void onDeactivate() {
        Navigator.stop();
        if (!ContainerIO.isPlayerMenu()) ContainerIO.close();
        state = S_IDLE;
    }

    @Override
    public String getInfoString() {
        return state == S_IDLE ? null : "smelting";
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (MeteorClient.mc.player == null || MeteorClient.mc.level == null) return;
        if (Navigator.isPathing()) return;
        tick++;

        switch (state) {
            case S_IDLE -> startCycle();
            case S_APPROACH_START -> {
                Highlight h = chestHighlight();
                if (h == null) { error("start chest highlight not set"); toggle(); return; }
                Navigator.pathTo(new BlockPos(h.x, h.y, h.z));
                state = S_ARRIVE_START;
            }
            case S_ARRIVE_START -> {
                Highlight h = chestHighlight();
                if (h == null || Navigator.arrived(new BlockPos(h.x, h.y, h.z))) state = S_OPEN_START;
                else Navigator.pathTo(new BlockPos(h.x, h.y, h.z));
            }
            case S_OPEN_START -> openStart();
            case S_OPEN_START_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_TAKE_START;
                else if (tick > 40) { error("start chest did not open"); toggle(); }
            }
            case S_TAKE_START -> takeStart();
            case S_CLOSE_START -> { ContainerIO.close(); state = S_APPROACH_FURNACE; tick = 0; }
            case S_APPROACH_FURNACE -> {
                Highlight h = furnaceHighlight();
                if (h == null) { error("furnace highlight not set"); toggle(); return; }
                Navigator.pathTo(new BlockPos(h.x, h.y, h.z));
                state = S_ARRIVE_FURNACE;
            }
            case S_ARRIVE_FURNACE -> {
                Highlight h = furnaceHighlight();
                if (h == null || Navigator.arrived(new BlockPos(h.x, h.y, h.z))) state = S_OPEN_FURNACE;
                else Navigator.pathTo(new BlockPos(h.x, h.y, h.z));
            }
            case S_OPEN_FURNACE -> openFurnace();
            case S_OPEN_FURNACE_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_REFUEL;
                else if (tick > 40) { error("furnace did not open"); toggle(); }
            }
            case S_REFUEL -> refuel();
            case S_LOAD_INPUT -> loadInput();
            case S_WAIT_SMELT -> waitSmelt();
            case S_TAKE_OUTPUT -> takeOutput();
            case S_CLOSE_FURNACE -> { ContainerIO.close(); state = chestHasMore ? S_OPEN_START : S_APPROACH_END; tick = 0; }
            case S_APPROACH_END -> {
                Highlight h = endChestHighlight();
                if (h == null) { error("end chest highlight not set"); toggle(); return; }
                Navigator.pathTo(new BlockPos(h.x, h.y, h.z));
                state = S_ARRIVE_END;
            }
            case S_ARRIVE_END -> {
                Highlight h = endChestHighlight();
                if (h == null || Navigator.arrived(new BlockPos(h.x, h.y, h.z))) state = S_OPEN_END;
                else Navigator.pathTo(new BlockPos(h.x, h.y, h.z));
            }
            case S_OPEN_END -> openEnd();
            case S_OPEN_END_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = craft.get() ? S_CRAFT_PREP : S_DEPOSIT_END;
                else if (tick > 40) { error("end chest did not open"); toggle(); }
            }
            case S_CRAFT_PREP -> craftPrep();
            case S_CRAFT_GRID -> craftGrid();
            case S_DEPOSIT_END -> depositEnd();
            case S_CLOSE_END -> { ContainerIO.close(); state = S_DONE; tick = 0; }
            case S_DONE -> { info("Smelting cycle finished."); toggle(); }
        }
    }

    private void startCycle() {
        String id = item.get();
        itemType = Items.byId(id);
        if (itemType == null) { error("unknown item: " + item.get()); toggle(); return; }
        fuelType = Items.byId(fuel.get());
        craftInputType = Items.byId(craftInput.get());
        craftOutputType = Items.byId(craftOutput.get());
        didWork = false;
        state = S_APPROACH_START;
    }

    private Highlight chestHighlight() {
        return SkyrapistData.INSTANCE.highlightByNumber(startChest.get());
    }

    private Highlight furnaceHighlight() {
        return SkyrapistData.INSTANCE.highlightByNumber(furnace.get());
    }

    private Highlight endChestHighlight() {
        return SkyrapistData.INSTANCE.highlightByNumber(endChest.get());
    }

    private void openStart() {
        Navigator.face(new BlockPos(chestHighlight().x, chestHighlight().y, chestHighlight().z));
        if (Navigator.facing(new BlockPos(chestHighlight().x, chestHighlight().y, chestHighlight().z), 5.0f)) {
            ContainerIO.interact(new BlockPos(chestHighlight().x, chestHighlight().y, chestHighlight().z));
            state = S_OPEN_START_WAIT;
            tick = 0;
        }
    }

    private void takeStart() {
        if (itemType == null) { state = S_CLOSE_START; return; }
        boolean progressed = false;
        for (var ref : ContainerIO.chestSlots()) {
            if (ref.stack.is(itemType)) {
                ContainerIO.shiftClick(ref.id);
                progressed = true;
                break;
            }
        }
        if (!progressed) {
            state = S_CLOSE_START;
        } else {
            didWork = true;
            if (ContainerIO.emptyPlayerSlotId() < 0) state = S_CLOSE_START;
        }
    }

    private void openFurnace() {
        Highlight h = furnaceHighlight();
        Navigator.face(new BlockPos(h.x, h.y, h.z));
        if (Navigator.facing(new BlockPos(h.x, h.y, h.z), 5.0f)) {
            ContainerIO.interact(new BlockPos(h.x, h.y, h.z));
            state = S_OPEN_FURNACE_WAIT;
            tick = 0;
        }
    }

    private void refuel() {
        if (fuelType == null || fuel.get().isEmpty()) { state = S_LOAD_INPUT; return; }
        var slots = ContainerIO.furnaceSlots();
        boolean hasFuel = false;
        for (var ref : slots) {
            if (ref.id == 1 && ref.stack.is(fuelType)) hasFuel = true;
        }
        if (hasFuel) { state = S_LOAD_INPUT; return; }
        int inv = findInvSlot(fuelType);
        if (inv < 0) { warning("no fuel in inventory"); state = S_LOAD_INPUT; return; }
        ContainerIO.move(ContainerIO.playerSlotId(inv), 1);
        state = S_LOAD_INPUT;
    }

    private void loadInput() {
        if (itemType == null) { state = S_WAIT_SMELT; return; }
        var slots = ContainerIO.furnaceSlots();
        int inputCount = 0;
        for (var ref : slots) if (ref.id == 0) inputCount = ref.stack.getCount();
        if (inputCount >= 64) { state = S_WAIT_SMELT; return; }
        int inv = findInvSlot(itemType);
        if (inv < 0) { state = S_WAIT_SMELT; return; }
        ContainerIO.move(ContainerIO.playerSlotId(inv), 0);
    }

    private void waitSmelt() {
        var slots = ContainerIO.furnaceSlots();
        int inputCount = 0, outputCount = 0;
        for (var ref : slots) {
            if (ref.id == 0) inputCount = ref.stack.getCount();
            if (ref.id == 2) outputCount = ref.stack.getCount();
        }
        if (outputCount > 0) { state = S_TAKE_OUTPUT; return; }
        if (inputCount == 0) { state = S_CLOSE_FURNACE; return; }
        if (fuelType != null && !fuel.get().isEmpty()) {
            boolean fuelPresent = false;
            for (var ref : slots) if (ref.id == 1 && ref.stack.is(fuelType)) fuelPresent = true;
            if (!fuelPresent) { state = S_REFUEL; return; }
        }
    }

    private void takeOutput() {
        ContainerIO.move(2, ContainerIO.emptyPlayerSlotId());
        state = S_WAIT_SMELT;
    }

    private void openEnd() {
        Highlight h = endChestHighlight();
        Navigator.face(new BlockPos(h.x, h.y, h.z));
        if (Navigator.facing(new BlockPos(h.x, h.y, h.z), 5.0f)) {
            ContainerIO.interact(new BlockPos(h.x, h.y, h.z));
            state = S_OPEN_END_WAIT;
            tick = 0;
        }
    }

    private void craftPrep() {
        if (!craft.get() || craftInputType == null) { state = S_DEPOSIT_END; return; }
        int count = 0;
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(craftInputType)) count += s.getCount();
        }
        if (count < 4) { state = S_DEPOSIT_END; return; }
        craftGridPos = 0;
        state = S_CRAFT_GRID;
    }

    private void craftGrid() {
        var menu = ContainerIO.menu();
        if (menu.getCarried().isEmpty()) {
            if (craftGridPos < 4) {
                int inv = findInvSlot(craftInputType);
                if (inv < 0) { state = S_DEPOSIT_END; return; }
                ContainerIO.click(ContainerIO.playerSlotId(inv));
            } else {
                ContainerIO.click(4);
            }
        } else {
            if (craftGridPos < 4) {
                ContainerIO.click(craftGridPos);
                craftGridPos++;
            } else {
                int empty = findEmptyInvSlot();
                if (empty < 0) { warning("inventory full while crafting"); state = S_DEPOSIT_END; return; }
                ContainerIO.click(ContainerIO.playerSlotId(empty));
                craftGridPos = 0;
                state = S_CRAFT_PREP;
            }
        }
    }

    private void depositEnd() {
        Item skip = fuelType;
        boolean progressed = false;
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && (skip == null || !s.is(skip))) {
                ContainerIO.shiftClick(ContainerIO.playerSlotId(i));
                progressed = true;
                break;
            }
        }
        if (!progressed) state = S_CLOSE_END;
    }

    private int findInvSlot(Item item) {
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(item)) return i;
        }
        return -1;
    }

    private int findEmptyInvSlot() {
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) if (inv.getItem(i).isEmpty()) return i;
        return -1;
    }
}
