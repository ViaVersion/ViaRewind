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
package com.viaversion.viarewind.protocol.v1_9to1_8.rewriter;

import com.viaversion.nbt.tag.ByteTag;
import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.IntTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viabackwards.api.rewriters.LegacyEnchantmentRewriter;
import com.viaversion.viarewind.api.rewriter.VRBlockItemRewriter;
import com.viaversion.viarewind.protocol.v1_9to1_8.Protocol1_9To1_8;
import com.viaversion.viarewind.protocol.v1_9to1_8.data.PotionIdMappings1_8;
import com.viaversion.viarewind.protocol.v1_9to1_8.storage.CommandBlockStateStorage;
import com.viaversion.viarewind.protocol.v1_9to1_8.storage.ContainerEquipmentTracker;
import com.viaversion.viarewind.protocol.v1_9to1_8.storage.WindowTracker;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.minecraft.BlockChangeRecord;
import com.viaversion.viaversion.api.minecraft.BlockPosition;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.protocol.remapper.PacketHandlers;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v1_8to1_9.data.EntityIds1_8;
import com.viaversion.viaversion.protocols.v1_8to1_9.data.PotionIdMappings1_9;
import com.viaversion.viaversion.protocols.v1_8to1_9.packet.ClientboundPackets1_9;
import com.viaversion.viaversion.protocols.v1_8to1_9.packet.ServerboundPackets1_8;
import com.viaversion.viaversion.util.Key;
import java.util.HashSet;
import java.util.Set;

public class BlockItemPacketRewriter1_9 extends VRBlockItemRewriter<ClientboundPackets1_9, ServerboundPackets1_8, Protocol1_9To1_8> {

    public final Set<String> VALID_ATTRIBUTES = new HashSet<>();

    private LegacyEnchantmentRewriter enchantmentRewriter;

    public BlockItemPacketRewriter1_9(Protocol1_9To1_8 protocol) {
        super(protocol, "1.9");

        VALID_ATTRIBUTES.add("generic.maxHealth");
        VALID_ATTRIBUTES.add("generic.followRange");
        VALID_ATTRIBUTES.add("generic.knockbackResistance");
        VALID_ATTRIBUTES.add("generic.movementSpeed");
        VALID_ATTRIBUTES.add("generic.attackDamage");
        VALID_ATTRIBUTES.add("horse.jumpStrength");
        VALID_ATTRIBUTES.add("zombie.spawnReinforcements");
    }

