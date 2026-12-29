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
package com.viaversion.viarewind.protocol.v1_7_6_10to1_7_2_5;

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.viarewind.api.type.RewindTypes;
import com.viaversion.viarewind.protocol.v1_7_6_10to1_7_2_5.packet.ClientboundPackets1_7_2_5;
import com.viaversion.viarewind.protocol.v1_7_6_10to1_7_2_5.packet.ServerboundPackets1_7_2_5;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.protocol.AbstractProtocol;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.remapper.PacketHandlers;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.base.ClientboundLoginPackets;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class Protocol1_7_6_10To1_7_2_5 extends AbstractProtocol<ClientboundPackets1_7_2_5, ClientboundPackets1_7_2_5, ServerboundPackets1_7_2_5, ServerboundPackets1_7_2_5> {

    private static final String SKULL_OWNER_TAG = "VV|" + Protocol1_7_6_10To1_7_2_5.class.getSimpleName() + "|SkullOwner";

    public Protocol1_7_6_10To1_7_2_5() {
        super(ClientboundPackets1_7_2_5.class, ClientboundPackets1_7_2_5.class, ServerboundPackets1_7_2_5.class, ServerboundPackets1_7_2_5.class);
    }

    @Override
    protected void registerPackets() {
        this.registerClientbound(State.LOGIN, ClientboundLoginPackets.LOGIN_FINISHED, this::removeDashes);

        this.registerClientbound(ClientboundPackets1_7_2_5.ADD_PLAYER, wrapper -> {
            wrapper.passthrough(Types.VAR_INT); // Entity id
            removeDashes(wrapper); // Uuid
            wrapper.passthrough(Types.STRING); // Name

            final int size = wrapper.read(Types.VAR_INT); // Data count
            for (int i = 0; i < size; i++) {
                wrapper.read(Types.STRING); // Data name
                wrapper.read(Types.STRING); // Data value
                wrapper.read(Types.STRING); // Data signature
            }

        });

        this.registerClientbound(ClientboundPackets1_7_2_5.CONTAINER_SET_SLOT, wrapper -> {
            wrapper.passthrough(Types.BYTE); // Window id
            wrapper.passthrough(Types.SHORT); // Slot
            handleItemToClient(wrapper.passthrough(RewindTypes.COMPRESSED_NBT_ITEM));
        });

        this.registerClientbound(ClientboundPackets1_7_2_5.CONTAINER_SET_CONTENT, wrapper -> {
            wrapper.passthrough(Types.UNSIGNED_BYTE); // Window id
            for (final Item item : wrapper.passthrough(RewindTypes.COMPRESSED_NBT_ITEM_ARRAY)) {
                handleItemToClient(item);
            }
        });

        this.registerClientbound(ClientboundPackets1_7_2_5.SET_EQUIPPED_ITEM, wrapper -> {
            wrapper.passthrough(Types.INT); // Entity id
            wrapper.passthrough(Types.SHORT); // Slot
            handleItemToClient(wrapper.passthrough(RewindTypes.COMPRESSED_NBT_ITEM));
        });

        this.registerClientbound(ClientboundPackets1_7_2_5.BLOCK_ENTITY_DATA, wrapper -> {
            wrapper.passthrough(RewindTypes.SHORT_POSITION); // Position
            wrapper.passthrough(Types.UNSIGNED_BYTE); // Action
            final CompoundTag tag = wrapper.passthrough(RewindTypes.COMPRESSED_NBT);
            final CompoundTag ownerTag = tag == null ? null : tag.getCompoundTag("Owner");
            if (ownerTag != null) { // Only the name before 1.7.6, the client keeps the previous one if it's missing
                tag.putString("ExtraType", ownerTag.getString("Name", ""));
            }
        });

        this.registerClientbound(ClientboundPackets1_7_2_5.CUSTOM_PAYLOAD, wrapper -> {
            final String channel = wrapper.passthrough(Types.STRING);
            if (channel.equals("MC|TrList")) {
                PacketHandlers.softFailing(wrapper, this::handleTradeList);
            }
        });

        this.registerServerbound(ServerboundPackets1_7_2_5.USE_ITEM_ON, wrapper -> {
            wrapper.passthrough(RewindTypes.U_BYTE_POSITION); // Position
            wrapper.passthrough(Types.BYTE); // Direction
            handleItemToServer(wrapper.passthrough(RewindTypes.COMPRESSED_NBT_ITEM));
        });

        this.registerServerbound(ServerboundPackets1_7_2_5.CONTAINER_CLICK, wrapper -> {
            wrapper.passthrough(Types.BYTE); // Window id
            wrapper.passthrough(Types.SHORT); // Slot
            wrapper.passthrough(Types.BYTE); // Button
            wrapper.passthrough(Types.SHORT); // Action number
            wrapper.passthrough(Types.BYTE); // Mode
            handleItemToServer(wrapper.passthrough(RewindTypes.COMPRESSED_NBT_ITEM));
        });

        this.registerServerbound(ServerboundPackets1_7_2_5.SET_CREATIVE_MODE_SLOT, wrapper -> {
            wrapper.passthrough(Types.SHORT); // Slot
            handleItemToServer(wrapper.passthrough(RewindTypes.COMPRESSED_NBT_ITEM));
        });

        this.registerClientbound(ClientboundPackets1_7_2_5.SET_PLAYER_TEAM, wrapper -> {
            wrapper.passthrough(Types.STRING); // Team name
            final byte mode = wrapper.passthrough(Types.BYTE);

            if (mode == 0 || mode == 2) { // Team is created or information is updated
                wrapper.passthrough(Types.STRING); // Team display name
                wrapper.passthrough(Types.STRING); // Team prefix
                wrapper.passthrough(Types.STRING); // Team suffix
                wrapper.passthrough(Types.BYTE); // Friendly fire
            }
            if (mode == 0 || mode == 3 || mode == 4) { // Team is created, player is added or player is removed
                List<String> entryList = new ArrayList<>();
                final int size = wrapper.read(Types.SHORT);
                for (int i = 0; i < size; i++) {
                    entryList.add(wrapper.read(Types.STRING));
                }

                entryList = entryList.stream()
                    .map(it -> it.length() > 16 ? it.substring(0, 16) : it) // trim to 16 characters
                    .distinct() // remove duplicates
                    .collect(Collectors.toList());

                wrapper.write(Types.SHORT, (short) entryList.size());
                for (String entry : entryList) {
                    wrapper.write(Types.STRING, entry);
                }
            }
        });
    }

    private void handleItemToClient(final Item item) {
        final CompoundTag tag = item == null || item.identifier() != 397 ? null : item.tag();
        final CompoundTag ownerTag = tag == null ? null : tag.getCompoundTag("SkullOwner");
        final StringTag nameTag = ownerTag == null ? null : ownerTag.getStringTag("Name");
        if (nameTag != null) { // Game profiles in items were added in 1.7.6
            tag.put(SKULL_OWNER_TAG, ownerTag);
            tag.put("SkullOwner", new StringTag(nameTag.getValue()));
        }
    }

    private void handleTradeList(final PacketWrapper wrapper) {
        wrapper.read(Types.SHORT); // Length
        final ByteBuf data = Unpooled.buffer();
        Types.INT.write(data, wrapper.read(Types.INT)); // Window id

        final short size = wrapper.read(Types.UNSIGNED_BYTE);
        Types.UNSIGNED_BYTE.write(data, size);
        for (int i = 0; i < size; i++) {
            handleTradeItem(wrapper, data); // First input
            handleTradeItem(wrapper, data); // Output

            final boolean hasSecondInput = wrapper.read(Types.BOOLEAN);
            Types.BOOLEAN.write(data, hasSecondInput);
            if (hasSecondInput) {
                handleTradeItem(wrapper, data);
            }
            Types.BOOLEAN.write(data, wrapper.read(Types.BOOLEAN)); // Trade disabled
        }
        data.writeBytes(wrapper.read(Types.REMAINING_BYTES));

        if (data.readableBytes() > 65535) { // Read as unsigned short
            wrapper.cancel();
            return;
        }
        final byte[] bytes = new byte[data.readableBytes()];
        data.readBytes(bytes);
        wrapper.write(Types.SHORT, (short) bytes.length);
        wrapper.write(Types.REMAINING_BYTES, bytes);
    }

    private void handleTradeItem(final PacketWrapper wrapper, final ByteBuf data) {
        final Item item = wrapper.read(RewindTypes.COMPRESSED_NBT_ITEM);
        handleItemToClient(item);
        RewindTypes.COMPRESSED_NBT_ITEM.write(data, item);
    }

    private void handleItemToServer(final Item item) {
        final CompoundTag tag = item == null ? null : item.tag();
        final CompoundTag ownerTag = tag == null ? null : tag.getCompoundTag(SKULL_OWNER_TAG);
        if (ownerTag != null) {
            tag.remove(SKULL_OWNER_TAG);
            tag.put("SkullOwner", ownerTag);
        }
    }

    private void removeDashes(final PacketWrapper wrapper) {
        final String uuid = wrapper.read(Types.STRING);
        wrapper.write(Types.STRING, uuid.replace("-", ""));
    }
}
