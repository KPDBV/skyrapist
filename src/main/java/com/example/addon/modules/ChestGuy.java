package com.example.addon.modules;

import com.example.addon.AddonTemplate;
import com.example.addon.data.ChestScan;
import com.example.addon.data.Highlight;
import com.example.addon.data.ItemEntry;
import com.example.addon.data.Pos;
import com.example.addon.data.SkyrapistData;
import com.example.addon.util.ChatParser;
import com.example.addon.util.ContainerIO;
import com.example.addon.util.Discord;
import com.example.addon.util.Items;
import com.example.addon.util.Navigator;
import com.google.gson.JsonObject;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.game.ReceiveMessageEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.BoolSetting;
import meteordevelopment.meteorclient.settings.Setting;
import meteordevelopment.meteorclient.settings.SettingGroup;
import meteordevelopment.meteorclient.settings.StringSetting;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class ChestGuy extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgScan = settings.createGroup("Scan");
    private final SettingGroup sgDiscord = settings.createGroup("Discord");

    private final Setting<Boolean> deepScan = sgScan.add(new BoolSetting.Builder()
        .name("deep-scan-shulkers")
        .description("Open shulkers found in stash chests to record their contents.")
        .defaultValue(true)
        .build());

    private final Setting<Boolean> whitelistEnabled = sgGeneral.add(new BoolSetting.Builder()
        .name("whitelist-enabled")
        .description("Only accept item requests from whitelisted players.")
        .defaultValue(true)
        .build());

    private final Setting<String> whitelist = sgGeneral.add(new StringSetting.Builder()
        .name("whitelist")
        .description("Comma separated player names allowed to request items. Empty = allow everyone.")
        .defaultValue("")
        .build());

    private final Setting<Boolean> alertTamper = sgGeneral.add(new BoolSetting.Builder()
        .name("alert-tamper")
        .description("Send a discord alert when a stash chest receives a block event.")
        .defaultValue(true)
        .build());

    private final Setting<String> discordWebhook = sgDiscord.add(new StringSetting.Builder()
        .name("webhook-url")
        .description("Discord webhook url for alerts and delivery reports.")
        .defaultValue("")
        .build());

    private static final int S_IDLE = 0;
    private static final int S_SCAN_APPROACH = 1;
    private static final int S_SCAN_ARRIVE = 2;
    private static final int S_SCAN_OPEN = 3;
    private static final int S_SCAN_OPEN_WAIT = 4;
    private static final int S_SCAN_READ = 5;
    private static final int S_SCAN_SHULKER_TAKE = 6;
    private static final int S_SCAN_SHULKER_FIND = 7;
    private static final int S_SCAN_SHULKER_CLOSE = 8;
    private static final int S_SCAN_SHULKER_CLOSE_WAIT = 9;
    private static final int S_SCAN_SHULKER_GOTO = 10;
    private static final int S_SCAN_SHULKER_PLACE = 11;
    private static final int S_SCAN_SHULKER_PLACE_WAIT = 12;
    private static final int S_SCAN_SHULKER_OPEN = 13;
    private static final int S_SCAN_SHULKER_READ = 14;
    private static final int S_SCAN_SHULKER_CLOSE2 = 15;
    private static final int S_SCAN_SHULKER_BREAK = 16;
    private static final int S_SCAN_SHULKER_COLLECT = 17;
    private static final int S_SCAN_SHULKER_RETURN = 18;
    private static final int S_SCAN_SHULKER_PUTBACK_OPEN_WAIT = 19;
    private static final int S_SCAN_SHULKER_PUTBACK = 20;
    private static final int S_SCAN_SHULKER_PUTBACK_WAIT = 21;
    private static final int S_SCAN_SHULKER_CLOSE3 = 22;
    private static final int S_SCAN_SHULKER_DONE = 23;
    private static final int S_SCAN_CLOSE = 24;
    private static final int S_SCAN_CLOSE_WAIT = 25;
    private static final int S_SCAN_REOPEN = 26;
    private static final int S_SCAN_REOPEN_WAIT = 27;
    private static final int S_DELIVER_APPROACH = 40;
    private static final int S_DELIVER_ARRIVE = 41;
    private static final int S_DELIVER_OPEN = 42;
    private static final int S_DELIVER_OPEN_WAIT = 43;
    private static final int S_DELIVER_TAKE = 44;
    private static final int S_DELIVER_DROPOFF_GOTO = 45;
    private static final int S_DELIVER_DROPOFF_ARRIVE = 46;
    private static final int S_DELIVER_DROPOFF_OPEN = 47;
    private static final int S_DELIVER_DROPOFF_OPEN_WAIT = 48;
    private static final int S_DELIVER_DEPOSIT = 49;
    private static final int S_DELIVER_DROPOFF_CLOSE = 50;
    private static final int S_DELIVER_DROPOFF_CLOSE_WAIT = 51;
    private static final int S_DELIVER_DONE = 52;
    private static final int S_SHULKER_APPROACH = 70;
    private static final int S_SHULKER_OPEN = 71;
    private static final int S_SHULKER_OPEN_WAIT = 72;
    private static final int S_SHULKER_TAKE = 73;
    private static final int S_SHULKER_CLOSE = 74;
    private static final int S_SHULKER_CLOSE_WAIT = 75;
    private static final int S_SHULKER_GOTO = 76;
    private static final int S_SHULKER_PLACE = 77;
    private static final int S_SHULKER_PLACE_WAIT = 78;
    private static final int S_SHULKER_OPEN2 = 79;
    private static final int S_SHULKER_OPEN2_WAIT = 80;
    private static final int S_SHULKER_TAKE2 = 81;
    private static final int S_SHULKER_CLOSE2 = 82;
    private static final int S_SHULKER_CLOSE2_WAIT = 83;
    private static final int S_SHULKER_BREAK = 84;
    private static final int S_SHULKER_COLLECT = 85;
    private static final int S_SHULKER_RETURN = 86;
    private static final int S_SHULKER_PUTBACK_OPEN = 87;
    private static final int S_SHULKER_PUTBACK_OPEN_WAIT = 88;
    private static final int S_SHULKER_PUTBACK = 89;
    private static final int S_SHULKER_PUTBACK_WAIT = 90;
    private static final int S_SHULKER_CLOSE3 = 91;
    private static final int S_SHULKER_CLOSE3_WAIT = 92;
    private static final int S_SHULKER_DONE = 93;

    private int state = S_IDLE;
    private int tick;
    private int scanIdx;
    private ChestScan cur;
    private int curSlot;
    private int shulkerChestSlot;
    private int shulkerInvIdx;
    private int shulkerInvId;
    private BlockPos shulkerBlockPos;
    private String reqSender;
    private String reqItemId;
    private int reqNeed;
    private int reqGot;
    private int takeNeedLeft;
    private boolean wasDead;
    private String deathKiller;

    public ChestGuy() {
        super(AddonTemplate.CATEGORY, "chest-guy", "Scans highlighted stash chests and delivers items on request.");
    }

    @Override
    public void onActivate() {
        state = S_IDLE;
        scanIdx = 0;
        SkyrapistData.INSTANCE.load();
        if (MeteorClient.mc.player != null) wasDead = MeteorClient.mc.player.isDeadOrDying();
    }

    @Override
    public void onDeactivate() {
        Navigator.stop();
        if (!ContainerIO.isPlayerMenu()) ContainerIO.close();
        state = S_IDLE;
    }

    @Override
    public String getInfoString() {
        if (state == S_IDLE) return null;
        return state == S_DELIVER_APPROACH || state == S_DELIVER_ARRIVE ? "delivering" : "scanning";
    }

    public String webhook() {
        return discordWebhook.get();
    }

    public void setWebhook(String url) {
        discordWebhook.set(url == null ? "" : url.trim());
    }

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (MeteorClient.mc.player == null || MeteorClient.mc.level == null) return;
        if (Navigator.isPathing()) return;

        boolean dead = MeteorClient.mc.player.isDeadOrDying();
        if (dead && !wasDead) handleDeath();
        wasDead = dead;

        tick++;

        switch (state) {
            case S_IDLE -> {
                if (reqItemId != null) state = S_DELIVER_APPROACH;
                else if (scanIdx < SkyrapistData.INSTANCE.scans.size()) state = S_SCAN_APPROACH;
            }
            case S_SCAN_APPROACH -> scanApproach();
            case S_SCAN_ARRIVE -> {
                if (Navigator.arrived(cur.pos().toBlockPos())) state = S_SCAN_OPEN;
                else Navigator.pathTo(cur.pos().toBlockPos());
            }
            case S_SCAN_OPEN -> scanOpen();
            case S_SCAN_OPEN_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) { state = S_SCAN_READ; curSlot = 0; tick = 0; }
                else if (tick > 40) failScan("chest did not open");
            }
            case S_SCAN_READ -> scanRead();
            case S_SCAN_SHULKER_TAKE -> shulkerTake();
            case S_SCAN_SHULKER_FIND -> shulkerFind();
            case S_SCAN_SHULKER_CLOSE -> shulkerClose();
            case S_SCAN_SHULKER_CLOSE_WAIT -> {
                if (ContainerIO.isPlayerMenu()) gotoShulkerPlace();
                else if (tick > 40) failScan("chest did not close");
            }
            case S_SCAN_SHULKER_GOTO -> {
                if (Navigator.arrived(shulkerBlockPos)) state = S_SCAN_SHULKER_PLACE;
                else Navigator.pathToXZ(shulkerBlockPos.getX(), shulkerBlockPos.getZ());
            }
            case S_SCAN_SHULKER_PLACE -> shulkerPlace();
            case S_SCAN_SHULKER_PLACE_WAIT -> {
                if (MeteorClient.mc.level.getBlockState(shulkerBlockPos).getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock) state = S_SCAN_SHULKER_OPEN;
                else if (tick > 40) failScan("shulker was not placed");
            }
            case S_SCAN_SHULKER_OPEN -> shulkerOpen();
            case S_SCAN_SHULKER_READ -> shulkerRead();
            case S_SCAN_SHULKER_CLOSE2 -> shulkerClose2();
            case S_SCAN_SHULKER_BREAK -> shulkerBreak();
            case S_SCAN_SHULKER_COLLECT -> shulkerCollect();
            case S_SCAN_SHULKER_RETURN -> shulkerReturn();
            case S_SCAN_SHULKER_PUTBACK_OPEN_WAIT -> {
                if (tick == 0) ContainerIO.interact(cur.pos().toBlockPos());
                if (!ContainerIO.isPlayerMenu()) state = S_SCAN_READ;
                else if (tick > 40) failScan("chest did not open");
            }
            case S_SCAN_SHULKER_PUTBACK -> shulkerPutback();
            case S_SCAN_SHULKER_PUTBACK_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_SCAN_SHULKER_CLOSE3;
                else if (tick > 40) failScan("chest did not close");
            }
            case S_SCAN_SHULKER_CLOSE3 -> { ContainerIO.close(); state = S_SCAN_SHULKER_DONE; }
            case S_SCAN_SHULKER_DONE -> shulkerDone();
            case S_SCAN_CLOSE -> { ContainerIO.close(); state = S_SCAN_CLOSE_WAIT; }
            case S_SCAN_CLOSE_WAIT -> {
                if (ContainerIO.isPlayerMenu()) finishScan();
                else if (tick > 40) failScan("chest did not close");
            }
            case S_DELIVER_APPROACH -> deliverApproach();
            case S_DELIVER_ARRIVE -> {
                if (Navigator.arrived(cur.pos().toBlockPos())) state = S_DELIVER_OPEN;
                else Navigator.pathTo(cur.pos().toBlockPos());
            }
            case S_DELIVER_OPEN -> deliverOpen();
            case S_DELIVER_OPEN_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_DELIVER_TAKE;
                else if (tick > 40) failDeliver("chest did not open");
            }
            case S_DELIVER_TAKE -> deliverTake();
            case S_DELIVER_DROPOFF_GOTO -> deliverDropoffGoto();
            case S_DELIVER_DROPOFF_ARRIVE -> {
                if (Navigator.arrived(dropoffPos())) state = S_DELIVER_DROPOFF_OPEN;
                else Navigator.pathTo(dropoffPos());
            }
            case S_DELIVER_DROPOFF_OPEN -> deliverDropoffOpen();
            case S_DELIVER_DROPOFF_OPEN_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_DELIVER_DEPOSIT;
                else if (tick > 40) failDeliver("dropoff did not open");
            }
            case S_DELIVER_DEPOSIT -> deliverDeposit();
            case S_DELIVER_DROPOFF_CLOSE -> { ContainerIO.close(); state = S_DELIVER_DROPOFF_CLOSE_WAIT; }
            case S_DELIVER_DROPOFF_CLOSE_WAIT -> {
                if (ContainerIO.isPlayerMenu()) finishDeliver();
                else if (tick > 40) failDeliver("dropoff did not close");
            }
            case S_DELIVER_DONE -> finishDeliver();
            case S_SHULKER_APPROACH -> shulkerDeliverApproach();
            case S_SHULKER_OPEN -> shulkerDeliverOpen();
            case S_SHULKER_OPEN_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_SHULKER_TAKE;
                else if (tick > 40) failDeliver("chest did not open");
            }
            case S_SHULKER_TAKE -> shulkerDeliverTake();
            case S_SHULKER_CLOSE -> { ContainerIO.close(); state = S_SHULKER_CLOSE_WAIT; }
            case S_SHULKER_CLOSE_WAIT -> {
                if (ContainerIO.isPlayerMenu()) state = S_SHULKER_GOTO;
                else if (tick > 40) failDeliver("chest did not close");
            }
            case S_SHULKER_GOTO -> {
                if (Navigator.arrived(shulkerBlockPos)) state = S_SHULKER_PLACE;
                else Navigator.pathToXZ(shulkerBlockPos.getX(), shulkerBlockPos.getZ());
            }
            case S_SHULKER_PLACE -> shulkerDeliverPlace();
            case S_SHULKER_PLACE_WAIT -> {
                if (MeteorClient.mc.level.getBlockState(shulkerBlockPos).getBlock() instanceof net.minecraft.world.level.block.ShulkerBoxBlock) state = S_SHULKER_OPEN2;
                else if (tick > 40) failDeliver("shulker was not placed");
            }
            case S_SHULKER_OPEN2 -> shulkerDeliverOpen2();
            case S_SHULKER_OPEN2_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_SHULKER_TAKE2;
                else if (tick > 40) failDeliver("shulker did not open");
            }
            case S_SHULKER_TAKE2 -> shulkerDeliverTake2();
            case S_SHULKER_CLOSE2 -> { ContainerIO.close(); state = S_SHULKER_CLOSE2_WAIT; }
            case S_SHULKER_CLOSE2_WAIT -> {
                if (ContainerIO.isPlayerMenu()) state = S_SHULKER_BREAK;
                else if (tick > 40) failDeliver("shulker did not close");
            }
            case S_SHULKER_BREAK -> shulkerDeliverBreak();
            case S_SHULKER_COLLECT -> shulkerDeliverCollect();
            case S_SHULKER_RETURN -> shulkerDeliverReturn();
            case S_SHULKER_PUTBACK_OPEN -> shulkerDeliverPutbackOpen();
            case S_SHULKER_PUTBACK_OPEN_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_SHULKER_PUTBACK;
                else if (tick > 40) failDeliver("chest did not open");
            }
            case S_SHULKER_PUTBACK -> shulkerDeliverPutback();
            case S_SHULKER_PUTBACK_WAIT -> {
                if (!ContainerIO.isPlayerMenu()) state = S_SHULKER_CLOSE3;
                else if (tick > 40) failDeliver("chest did not close");
            }
            case S_SHULKER_CLOSE3 -> ContainerIO.close();
            case S_SHULKER_CLOSE3_WAIT -> state = S_SHULKER_DONE;
            case S_SHULKER_DONE -> shulkerDeliverDone();
        }
    }

    private void scanApproach() {
        cur = SkyrapistData.INSTANCE.scans.get(scanIdx);
        if (cur.scanned) { scanIdx++; return; }
        Navigator.pathTo(cur.pos().toBlockPos());
        state = S_SCAN_ARRIVE;
    }

    private void scanOpen() {
        Navigator.face(cur.pos().toBlockPos());
        if (Navigator.facing(cur.pos().toBlockPos(), 5.0f)) {
            ContainerIO.interact(cur.pos().toBlockPos());
            state = S_SCAN_OPEN_WAIT;
            tick = 0;
        }
    }

    private void scanRead() {
        if (!ContainerIO.isChest() && !ContainerIO.isShulker()) { state = S_SCAN_CLOSE; return; }
        var slots = ContainerIO.chestSlots();
        if (curSlot < slots.size()) {
            var ref = slots.get(curSlot);
            if (deepScan.get() && Items.isShulker(ref.stack)) {
                shulkerChestSlot = ref.id;
                curSlot++;
                state = S_SCAN_SHULKER_TAKE;
            } else {
                ItemEntry entry = findEntry(cur.items, ref.stack);
                if (entry == null) cur.items.add(new ItemEntry(Items.id(ref.stack), ref.stack.getCount()));
                else entry.count += ref.stack.getCount();
                cur.updatedAt = System.currentTimeMillis();
                curSlot++;
                if (curSlot >= slots.size()) finishScan();
            }
        } else {
            finishScan();
        }
    }

    private ItemEntry findEntry(List<ItemEntry> list, ItemStack stack) {
        String id = Items.id(stack);
        for (ItemEntry e : list) if (e.id.equals(id)) return e;
        return null;
    }

    private void shulkerTake() {
        int id = ContainerIO.emptyPlayerSlotId();
        if (id < 0) { failScan("inventory full"); return; }
        ContainerIO.move(shulkerChestSlot, id);
        state = S_SCAN_SHULKER_FIND;
        tick = 0;
    }

    private void shulkerFind() {
        shulkerInvIdx = findPlayerShulkerIdx();
        if (shulkerInvIdx >= 0) { shulkerInvId = ContainerIO.playerSlotId(shulkerInvIdx); state = S_SCAN_SHULKER_CLOSE; }
        else if (tick > 10) failScan("shulker was not taken");
    }

    private int findPlayerShulkerIdx() {
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && Items.isShulker(s)) return i;
        }
        return -1;
    }

    private void shulkerClose() {
        ContainerIO.close();
        state = S_SCAN_SHULKER_CLOSE_WAIT;
        tick = 0;
    }

    private void shulkerClose2() {
        ContainerIO.close();
        state = S_SCAN_SHULKER_CLOSE3;
        tick = 0;
    }

    private void gotoShulkerPlace() {
        shulkerBlockPos = placeSpot(cur.pos().toBlockPos());
        if (shulkerBlockPos == null) { failScan("no place spot for shulker"); return; }
        swapShulkerToHand();
        Navigator.pathToXZ(shulkerBlockPos.getX(), shulkerBlockPos.getZ());
        state = S_SCAN_SHULKER_GOTO;
    }

    private void shulkerPlace() {
        Navigator.face(shulkerBlockPos);
        if (Navigator.facing(shulkerBlockPos, 5.0f)) {
            ContainerIO.interact(shulkerBlockPos);
            state = S_SCAN_SHULKER_PLACE_WAIT;
            tick = 0;
        }
    }

    private void shulkerOpen() {
        Navigator.face(shulkerBlockPos);
        if (Navigator.facing(shulkerBlockPos, 5.0f)) {
            ContainerIO.interact(shulkerBlockPos);
            state = S_SCAN_SHULKER_READ;
            tick = 0;
        }
    }

    private void shulkerRead() {
        List<ItemEntry> contents = new ArrayList<>();
        for (var ref : ContainerIO.containerSlots(27)) contents.add(new ItemEntry(Items.id(ref.stack), ref.stack.getCount()));
        cur.shulkers.put(String.valueOf(shulkerChestSlot), contents);
        cur.scanned = true;
        cur.updatedAt = System.currentTimeMillis();
        state = S_SCAN_SHULKER_CLOSE2;
    }

    private void shulkerBreak() {
        BlockUtils.breakBlock(shulkerBlockPos, true);
        if (MeteorClient.mc.level.getBlockState(shulkerBlockPos).isAir()) state = S_SCAN_SHULKER_COLLECT;
    }

    private void shulkerCollect() {
        Navigator.pathToXZ(shulkerBlockPos.getX(), shulkerBlockPos.getZ());
        if (Navigator.arrived(shulkerBlockPos)) {
            if (findPlayerShulkerIdx() >= 0 || tick > 40) state = S_SCAN_SHULKER_RETURN;
        }
    }

    private void shulkerReturn() {
        Navigator.pathTo(cur.pos().toBlockPos());
        if (Navigator.arrived(cur.pos().toBlockPos())) state = S_SCAN_SHULKER_PUTBACK_OPEN_WAIT;
    }

    private void shulkerPutback() {
        ContainerIO.move(shulkerInvId, shulkerChestSlot);
        state = S_SCAN_SHULKER_PUTBACK_WAIT;
        tick = 0;
    }

    private void shulkerDone() {
        SkyrapistData.INSTANCE.save();
        state = S_SCAN_SHULKER_PUTBACK_OPEN_WAIT;
    }

    private void finishScan() {
        cur.scanned = true;
        cur.updatedAt = System.currentTimeMillis();
        SkyrapistData.INSTANCE.save();
        scanIdx++;
        state = S_SCAN_APPROACH;
    }

    private void failScan(String reason) {
        warning(reason);
        if (!ContainerIO.isPlayerMenu()) ContainerIO.close();
        SkyrapistData.INSTANCE.save();
        scanIdx++;
        state = S_SCAN_APPROACH;
    }

    private BlockPos placeSpot(BlockPos chest) {
        net.minecraft.core.Direction[] dirs = net.minecraft.core.Direction.values();
        for (net.minecraft.core.Direction d : dirs) {
            BlockPos p = chest.relative(d);
            if (MeteorClient.mc.level.getBlockState(p).isAir()) return p;
        }
        return null;
    }

    private void swapShulkerToHand() {
        int hotbarId = ContainerIO.playerSlotId(0);
        if (hotbarId >= 0) ContainerIO.move(shulkerInvId, hotbarId);
        meteordevelopment.meteorclient.utils.player.InvUtils.swap(0, true);
    }

    private void deliverApproach() {
        int[] sh = new int[1];
        ChestScan target = findChestWith(reqItemId, sh);
        if (target == null) { failDeliver("no scanned chest has " + reqItemId); return; }
        cur = target;
        takeNeedLeft = reqNeed - reqGot;
        if (sh[0] >= 0) {
            shulkerChestSlot = sh[0];
            state = S_SHULKER_APPROACH;
        } else {
            Navigator.pathTo(cur.pos().toBlockPos());
            state = S_DELIVER_ARRIVE;
        }
    }

    private ChestScan findChestWith(String id, int[] shulkerSlot) {
        Item item = Items.byId(id);
        if (item == null) return null;
        for (ChestScan s : SkyrapistData.INSTANCE.scans) {
            if (!s.scanned) continue;
            for (ItemEntry e : s.items) if (e.id.equals(id) && e.count > 0) return s;
        }
        for (ChestScan s : SkyrapistData.INSTANCE.scans) {
            if (!s.scanned) continue;
            for (var entry : s.shulkers.entrySet()) {
                for (ItemEntry e : entry.getValue()) if (e.id.equals(id) && e.count > 0) {
                    shulkerSlot[0] = Integer.parseInt(entry.getKey());
                    return s;
                }
            }
        }
        return null;
    }

    private void deliverOpen() {
        Navigator.face(cur.pos().toBlockPos());
        if (Navigator.facing(cur.pos().toBlockPos(), 5.0f)) {
            ContainerIO.interact(cur.pos().toBlockPos());
            state = S_DELIVER_OPEN_WAIT;
            tick = 0;
        }
    }

    private void deliverTake() {
        Item item = Items.byId(reqItemId);
        if (item == null) { failDeliver("item unknown"); return; }
        boolean progressed = false;
        for (var ref : ContainerIO.chestSlots()) {
            if (ref.stack.is(item)) {
                ContainerIO.shiftClick(ref.id);
                progressed = true;
                break;
            }
        }
        if (!progressed) { reqGot = playerItemCount(reqItemId); state = S_DELIVER_DROPOFF_GOTO; }
        else if (playerItemCount(reqItemId) >= reqNeed) { reqGot = playerItemCount(reqItemId); state = S_DELIVER_DROPOFF_GOTO; }
    }

    private int playerItemCount(String id) {
        Item item = Items.byId(id);
        if (item == null) return 0;
        int total = 0;
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(item)) total += s.getCount();
        }
        return total;
    }

    private void deliverDropoffGoto() {
        BlockPos dp = dropoffPos();
        if (dp == null) { failDeliver("no dropoff chest highlighted"); return; }
        Navigator.pathTo(dp);
        state = S_DELIVER_DROPOFF_ARRIVE;
    }

    private void deliverDropoffOpen() {
        Navigator.face(dropoffPos());
        if (Navigator.facing(dropoffPos(), 5.0f)) {
            ContainerIO.interact(dropoffPos());
            state = S_DELIVER_DROPOFF_OPEN_WAIT;
            tick = 0;
        }
    }

    private void deliverDeposit() {
        Item item = Items.byId(reqItemId);
        if (item == null) { state = S_DELIVER_DROPOFF_CLOSE; return; }
        boolean progressed = false;
        var inv = MeteorClient.mc.player.getInventory();
        for (int i = 0; i <= 35; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.is(item)) {
                ContainerIO.shiftClick(ContainerIO.playerSlotId(i));
                progressed = true;
                break;
            }
        }
        if (!progressed) state = S_DELIVER_DROPOFF_CLOSE;
    }

    private void finishDeliver() {
        String msg = reqSender == null
            ? ("Delivered " + reqGot + "x " + reqItemId)
            : ("/msg " + reqSender + " Delivered " + reqGot + "x " + reqItemId + " to dropoff.");
        ChatUtils.sendPlayerMsg(msg);
        JsonObject embed = Discord.embed("Chest Guy - Delivery", "Delivered " + reqGot + "x " + reqItemId + (reqSender != null ? " for " + reqSender : ""), 0x22aa22);
        Discord.send(discordWebhook.get(), null, embed, null);
        reqItemId = null;
        reqSender = null;
        reqGot = 0;
        state = S_IDLE;
    }

    private void failDeliver(String reason) {
        warning(reason);
        String msg = reqSender == null ? reason : ("/msg " + reqSender + " " + reason);
        ChatUtils.sendPlayerMsg(msg);
        reqItemId = null;
        reqSender = null;
        reqGot = 0;
        state = S_IDLE;
    }

    private void shulkerDeliverApproach() {
        Navigator.pathTo(cur.pos().toBlockPos());
        state = S_SHULKER_OPEN;
    }

    private void shulkerDeliverOpen() {
        Navigator.face(cur.pos().toBlockPos());
        if (Navigator.facing(cur.pos().toBlockPos(), 5.0f)) {
            ContainerIO.interact(cur.pos().toBlockPos());
            state = S_SHULKER_OPEN_WAIT;
            tick = 0;
        }
    }

    private void shulkerDeliverTake() {
        int id = ContainerIO.emptyPlayerSlotId();
        if (id < 0) { failDeliver("inventory full"); return; }
        ContainerIO.move(shulkerChestSlot, id);
        shulkerInvIdx = findPlayerShulkerIdx();
        shulkerInvId = shulkerInvIdx >= 0 ? ContainerIO.playerSlotId(shulkerInvIdx) : -1;
        state = S_SHULKER_CLOSE;
    }

    private void shulkerDeliverPlace() {
        swapShulkerToHand();
        Navigator.face(shulkerBlockPos);
        if (Navigator.facing(shulkerBlockPos, 5.0f)) {
            ContainerIO.interact(shulkerBlockPos);
            state = S_SHULKER_PLACE_WAIT;
            tick = 0;
        }
    }

    private void shulkerDeliverOpen2() {
        Navigator.face(shulkerBlockPos);
        if (Navigator.facing(shulkerBlockPos, 5.0f)) {
            ContainerIO.interact(shulkerBlockPos);
            state = S_SHULKER_TAKE2;
            tick = 0;
        }
    }

    private void shulkerDeliverTake2() {
        Item item = Items.byId(reqItemId);
        if (item == null) { state = S_SHULKER_CLOSE2; return; }
        boolean progressed = false;
        for (var ref : ContainerIO.containerSlots(27)) {
            if (ref.stack.is(item)) {
                ContainerIO.shiftClick(ref.id);
                progressed = true;
                break;
            }
        }
        if (!progressed || playerItemCount(reqItemId) >= reqNeed) state = S_SHULKER_CLOSE2;
    }

    private void shulkerDeliverBreak() {
        BlockUtils.breakBlock(shulkerBlockPos, true);
        if (MeteorClient.mc.level.getBlockState(shulkerBlockPos).isAir()) state = S_SHULKER_COLLECT;
    }

    private void shulkerDeliverCollect() {
        Navigator.pathToXZ(shulkerBlockPos.getX(), shulkerBlockPos.getZ());
        if (Navigator.arrived(shulkerBlockPos)) state = S_SHULKER_RETURN;
    }

    private void shulkerDeliverReturn() {
        Navigator.pathTo(cur.pos().toBlockPos());
        if (Navigator.arrived(cur.pos().toBlockPos())) state = S_SHULKER_PUTBACK_OPEN;
    }

    private void shulkerDeliverPutbackOpen() {
        Navigator.face(cur.pos().toBlockPos());
        if (Navigator.facing(cur.pos().toBlockPos(), 5.0f)) {
            ContainerIO.interact(cur.pos().toBlockPos());
            state = S_SHULKER_PUTBACK_OPEN_WAIT;
            tick = 0;
        }
    }

    private void shulkerDeliverPutback() {
        ContainerIO.move(shulkerInvId, shulkerChestSlot);
        state = S_SHULKER_PUTBACK_WAIT;
        tick = 0;
    }

    private void shulkerDeliverDone() {
        SkyrapistData.INSTANCE.save();
        reqGot = playerItemCount(reqItemId);
        state = S_DELIVER_DROPOFF_GOTO;
    }

    private BlockPos dropoffPos() {
        for (Highlight h : SkyrapistData.INSTANCE.highlights) if ("dropoff".equals(h.type)) return new BlockPos(h.x, h.y, h.z);
        return null;
    }

    @EventHandler
    private void onMessage(ReceiveMessageEvent event) {
        if (MeteorClient.mc.player == null) return;
        ChatParser.Request req = ChatParser.parseNeed(event.getMessage().getString());
        if (req == null) return;
        String list = whitelist.get();
        if (whitelistEnabled.get() && !list.isEmpty()) {
            boolean ok = false;
            for (String name : list.split(",")) if (!name.isEmpty() && name.equalsIgnoreCase(req.sender)) ok = true;
            if (!ok) return;
        }
        String id = ChatParser.normalizeItem(req.item);
        if (id == null || Items.byId(id) == null) {
            reply("Unknown item: " + req.item);
            return;
        }
        if (event.getMessage().getString().toLowerCase().contains("killed") || event.getMessage().getString().toLowerCase().contains("slain")) {
            deathKiller = req.sender;
        }
        reqSender = req.sender;
        reqItemId = id;
        reqNeed = req.count;
        reqGot = 0;
        if (state == S_IDLE) state = S_DELIVER_APPROACH;
    }

    private void reply(String text) {
        if (reqSender != null) ChatUtils.sendPlayerMsg("/msg " + reqSender + " " + text);
        else ChatUtils.sendPlayerMsg(text);
    }

    @EventHandler
    private void onPacket(PacketEvent.Receive event) {
        if (!(event.packet instanceof ClientboundBlockEventPacket pev)) return;
        if (!alertTamper.get()) return;
        BlockPos pos = pev.getPos();
        Highlight h = SkyrapistData.INSTANCE.highlightAt(new Pos(pos.getX(), pos.getY(), pos.getZ(), Items.dimId()));
        if (h == null || !"stash".equals(h.type)) return;
        ChestScan s = SkyrapistData.INSTANCE.scanFor(h.pos());
        if (s != null) s.scanned = false;
        SkyrapistData.INSTANCE.save();
        JsonObject embed = Discord.embed("Chest Guy - Stash chest touched", "Chest #" + SkyrapistData.INSTANCE.highlightNumber(h) + " at " + h.x + " " + h.y + " " + h.z + " received a block event.", 0xffaa00);
        Discord.send(discordWebhook.get(), null, embed, null);
    }

    private void handleDeath() {
        String name = MeteorClient.mc.player.getName().getString();
        BlockPos p = new BlockPos((int)Math.floor(MeteorClient.mc.player.getX()), (int)Math.floor(MeteorClient.mc.player.getY()), (int)Math.floor(MeteorClient.mc.player.getZ()));
        String uuid = "00000000-0000-0000-0000-000000000000";
        String skinUrl = "https://crafatar.com/skins/" + uuid;
        File dir = new File(new File(MeteorClient.mc.gameDirectory, "screenshots"), "skyrapist");
        dir.mkdirs();
        File screenshot = new File(dir, "death-" + System.currentTimeMillis() + ".png");
        try { MeteorClient.mc.grabPanoramixScreenshot(screenshot); } catch (Exception ignored) {}
        JsonObject embed = Discord.embed("Chest Guy - Bot killed", name + " was killed at " + p.getX() + " " + p.getY() + " " + p.getZ() + ".", 0xff2222);
        Discord.field(embed, "Killer", deathKiller == null ? "unknown" : deathKiller);
        Discord.field(embed, "Screenshot", screenshot.getPath());
        Discord.image(embed, skinUrl);
        Discord.send(discordWebhook.get(), "@everyone " + name + " died!", embed, screenshot);
        ChatUtils.sendPlayerMsg("Died at " + p.getX() + " " + p.getY() + " " + p.getZ() + ".");
    }
}