    @Override
    protected void registerPackets() {
        registerLevelParticles(ClientboundPackets1_9.LEVEL_PARTICLES);

        protocol.registerClientbound(ClientboundPackets1_9.BLOCK_UPDATE, wrapper -> {
            final BlockPosition position = wrapper.passthrough(Types.BLOCK_POSITION1_8);
            final int blockState = wrapper.passthrough(Types.VAR_INT);
            wrapper.user().get(CommandBlockStateStorage.class).storeOrRemove(position, blockState);
            wrapper.set(Types.VAR_INT, 0, handleBlockId(blockState));
        });

        protocol.registerClientbound(ClientboundPackets1_9.CHUNK_BLOCKS_UPDATE, wrapper -> {
            final int chunkX = wrapper.passthrough(Types.INT);
            final int chunkZ = wrapper.passthrough(Types.INT);
            final BlockChangeRecord[] records = wrapper.passthrough(Types.BLOCK_CHANGE_ARRAY);
            final CommandBlockStateStorage storage = wrapper.user().get(CommandBlockStateStorage.class);

            for (BlockChangeRecord record : records) {
                final int blockState = record.getBlockId();
                final BlockPosition position = new BlockPosition((chunkX << 4) + record.getSectionX(), record.getY(), (chunkZ << 4) + record.getSectionZ());
                storage.storeOrRemove(position, blockState);
                record.setBlockId(handleBlockId(blockState));
            }
        });
        registerSetCreativeModeSlot(ServerboundPackets1_8.SET_CREATIVE_MODE_SLOT);

        protocol.registerClientbound(ClientboundPackets1_9.CONTAINER_CLOSE, wrapper -> {
            final short windowId = wrapper.passthrough(Types.UNSIGNED_BYTE);

            final WindowTracker tracker = wrapper.user().get(WindowTracker.class);

            final String windowType = tracker.get(windowId);
            if (windowType != null && windowType.equalsIgnoreCase("minecraft:enchanting_table")) {
                tracker.clearEnchantmentProperties();
            }
            tracker.remove(windowId);

            // resync equipment sent while container was open, must do after close is sent
            wrapper.send(Protocol1_9To1_8.class);
            wrapper.cancel();

            final ContainerEquipmentTracker equipment = wrapper.user().get(ContainerEquipmentTracker.class);
            equipment.sendAll(wrapper.user());
        });

        protocol.registerClientbound(ClientboundPackets1_9.OPEN_SCREEN, wrapper -> {
            final short windowId = wrapper.passthrough(Types.UNSIGNED_BYTE);
            final String windowType = wrapper.passthrough(Types.STRING);
            wrapper.passthrough(Types.COMPONENT); // title
            final short slotCount = wrapper.passthrough(Types.UNSIGNED_BYTE);

            final WindowTracker tracker = wrapper.user().get(WindowTracker.class);
            tracker.put(windowId, windowType);
            tracker.openWindow(windowId, windowType, slotCount);
        });

        protocol.registerClientbound(ClientboundPackets1_9.CONTAINER_SET_CONTENT, wrapper -> {
            final short windowId = wrapper.passthrough(Types.UNSIGNED_BYTE);

            Item[] items = wrapper.read(Types.ITEM1_8_SHORT_ARRAY);
            for (int i = 0; i < items.length; i++) {
                items[i] = handleItemToClient(wrapper.user(), items[i]);
            }

            if (windowId == 0 && items.length > 5) {
                // 1.8 clients handle it fine even when another container is open, clear equipment to send
                wrapper.user().get(ContainerEquipmentTracker.class).invalidate(items.length - 5);
            }

            if (windowId == 0 && items.length == 46) {
                Item[] old = items;
                items = new Item[45];
                System.arraycopy(old, 0, items, 0, 45);
            } else {
                final String type = wrapper.user().get(WindowTracker.class).get(windowId);
                if (type != null && type.equalsIgnoreCase("minecraft:brewing_stand")) {
                    System.arraycopy(items, 0, wrapper.user().get(WindowTracker.class).getBrewingItems(windowId), 0, 4);
                    WindowTracker.updateBrewingStand(wrapper.user(), items[4], windowId);
                    Item[] old = items;
                    items = new Item[old.length - 1];
                    System.arraycopy(old, 0, items, 0, 4);
                    System.arraycopy(old, 5, items, 4, old.length - 5);
                }
            }

            wrapper.write(Types.ITEM1_8_SHORT_ARRAY, items);
        });

        protocol.registerClientbound(ClientboundPackets1_9.CONTAINER_SET_SLOT, wrapper -> {
            final byte windowId = wrapper.passthrough(Types.BYTE);
            final short slot = wrapper.passthrough(Types.SHORT);
            final Item item = wrapper.passthrough(Types.ITEM1_8);

            handleItemToClient(wrapper.user(), item);
            if (windowId == -2) {
                // 1.8 has no window -2 (set a player-inv slot by raw index, ignoring the open container) — retarget it.
                final WindowTracker tracker = wrapper.user().get(WindowTracker.class);
                final short openWindow = tracker.openWindowId();
                if (openWindow != 0) {
                    // Foreign container open: 1.8 only applies player-inv changes through it (main=size.., hotbar=size+27..).
                    final int size = tracker.openWindowSize();
                    final int containerSlot;
                    if (slot >= 0 && slot <= 8) {
                        containerSlot = size + 27 + slot;
                    } else if (slot >= 9 && slot <= 35) {
                        containerSlot = size + slot - 9;
                    } else { // armor/offhand: no slot in a foreign container
                        if (slot >= 36 && slot <= 39) {
                            final ContainerEquipmentTracker equipment = wrapper.user().get(ContainerEquipmentTracker.class);
                            equipment.setEquipment(39 - slot, item);
                        }
                        wrapper.cancel();
                        return;
                    }
                    wrapper.set(Types.BYTE, 0, (byte) openWindow);
                    wrapper.set(Types.SHORT, 0, (short) containerSlot);
                    return;
                }

                // Otherwise window 0 with the menu slot.
                final int windowSlot;
                if (slot >= 0 && slot <= 8) {
                    windowSlot = slot + 36;
                } else if (slot >= 9 && slot <= 35) {
                    windowSlot = slot;
                } else if (slot >= 36 && slot <= 39) {
                    windowSlot = 44 - slot;
                } else { // offhand/body/saddle: no 1.8 equivalent
                    wrapper.cancel();
                    return;
                }
                wrapper.set(Types.BYTE, 0, (byte) 0);
                wrapper.set(Types.SHORT, 0, (short) windowSlot);
                return;
            }

            if (windowId == 0 && slot == 45) {
                wrapper.cancel();
                return;
            }

            final WindowTracker windowTracker = wrapper.user().get(WindowTracker.class);
            final String windowType = windowTracker.get(windowId);
            if (windowType != null && windowType.equalsIgnoreCase("minecraft:brewing_stand")) {
                if (slot > 4) {
                    wrapper.set(Types.SHORT, 0, (short) (slot - 1));
                } else if (slot == 4) {
                    wrapper.cancel();
                    WindowTracker.updateBrewingStand(wrapper.user(), wrapper.get(Types.ITEM1_8, 0), windowId);
                } else {
                    windowTracker.getBrewingItems(windowId)[slot] = wrapper.get(Types.ITEM1_8, 0);
                }
            }
        });

        protocol.registerServerbound(ServerboundPackets1_8.CONTAINER_CLOSE, wrapper -> {
            final byte windowId = wrapper.passthrough(Types.BYTE);
            wrapper.user().get(WindowTracker.class).remove(windowId);

            if (windowId != 0) {
                final ContainerEquipmentTracker equipment = wrapper.user().get(ContainerEquipmentTracker.class);
                equipment.sendAll(wrapper.user());
            }
        });

        protocol.registerServerbound(ServerboundPackets1_8.CONTAINER_CLICK, new PacketHandlers() {
            @Override
            public void register() {
                map(Types.BYTE); // Window id
                map(Types.SHORT); // Slot
                map(Types.BYTE); // Button
                map(Types.SHORT); // Action number
                map(Types.BYTE, Types.VAR_INT); // Mode
                map(Types.ITEM1_8); // Clicked item
                handler(wrapper -> handleItemToServer(wrapper.user(), wrapper.get(Types.ITEM1_8, 0)));
                handler(wrapper -> {
                    final byte windowId = wrapper.get(Types.BYTE, 0);
                    final String windowType = wrapper.user().get(WindowTracker.class).get(windowId);

                    if (windowType != null && windowType.equalsIgnoreCase("minecraft:brewing_stand")) {
                        final short slot = wrapper.get(Types.SHORT, 0);
                        if (slot > 3) {
                            wrapper.set(Types.SHORT, 0, (short) (slot + 1));
                        }
                    }
                });
            }
        });

        protocol.registerClientbound(ClientboundPackets1_9.CONTAINER_SET_DATA, wrapper -> {
            final short windowId = wrapper.passthrough(Types.UNSIGNED_BYTE);
            short key = wrapper.read(Types.SHORT);
            short value = wrapper.read(Types.SHORT);

            final WindowTracker tracker = wrapper.user().get(WindowTracker.class);
            final String windowType = tracker.get(windowId);
            if (windowType != null && windowType.equalsIgnoreCase("minecraft:enchanting_table")) {
                if (key >= 4 && key <= 6) { // Store enchantment ids
                    tracker.putEnchantmentProperty(key, value);
                    wrapper.cancel();
                } else if (key >= 7 && key <= 9) { // Mix levels with tracked ids
                    key -= 3;
                    final short property = tracker.getEnchantmentValue(key);
                    value = (short) (property | (value << 8));
                }
            }
            wrapper.write(Types.SHORT, key);
            wrapper.write(Types.SHORT, value);
        });
    }

