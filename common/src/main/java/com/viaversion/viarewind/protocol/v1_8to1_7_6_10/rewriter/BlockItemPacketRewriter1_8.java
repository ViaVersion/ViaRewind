/*
 * This file is part of ViaRewind - https://github.com/ViaVersion/ViaRewind
 * Copyright (C) 2018-2027 ViaVersion and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.viaversion.viarewind.protocol.v1_8to1_7_6_10.rewriter;

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viabackwards.api.rewriters.LegacyEnchantmentRewriter;
import com.viaversion.viarewind.api.rewriter.VRBlockItemRewriter;
import com.viaversion.viarewind.api.type.RewindTypes;
import com.viaversion.viarewind.api.type.item.NBTType;
import com.viaversion.viarewind.protocol.v1_7_6_10to1_7_2_5.packet.ServerboundPackets1_7_2_5;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.Protocol1_8To1_7_6_10;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.EntityTracker1_8;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.GameProfileStorage;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.InventoryTracker;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.LargeTagStorage;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.PlayerSessionStorage;
import com.viaversion.viarewind.utils.ChatUtil;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.libs.gson.JsonElement;
import com.viaversion.viaversion.protocols.v1_8to1_9.packet.ClientboundPackets1_8;
import java.util.UUID;

public class BlockItemPacketRewriter1_8 extends VRBlockItemRewriter<ClientboundPackets1_8, ServerboundPackets1_7_2_5, Protocol1_8To1_7_6_10> {

    private static final String[] CLIENT_DISPLAY_TAGS = {"Name", "Lore", "color"};
    private static final String[] CLIENT_TAGS = {
        "pages", "title", "author", "ench", "StoredEnchantments", "AttributeModifiers", "Unbreakable", "RepairCost",
        "CustomPotionEffects", "SkullOwner", "Fireworks", "Explosion"
    };

    private LegacyEnchantmentRewriter enchantmentRewriter;

    public BlockItemPacketRewriter1_8(Protocol1_8To1_7_6_10 protocol) {
        super(protocol, "1.8");
    }

    @Override
    protected void registerPackets() {
        protocol.registerClientbound(ClientboundPackets1_8.OPEN_SCREEN, wrapper -> {
            final InventoryTracker windowTracker = wrapper.user().get(InventoryTracker.class);

            final short windowId = wrapper.passthrough(Types.UNSIGNED_BYTE); // Window id
            final short windowTypeId = InventoryTracker.getInventoryType(wrapper.read(Types.STRING)); // Window type

            windowTracker.getWindowTypeMap().put(windowId, windowTypeId);
            wrapper.write(Types.UNSIGNED_BYTE, windowTypeId); // Window type id

            final JsonElement titleComponent = wrapper.read(Types.COMPONENT); // Title
            String title = ChatUtil.jsonToLegacy(titleComponent);
            title = ChatUtil.removeUnusedColor(title, '8');
            if (title.length() > 32) {
                title = title.substring(0, 32);
            }
            wrapper.write(Types.STRING, title); // Window title

            wrapper.passthrough(Types.UNSIGNED_BYTE); // Slots
            wrapper.write(Types.BOOLEAN, true); // Use provided window title
        });

        protocol.registerClientbound(ClientboundPackets1_8.CONTAINER_CLOSE, wrapper -> {
            final short windowId = wrapper.passthrough(Types.UNSIGNED_BYTE); // Window id

            wrapper.user().get(InventoryTracker.class).remove(windowId);
        });

        protocol.registerClientbound(ClientboundPackets1_8.CONTAINER_SET_SLOT, wrapper -> {
            final byte windowId = wrapper.passthrough(Types.BYTE);
            short slot = wrapper.passthrough(Types.SHORT);

            final short windowType = wrapper.user().get(InventoryTracker.class).get(windowId);
            if (windowType == 4) { // Enchantment Table
                if (slot == 1) {
                    wrapper.cancel();
                } else if (slot >= 2) {
                    slot -= 1;
                    wrapper.set(Types.SHORT, 0, slot);
                }
            }

            final Item item = wrapper.passthroughAndMap(Types.ITEM1_8, RewindTypes.COMPRESSED_NBT_ITEM);
            handleItemToClient(wrapper.user(), item, true);

            if (windowId != 0 || slot < 5 || slot > 8) {
                return;
            }
            final PlayerSessionStorage playerSession = wrapper.user().get(PlayerSessionStorage.class);
            playerSession.setPlayerEquipment(wrapper.user().getProtocolInfo().getUuid(), item, 8 - slot);

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);
            if (tracker.isSpectator()) { // Spectator mode didn't exist in 1.7.10
                wrapper.cancel();
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.CONTAINER_SET_CONTENT, wrapper -> {
            final short windowId = wrapper.passthrough(Types.UNSIGNED_BYTE);
            final short windowType = wrapper.user().get(InventoryTracker.class).get(windowId);

            // remap enchantment table items
            Item[] items = wrapper.read(Types.ITEM1_8_SHORT_ARRAY);
            if (windowType == 4) { // Enchantment Table
                Item[] old = items;
                items = new Item[old.length - 1];
                items[0] = old[0];
                System.arraycopy(old, 2, items, 1, old.length - 2);
            }
            for (int i = 0; i < items.length; i++) {
                items[i] = handleItemToClient(wrapper.user(), items[i], true);
            }
            wrapper.write(RewindTypes.COMPRESSED_NBT_ITEM_ARRAY, items); // Items

            if (windowId != 0) {
                return;
            }
            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);
            final UUID userId = wrapper.user().getProtocolInfo().getUuid();

            for (int i = 5; i < 9; i++) {
                wrapper.user().get(PlayerSessionStorage.class).setPlayerEquipment(userId, items[i], 8 - i);
                if (tracker.isSpectator()) {
                    items[i] = null;
                }
            }
            if (tracker.isSpectator()) {
                final GameProfileStorage.GameProfile profile = wrapper.user().get(GameProfileStorage.class).get(userId);
                if (profile != null) {
                    items[5] = profile.getSkull();
                }
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.CONTAINER_SET_DATA, wrapper -> {
            final short windowId = wrapper.passthrough(Types.UNSIGNED_BYTE);
            final short progressBarId = wrapper.passthrough(Types.SHORT);
            short progress = wrapper.passthrough(Types.SHORT); // Progress bar value

            final InventoryTracker windowTracker = wrapper.user().get(InventoryTracker.class);

            final short windowType = windowTracker.get(windowId);

            if (windowType == 2) { // Furnace
                // TODO | Proper methods (getOrCreate)=
                final InventoryTracker.FurnaceData furnace = windowTracker.getFurnaceData().computeIfAbsent(windowId, x -> new InventoryTracker.FurnaceData());
                if (progressBarId == 0 || progressBarId == 1) {
                    if (progressBarId == 0) {
                        furnace.fuelLeft = progress;
                    } else {
                        furnace.maxFuel = progress;
                    }
                    if (furnace.maxFuel == 0) {
                        wrapper.cancel();
                        return;
                    }
                    progress = (short) (200 * furnace.fuelLeft / furnace.maxFuel);
                    wrapper.set(Types.SHORT, 0, (short) 1);
                    wrapper.set(Types.SHORT, 1, progress);
                } else if (progressBarId == 2 || progressBarId == 3) {
                    if (progressBarId == 2) {
                        furnace.progress = progress;
                    } else {
                        furnace.maxProgress = progress;
                    }
                    if (furnace.maxProgress == 0) {
                        wrapper.cancel();
                        return;
                    }
                    progress = (short) (200 * furnace.progress / furnace.maxProgress);
                    wrapper.set(Types.SHORT, 0, (short) 0);
                    wrapper.set(Types.SHORT, 1, progress);
                }
            } else if (windowType == 4 && progressBarId > 2) { // Enchanting Table
                wrapper.cancel();
            } else if (windowType == 8) { // Anvil
                windowTracker.levelCost = progress;
                windowTracker.anvilId = windowId;
            }
        });

        protocol.registerServerbound(ServerboundPackets1_7_2_5.CONTAINER_CLOSE, wrapper -> {
            final byte windowId = wrapper.passthrough(Types.BYTE);

            wrapper.user().get(InventoryTracker.class).remove(windowId);
        });

        protocol.registerServerbound(ServerboundPackets1_7_2_5.CONTAINER_CLICK, wrapper -> {
            final byte windowId = wrapper.passthrough(Types.BYTE);
            final short slot = wrapper.passthrough(Types.SHORT);

            final short windowType = wrapper.user().get(InventoryTracker.class).get(windowId);
            if (windowType == 4) { // Enchantment Table
                if (slot > 0) {
                    wrapper.set(Types.SHORT, 0, (short) (slot + 1));
                }
            }

            wrapper.passthrough(Types.BYTE); // Button
            wrapper.passthrough(Types.SHORT); // Action number
            wrapper.passthrough(Types.BYTE); // Mode
            final Item item = wrapper.passthroughAndMap(RewindTypes.COMPRESSED_NBT_ITEM, Types.ITEM1_8); // Clicked item
            handleItemToServer(wrapper.user(), item);
        });

        protocol.registerServerbound(ServerboundPackets1_7_2_5.SET_CREATIVE_MODE_SLOT, wrapper -> {
            wrapper.passthrough(Types.SHORT); // Slot
            final Item item = wrapper.passthroughAndMap(RewindTypes.COMPRESSED_NBT_ITEM, Types.ITEM1_8);
            if (!restoreLargeTag(wrapper.user(), item)) {
                wrapper.cancel(); // The server uses the item of the client, don't let it lose the data
                return;
            }
            handleItemToServer(wrapper.user(), item);
        });
    }

    @Override
    protected void registerRewrites() {
        enchantmentRewriter = new LegacyEnchantmentRewriter(nbtTagName(), false);
        enchantmentRewriter.registerEnchantment(8, "§7Depth Strider");
    }

    @Override
    public Item handleItemToClient(UserConnection connection, Item item) {
        return handleItemToClient(connection, item, false);
    }

    private Item handleItemToClient(final UserConnection connection, final Item item, final boolean inventory) {
        if (item == null) return null;
        super.handleItemToClient(connection, item);

        CompoundTag tag = item.tag();
        if (tag == null) return item;

        enchantmentRewriter.handleToClient(item);

        final ListTag<StringTag> pages = item.identifier() == 387 ? tag.getListTag("pages", StringTag.class) : null;
        if (pages != null) {
            final ListTag<StringTag> oldPages = new ListTag<>(StringTag.class);
            tag.put(nbtTagName() + "|pages", oldPages);

            for (StringTag page : pages) {
                final String value = page.getValue();
                oldPages.add(new StringTag(value));
                page.setValue(ChatUtil.jsonToLegacy(value));
            }
        }

        trimLargeTag(connection, item, inventory);
        return item;
    }

    /**
     * Only keeps the data used by the client if the tag is too large for it. The full tag of items in inventories
     * is stored, see {@link #restoreLargeTag}.
     */
    private void trimLargeTag(final UserConnection connection, final Item item, final boolean inventory) {
        final CompoundTag tag = item.tag();
        final byte[] compressedTag = NBTType.compressIfTooLarge(tag);
        if (compressedTag == null) {
            return;
        }

        CompoundTag trimmedTag = copyTags(tag, CLIENT_TAGS);
        final CompoundTag display = tag.getCompoundTag("display");
        if (display != null) {
            trimmedTag.put("display", copyTags(display, CLIENT_DISPLAY_TAGS));
        }
        if (NBTType.compressIfTooLarge(trimmedTag) != null) {
            trimmedTag = new CompoundTag();
        }
        if (inventory) {
            trimmedTag.putString(nbtTagName("large"), connection.get(LargeTagStorage.class).add(item, compressedTag));
        }
        item.setTag(trimmedTag);
    }

    /**
     * @return false if the item was trimmed and its full tag can't be restored, or if the player isn't in creative mode
     */
    private boolean restoreLargeTag(final UserConnection connection, final Item item) {
        if (item == null || !isTrimmed(item)) {
            return true;
        }

        final EntityTracker1_8 tracker = connection.getEntityTracker(protocol);
        if (!tracker.isCreative()) { // The server ignores the item
            return false;
        }

        final CompoundTag tag = connection.get(LargeTagStorage.class).get(item, item.tag().getString(nbtTagName("large")));
        if (tag == null) {
            return false;
        }
        item.setTag(tag);
        return true;
    }

    public boolean isTrimmed(final Item item) {
        return item.tag() != null && item.tag().getString(nbtTagName("large")) != null;
    }

    private static CompoundTag copyTags(final CompoundTag tag, final String... names) {
        final CompoundTag copy = new CompoundTag();
        for (final String name : names) {
            final Tag value = tag.get(name);
            if (value != null) {
                copy.put(name, value);
            }
        }
        return copy;
    }

    @Override
    public Item handleItemToServer(UserConnection connection, Item item) {
        if (item == null) return null;
        super.handleItemToServer(connection, item);

        final CompoundTag tag = item.tag();
        if (tag == null) return item;

        enchantmentRewriter.handleToServer(item);

        if (item.identifier() == 387) {
            final ListTag<StringTag> oldPages = tag.getListTag(nbtTagName() + "|pages", StringTag.class);
            if (oldPages != null) {
                tag.remove("pages");
                tag.put("pages", oldPages);
            }
        }

        return item;
    }
}