    @Override
    protected void registerRewrites() {
        enchantmentRewriter = new LegacyEnchantmentRewriter(nbtTagName());
        enchantmentRewriter.registerEnchantment(9, "§7Frost Walker");
        enchantmentRewriter.registerEnchantment(70, "§7Mending");
    }

    @Override
    public Item handleItemToClient(UserConnection connection, Item item) {
        if (item == null) return null;
        final int originalId = item.identifier();
        super.handleItemToClient(connection, item);

        CompoundTag tag = item.tag();
        enchantmentRewriter.handleToClient(item);

        CompoundTag displayTag = tag == null ? null : tag.getCompoundTag("display");
        if (item.data() != 0) {
            final ByteTag unbreakableTag = tag == null ? null : tag.getByteTag("Unbreakable");
            if (unbreakableTag != null && unbreakableTag.asByte() != 0) {
                tag.put(nbtTagName() + "|Unbreakable", new ByteTag(unbreakableTag.asByte()));
                tag.remove("Unbreakable");

                if (displayTag == null) { // Remove the display tag again if it was only added to emulate unbreakable
                    tag.put("display", displayTag = new CompoundTag());
                    tag.put(nbtTagName() + "|noDisplay", new ByteTag(true));
                }

                ListTag<StringTag> loreTag = displayTag.getListTag("Lore", StringTag.class);
                if (loreTag == null) {
                    displayTag.put("Lore", loreTag = new ListTag<>(StringTag.class));
                }
                loreTag.add(new StringTag("§9Unbreakable"));
            }
        }

        if (item.identifier() == 383 && item.data() == 0) { // Spawn eggs
            int data = 0;
            final CompoundTag entityTag = tag == null ? null : tag.getCompoundTag("EntityTag");
            if (entityTag != null) {
                final StringTag idTag = entityTag.getStringTag("id");
                if (idTag != null) {
                    final String id = idTag.getValue();
                    if (EntityIds1_8.ENTITY_NAME_TO_ID.containsKey(id)) {
                        data = EntityIds1_8.ENTITY_NAME_TO_ID.get(id);
                    } else if (displayTag == null) {
                        tag.put("display", displayTag = new CompoundTag());
                        tag.put(nbtTagName() + "|noDisplay", new ByteTag(true));
                        displayTag.put("Name", new StringTag("§rSpawn " + id));
                    }
                }
            }
            item.setData((short) data);
        }

        // Potion, splash potion, lingering potion
        final boolean potion = item.identifier() == 373;
        final boolean splashPotion = item.identifier() == 438;
        final boolean lingeringPotion = item.identifier() == 441;

        if (potion || splashPotion || lingeringPotion) {
            int data = 0;
            final StringTag potionTag = tag == null ? null : tag.getStringTag("Potion");
            if (potionTag != null) {
                String potionName = Key.stripMinecraftNamespace(potionTag.getValue());
                if (PotionIdMappings1_8.POTION_NAME_TO_ID.containsKey(potionName)) {
                    data = PotionIdMappings1_8.POTION_NAME_TO_ID.get(potionName);
                }
                if (splashPotion) {
                    potionName += "_splash";
                } else if (lingeringPotion) {
                    potionName += "_lingering";
                }
                // Don't override custom name
                if ((displayTag == null || !displayTag.contains("Name")) && PotionIdMappings1_8.POTION_NAME_INDEX.containsKey(potionName)) {
                    tag.put("display", displayTag = new CompoundTag());
                    tag.put(nbtTagName() + "|noDisplay", new ByteTag(true));
                    displayTag.put("Name", new StringTag(PotionIdMappings1_8.POTION_NAME_INDEX.get(potionName)));
                }
            }
            if (splashPotion || lingeringPotion) { // Convert splash and lingering potions to normal potions
                item.setIdentifier(373);
                data += 8192;
            }

            item.setData((short) data);
        }

        final ListTag<CompoundTag> attributeModifiers = tag == null ? null : tag.getListTag("AttributeModifiers", CompoundTag.class);
        if (attributeModifiers != null) {
            tag.put(nbtTagName() + "|AttributeModifiers", attributeModifiers.copy());
            attributeModifiers.getValue().removeIf(entries -> {
                final StringTag nameTag = entries.getStringTag("AttributeName");
                return nameTag != null && !VALID_ATTRIBUTES.contains(nameTag.getValue());
            });
        }

        // Colors the fake leather armor for an elytra gray
        if (originalId == 443) {
            if (tag == null) {
                item.setTag(tag = new CompoundTag());
            }
            CompoundTag display = tag.getCompoundTag("display");
            if (display == null) {
                tag.put("display", display = new CompoundTag());
            }
            display.put("color", new IntTag(0x737373)); // Gray
            tag.put(nbtTagName() + "|noDisplay", new ByteTag(true));
        }

        // Makes the fake banner for a shield brown if it has no banner patterns
        if (originalId == 442) {
            final CompoundTag blockEntityTag = tag == null ? null : tag.getCompoundTag("BlockEntityTag");
            final ListTag<CompoundTag> patterns = blockEntityTag == null ? null : blockEntityTag.getListTag("Patterns", CompoundTag.class);
            if (patterns == null || patterns.isEmpty()) {
                item.setData((short) 3); // Brown
                if (tag == null) {
                    item.setTag(tag = new CompoundTag());
                }
                tag.put(nbtTagName() + "|noData", new ByteTag(true));
            }
        }

        return item;
    }

    @Override
    public Item handleItemToServer(UserConnection connection, Item item) {
        if (item == null) return null;
        super.handleItemToServer(connection, item);

        CompoundTag tag = item.tag();

        enchantmentRewriter.handleToServer(item);

        if (item.identifier() == 383 && item.data() != 0) { // Spawn eggs
            if ((tag == null || !tag.contains("EntityTag")) && EntityIds1_8.ENTITY_ID_TO_NAME.containsKey((int) item.data())) {
                if (tag == null) {
                    item.setTag(tag = new CompoundTag());
                }
                final CompoundTag entityTag = new CompoundTag();
                entityTag.put("id", new StringTag(EntityIds1_8.ENTITY_ID_TO_NAME.get((int) item.data())));
                tag.put("EntityTag", entityTag);
            }
            item.setData((short) 0);
        }

        if (item.identifier() == 373) { // Potions
            // Restore the splash id even when a Potion tag is present (e.g. items re-sent by a creative mode client)
            if (item.data() >= 16384) {
                item.setIdentifier(438);
                item.setData((short) (item.data() - 8192));
            }

            if (tag == null) {
                item.setTag(tag = new CompoundTag());

                final String name = item.data() == 8192 ? "water" : PotionIdMappings1_9.potionNameFromDamage(item.data());
                tag.put("Potion", new StringTag("minecraft:" + name));
            }
            item.setData((short) 0);
        }

        if (tag == null) {
            return item;
        }
        if (tag.remove(nbtTagName() + "|noData") != null) {
            item.setData((short) 0);
        }
        final Tag noDisplayTag = tag.remove(nbtTagName() + "|noDisplay");
        if (noDisplayTag != null) {
            tag.remove("display");
            if (tag.isEmpty()) {
                item.setTag(null);
            }
        }
        final Tag unbreakableTag = tag.remove(nbtTagName() + "|Unbreakable");
        if (unbreakableTag != null) {
            tag.put("Unbreakable", unbreakableTag);
        }
        final Tag attributeModifiersTag = tag.remove(nbtTagName() + "|AttributeModifiers");
        if (attributeModifiersTag != null) {
            tag.put("AttributeModifiers", attributeModifiersTag);
        }

        return item;
    }
}
