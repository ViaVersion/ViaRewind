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

import com.google.common.collect.Lists;
import com.google.common.primitives.Ints;
import com.viaversion.viarewind.ViaRewind;
import com.viaversion.viarewind.api.minecraft.entitydata.EntityDataTypes1_7_6_10;
import com.viaversion.viarewind.api.rewriter.VREntityRewriter;
import com.viaversion.viarewind.api.type.RewindTypes;
import com.viaversion.viarewind.protocol.v1_7_6_10to1_7_2_5.packet.ClientboundPackets1_7_2_5;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.Protocol1_8To1_7_6_10;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.data.EntityDataIndex1_7_6_10;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.data.VirtualHologramEntity;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.EntityTracker1_8;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.GameProfileStorage;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.PlayerSessionStorage;
import com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage.ScoreboardTracker;
import com.viaversion.viaversion.api.minecraft.BlockPosition;
import com.viaversion.viaversion.api.minecraft.entities.EntityTypes1_8;
import com.viaversion.viaversion.api.minecraft.entities.EntityTypes1_8.EntityType;
import com.viaversion.viaversion.api.minecraft.entitydata.EntityData;
import com.viaversion.viaversion.api.minecraft.entitydata.types.EntityDataTypes1_8;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v1_8to1_9.packet.ClientboundPackets1_8;
import com.viaversion.viaversion.rewriter.entitydata.EntityDataHandlerEvent;
import com.viaversion.viaversion.util.IdAndData;
import java.util.List;
import java.util.UUID;

public class EntityPacketRewriter1_8 extends VREntityRewriter<ClientboundPackets1_8, Protocol1_8To1_7_6_10> {

    public EntityPacketRewriter1_8(Protocol1_8To1_7_6_10 protocol) {
        super(protocol, EntityDataTypes1_7_6_10.STRING, EntityDataTypes1_7_6_10.BYTE);
    }

    @Override
    protected void registerPackets() {
        protocol.registerClientbound(ClientboundPackets1_8.LOGIN, wrapper -> {
            final int entityId = wrapper.passthrough(Types.INT);
            short gameMode = wrapper.passthrough(Types.UNSIGNED_BYTE);
            final byte dimension = wrapper.passthrough(Types.BYTE);
            wrapper.passthrough(Types.UNSIGNED_BYTE); // Difficulty
            wrapper.write(Types.UNSIGNED_BYTE, getTabListSlots(wrapper.read(Types.UNSIGNED_BYTE))); // Max players
            wrapper.passthrough(Types.STRING); // Level type
            wrapper.read(Types.BOOLEAN); // Reduced debug info

            trackPlayer(wrapper.user(), entityId);
            wrapper.user().storables(protocol).clientWorld().setEnvironment(dimension);

            if (ViaRewind.getConfig().isReplaceAdventureMode() && gameMode == 2) { // adventure
                gameMode = 0; // survival
                wrapper.set(Types.UNSIGNED_BYTE, 0, gameMode);
            }

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);
            tracker.addPlayer(entityId, wrapper.user().getProtocolInfo().getUuid());
            tracker.setClientEntityGameMode(gameMode);

            // Reset on Velocity server change
            wrapper.user().put(new ScoreboardTracker(wrapper.user()));
        });
        protocol.registerClientbound(ClientboundPackets1_8.REMOVE_ENTITIES, wrapper -> {
            final int[] entities = wrapper.read(Types.VAR_INT_ARRAY_PRIMITIVE);
            removeEntities(wrapper.user(), entities);

            wrapper.cancel();

            // Split entity destroy packets into smaller packets because 1.8 can handle more entities at once then 1.7 can.
            final List<List<Integer>> parts = Lists.partition(Ints.asList(entities), Byte.MAX_VALUE);

            for (List<Integer> part : parts) {
                final PacketWrapper destroy = PacketWrapper.create(ClientboundPackets1_7_2_5.REMOVE_ENTITIES, wrapper.user());
                destroy.write(RewindTypes.INT_ARRAY, part.stream().mapToInt(Integer::intValue).toArray());
                destroy.send(Protocol1_8To1_7_6_10.class);
            }
        });
        protocol.registerClientbound(ClientboundPackets1_8.SET_ENTITY_DATA, wrapper -> {
            final int entityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);
            final List<EntityData> entityData = wrapper.passthroughAndMap(Types.ENTITY_DATA_LIST1_8, RewindTypes.ENTITY_DATA_LIST1_7);

            final EntityTracker1_8 tracker = tracker(wrapper.user());
            if (tracker.getHolograms().containsKey(entityId)) {
                wrapper.cancel();
                tracker.getHolograms().get(entityId).syncState(this, entityData);
            } else if (tracker.hasEntity(entityId)) {
                handleEntityData(entityId, entityData, wrapper.user());
            } else {
                wrapper.cancel();
            }
            if (tracker.clientEntityId() == entityId) {
                tracker.updateEntityData(entityData);
            }
        });
        protocol.registerClientbound(ClientboundPackets1_8.ADD_ENTITY, wrapper -> {
            final int entityId = wrapper.passthrough(Types.VAR_INT);
            wrapper.passthrough(Types.BYTE); // Type id
            wrapper.passthrough(Types.INT); // X
            wrapper.passthrough(Types.INT); // Y
            wrapper.passthrough(Types.INT); // Z
            wrapper.passthrough(Types.BYTE); // Pitch
            wrapper.passthrough(Types.BYTE); // Yaw
            wrapper.passthrough(Types.INT); // Data

            // Track entity
            final EntityTypes1_8.EntityType trackedType = objectTypeFromId(wrapper.get(Types.BYTE, 0), wrapper.get(Types.INT, 3));
            if (trackedType != null) {
                tracker(wrapper.user()).addEntity(entityId, trackedType);
            }
            getObjectRewriter(EntityTypes1_8.ObjectType::findById).handle(wrapper);

            final int data = wrapper.get(Types.INT, 3);
            final EntityTypes1_8.EntityType type = EntityTypes1_8.ObjectType.getEntityType(wrapper.get(Types.BYTE, 0), data);
            if (type == null) {
                return;
            }

            int x = wrapper.get(Types.INT, 0);
            int y = wrapper.get(Types.INT, 1);
            int z = wrapper.get(Types.INT, 2);

            byte pitch = wrapper.get(Types.BYTE, 1);
            byte yaw = wrapper.get(Types.BYTE, 2);

            if (type == EntityTypes1_8.ObjectType.ITEM_FRAME.getType()) {
                yaw = switch (yaw) {
                    case -128 -> {
                        z += 32;
                        yield 0;
                    }
                    case -64 -> {
                        x -= 32;
                        yield -64;
                    }
                    case 0 -> {
                        z -= 32;
                        yield -128;
                    }
                    case 64 -> {
                        x += 32;
                        yield 64;
                    }
                    default -> yaw;
                };
            } else if (type == EntityTypes1_8.ObjectType.ARMOR_STAND.getType()) {
                wrapper.cancel();

                final EntityTracker1_8 tracker = tracker(wrapper.user());
                final VirtualHologramEntity hologram = tracker.getHolograms().get(entityId);
                hologram.setPosition(x / 32.0, y / 32.0, z / 32.0);
                hologram.setRotation(yaw * 360f / 256, pitch * 360f / 256);
                hologram.setHeadYaw(yaw * 360f / 256);
            } else if (type.isOrHasParent(EntityTypes1_8.EntityType.FALLING_BLOCK)) {
                int blockId = data & 0xFFF;
                int blockData = data >> 12 & 0xF;
                final IdAndData replace = protocol.getItemRewriter().handleBlock(blockId, blockData);
                if (replace != null) {
                    blockId = replace.getId();
                    blockData = replace.getData();
                }
                wrapper.set(Types.INT, 3, blockId | blockData << 16);
            }

            final int realignedY = realignEntityY(type, y);
            wrapper.set(Types.INT, 0, x);
            wrapper.set(Types.INT, 1, type == EntityTypes1_8.ObjectType.BOAT.getType() ? y : realignedY);
            wrapper.set(Types.INT, 2, z);
            wrapper.set(Types.BYTE, 2, yaw);

            if (type == EntityTypes1_8.ObjectType.BOAT.getType()) {
                // The client offsets the spawn position of boats itself, but not the base for relative moves
                final PacketWrapper teleport = wrapper.create(ClientboundPackets1_7_2_5.TELEPORT_ENTITY);
                teleport.write(Types.INT, entityId);
                teleport.write(Types.INT, x);
                teleport.write(Types.INT, realignedY);
                teleport.write(Types.INT, z);
                teleport.write(Types.BYTE, yaw);
                teleport.write(Types.BYTE, pitch);
                teleport.sendAfter(wrapper, Protocol1_8To1_7_6_10.class);
            }
        });
        protocol.registerClientbound(ClientboundPackets1_8.ADD_EXPERIENCE_ORB, wrapper -> {
            final int entityId = wrapper.passthrough(Types.VAR_INT);
            wrapper.passthrough(Types.INT); // X
            wrapper.write(Types.INT, realignEntityY(EntityTypes1_8.EntityType.EXPERIENCE_ORB, wrapper.read(Types.INT))); // Y

            tracker(wrapper.user()).addEntity(entityId, EntityType.EXPERIENCE_ORB);
        });
        registerTracker(ClientboundPackets1_8.ADD_GLOBAL_ENTITY, EntityType.LIGHTNING_BOLT);
        protocol.registerClientbound(ClientboundPackets1_8.ADD_PAINTING, wrapper -> {
            final int entityId = wrapper.passthrough(Types.VAR_INT);
            wrapper.passthrough(Types.STRING); // Title
            final BlockPosition position = wrapper.passthroughAndMap(Types.BLOCK_POSITION1_8, RewindTypes.INT_POSITION);
            final int rotation = wrapper.passthroughAndMap(Types.UNSIGNED_BYTE, Types.INT);

            int modX = 0;
            int modZ = 0;
            switch (rotation) {
                case 0:
                    modZ = -1;
                    break;
                case 1:
                    modX = 1;
                    break;
                case 2:
                    modZ = 1;
                    break;
                case 3:
                    modX = -1;
                    break;
            }
            wrapper.set(RewindTypes.INT_POSITION, 0, new BlockPosition(position.x() + modX, position.y(), position.z() + modZ));
            tracker(wrapper.user()).addEntity(entityId, EntityTypes1_8.EntityType.PAINTING);
        });
        protocol.registerClientbound(ClientboundPackets1_8.ADD_MOB, wrapper -> {
            final int entityId = wrapper.passthrough(Types.VAR_INT);
            final short typeId = wrapper.passthrough(Types.UNSIGNED_BYTE);
            final int x = wrapper.passthrough(Types.INT);
            final int y = wrapper.passthrough(Types.INT);
            final int z = wrapper.passthrough(Types.INT);
            final byte yaw = wrapper.passthrough(Types.BYTE);
            final byte pitch = wrapper.passthrough(Types.BYTE);
            final byte headYaw = wrapper.passthrough(Types.BYTE);
            wrapper.passthrough(Types.SHORT); // Velocity x
            wrapper.passthrough(Types.SHORT); // Velocity y
            wrapper.passthrough(Types.SHORT); // Velocity z
            final List<EntityData> entityData = wrapper.passthroughAndMap(Types.ENTITY_DATA_LIST1_8, RewindTypes.ENTITY_DATA_LIST1_7);

            getTrackerHandler(Types.UNSIGNED_BYTE, 0).handle(wrapper);

            // Handle holograms
            final EntityTypes1_8.EntityType type = EntityTypes1_8.EntityType.findById(typeId);
            if (type == EntityTypes1_8.EntityType.ARMOR_STAND) {
                wrapper.cancel();

                final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);
                final VirtualHologramEntity hologram = tracker.getHolograms().get(entityId);

                hologram.setPosition(x / 32.0, y / 32.0, z / 32.0);
                hologram.setRotation(yaw * 360f / 256, pitch * 360f / 256);
                hologram.setHeadYaw(headYaw * 360f / 256);
                hologram.syncState(protocol().getEntityRewriter(), entityData);
            }

            getMobSpawnRewriter(RewindTypes.ENTITY_DATA_LIST1_7).handle(wrapper);
        });
        protocol.registerClientbound(ClientboundPackets1_8.ADD_PLAYER, wrapper -> {
            final int entityId = wrapper.passthrough(Types.VAR_INT);

            final UUID uuid = wrapper.read(Types.UUID);
            wrapper.write(Types.STRING, uuid.toString());

            final GameProfileStorage gameProfileStorage = wrapper.user().get(GameProfileStorage.class);

            GameProfileStorage.GameProfile gameProfile = gameProfileStorage.get(uuid);
            if (gameProfile == null) {
                wrapper.write(Types.STRING, ""); // Name
                wrapper.write(Types.VAR_INT, 0); // Properties count
            } else {
                wrapper.write(Types.STRING, gameProfile.name.length() > 16 ? gameProfile.name.substring(0, 16) : gameProfile.name); // Name
                wrapper.write(Types.VAR_INT, gameProfile.properties.size()); // Properties count

                for (GameProfileStorage.Property property : gameProfile.properties) {
                    wrapper.write(Types.STRING, property.name); // Property name
                    wrapper.write(Types.STRING, property.value); // Property value
                    wrapper.write(Types.STRING, property.signature == null ? "" : property.signature); // Property signature
                }
            }

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);
            if (gameProfile != null && gameProfile.gamemode == 3) { // Spectator mode
                for (short i = 0; i < 5; i++) {
                    final PacketWrapper entityEquipment = PacketWrapper.create(ClientboundPackets1_7_2_5.SET_EQUIPPED_ITEM, wrapper.user());
                    entityEquipment.write(Types.INT, entityId);
                    entityEquipment.write(Types.SHORT, i);
                    entityEquipment.write(RewindTypes.COMPRESSED_NBT_ITEM, i == 4 ? gameProfile.getSkull() : null);

                    entityEquipment.scheduleSend(Protocol1_8To1_7_6_10.class);
                }
            }

            tracker.addPlayer(entityId, uuid);

            wrapper.passthrough(Types.INT); // X
            wrapper.passthrough(Types.INT); // Y
            wrapper.passthrough(Types.INT); // Z
            wrapper.passthrough(Types.BYTE); // Yaw
            wrapper.passthrough(Types.BYTE); // Pitch
            wrapper.passthrough(Types.SHORT); // Current item
            wrapper.passthroughAndMap(Types.ENTITY_DATA_LIST1_8, RewindTypes.ENTITY_DATA_LIST1_7); // Entity data

            getTrackerAndDataHandler(RewindTypes.ENTITY_DATA_LIST1_7, EntityTypes1_8.EntityType.PLAYER).handle(wrapper);
            tracker.checkNametagVisibility(entityId);
        });
        protocol.registerClientbound(ClientboundPackets1_8.SET_EQUIPPED_ITEM, wrapper -> {
            final int entityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);
            final short slot = wrapper.passthrough(Types.SHORT);
            final Item item = wrapper.passthroughAndMap(Types.ITEM1_8, RewindTypes.COMPRESSED_NBT_ITEM);
            protocol.getItemRewriter().handleItemToClient(wrapper.user(), item);

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);
            final int limit = tracker.clientEntityId() == entityId ? 3 : 4;
            if (slot > limit) {
                wrapper.cancel();
            }

            final VirtualHologramEntity hologram = tracker.getHolograms().get(entityId);
            if (hologram != null) {
                hologram.setEquipment(slot, item);
            }

            final UUID uuid = tracker.getPlayerUUID(entityId);
            if (uuid == null) {
                return;
            }
            wrapper.user().get(PlayerSessionStorage.class).setPlayerEquipment(uuid, item, slot);

            final GameProfileStorage storage = wrapper.user().get(GameProfileStorage.class);
            GameProfileStorage.GameProfile profile = storage.get(uuid);
            if (profile != null && profile.gamemode == 3) { // spectator mode didn't exist in 1.7.10
                wrapper.cancel();
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.PLAYER_SLEEP, wrapper -> {
            wrapper.passthroughAndMap(Types.VAR_INT, Types.INT); // Entity id
            wrapper.passthroughAndMap(Types.BLOCK_POSITION1_8, RewindTypes.U_BYTE_POSITION); // Position
        });

        protocol.registerClientbound(ClientboundPackets1_8.TAKE_ITEM_ENTITY, wrapper -> {
            final int collectedEntityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);
            wrapper.passthroughAndMap(Types.VAR_INT, Types.INT); // Collector Entity id

            wrapper.user().getEntityTracker(protocol).removeEntity(collectedEntityId);
        });

        protocol.registerClientbound(ClientboundPackets1_8.SET_ENTITY_MOTION, wrapper -> {
            wrapper.passthroughAndMap(Types.VAR_INT, Types.INT); // Entity id
        });

        protocol.registerClientbound(ClientboundPackets1_8.MOVE_ENTITY, wrapper -> {
            wrapper.passthroughAndMap(Types.VAR_INT, Types.INT); // Entity id
        });

        protocol.registerClientbound(ClientboundPackets1_8.MOVE_ENTITY_POS, wrapper -> {
            final int entityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);
            final int x = wrapper.passthrough(Types.BYTE);
            final int y = wrapper.passthrough(Types.BYTE);
            final int z = wrapper.passthrough(Types.BYTE);
            wrapper.read(Types.BOOLEAN); // On ground

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);

            final VirtualHologramEntity hologram = tracker.getHolograms().get(entityId);
            if (hologram != null) {
                wrapper.cancel();
                hologram.setRelativePosition(x / 32.0, y / 32.0, z / 32.0);
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.MOVE_ENTITY_ROT, wrapper -> {
            final int entityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);
            final int yaw = wrapper.passthrough(Types.BYTE);
            final int pitch = wrapper.passthrough(Types.BYTE);
            wrapper.read(Types.BOOLEAN); // On ground

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);

            final VirtualHologramEntity hologram = tracker.getHolograms().get(entityId);
            if (hologram != null) {
                wrapper.cancel();
                hologram.setRotation(yaw * 360f / 256, pitch * 360f / 256);
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.MOVE_ENTITY_POS_ROT, wrapper -> {
            final int entityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);
            final int x = wrapper.passthrough(Types.BYTE);
            final int y = wrapper.passthrough(Types.BYTE);
            final int z = wrapper.passthrough(Types.BYTE);
            final int yaw = wrapper.passthrough(Types.BYTE);
            final int pitch = wrapper.passthrough(Types.BYTE);
            wrapper.read(Types.BOOLEAN); // On ground

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);

            final VirtualHologramEntity hologram = tracker.getHolograms().get(entityId);
            if (hologram != null) {
                wrapper.cancel();
                hologram.setRelativePosition(x / 32.0, y / 32.0, z / 32.0);
                hologram.setRotation(yaw * 360f / 256, pitch * 360f / 256);
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.TELEPORT_ENTITY, wrapper -> {
            final int entityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);
            final int x = wrapper.passthrough(Types.INT);
            int y = wrapper.passthrough(Types.INT);
            final int z = wrapper.passthrough(Types.INT);
            final int yaw = wrapper.passthrough(Types.BYTE);
            final int pitch = wrapper.passthrough(Types.BYTE);
            wrapper.read(Types.BOOLEAN); // On ground

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);
            if (tracker.entityType(entityId) instanceof EntityTypes1_8.EntityType type) {
                y = realignEntityY(type, y);
                wrapper.set(Types.INT, 2, y);
            }

            final VirtualHologramEntity hologram = tracker.getHolograms().get(entityId);
            if (hologram != null) {
                wrapper.cancel();
                hologram.setPosition(x / 32.0, y / 32.0, z / 32.0);
                hologram.setRotation(yaw * 360f / 256, pitch * 360f / 256);
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.ROTATE_HEAD, wrapper -> {
            final int entityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);
            final int yaw = wrapper.passthrough(Types.BYTE); // Head yaw

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);

            final VirtualHologramEntity hologram = tracker.getHolograms().get(entityId);
            if (hologram != null) {
                wrapper.cancel();
                hologram.setHeadYaw(yaw * 360f / 256);
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.SET_ENTITY_LINK, wrapper -> {
            final int passenger = wrapper.passthrough(Types.INT); // Riding Entity id
            final int vehicle = wrapper.passthrough(Types.INT); // Vehicle Entity id
            final boolean leash = wrapper.passthrough(Types.BOOLEAN); // Leash state

            if (!leash) {
                final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);

                tracker.setPassenger(vehicle, passenger);
            }
        });

        protocol.registerClientbound(ClientboundPackets1_8.UPDATE_MOB_EFFECT, wrapper -> {
            wrapper.passthroughAndMap(Types.VAR_INT, Types.INT); // Entity id
            wrapper.passthrough(Types.BYTE); // Effect id
            wrapper.passthrough(Types.BYTE); // Amplifier
            wrapper.write(Types.SHORT, (short) Math.min(wrapper.read(Types.VAR_INT), Short.MAX_VALUE)); // Duration, the maximum is shown as infinite
            wrapper.read(Types.BYTE); // Hide particles
        });

        protocol.registerClientbound(ClientboundPackets1_8.REMOVE_MOB_EFFECT, wrapper -> {
            wrapper.passthroughAndMap(Types.VAR_INT, Types.INT); // Entity id
        });

        protocol.registerClientbound(ClientboundPackets1_8.UPDATE_ATTRIBUTES, wrapper -> {
            final int entityId = wrapper.passthroughAndMap(Types.VAR_INT, Types.INT);

            final EntityTracker1_8 tracker = wrapper.user().getEntityTracker(protocol);
            if (tracker.getHolograms().containsKey(entityId)) { // Don't handle properties for hologram emulation
                wrapper.cancel();
                return;
            }
            final int amount = wrapper.passthrough(Types.INT);
            for (int i = 0; i < amount; i++) {
                wrapper.passthrough(Types.STRING); // id
                wrapper.passthrough(Types.DOUBLE); // value

                int modifierLength = wrapper.read(Types.VAR_INT);
                wrapper.write(Types.SHORT, (short) modifierLength);
                for (int j = 0; j < modifierLength; j++) {
                    wrapper.passthrough(Types.UUID); // modifier uuid
                    wrapper.passthrough(Types.DOUBLE); // modifier amount
                    wrapper.passthrough(Types.BYTE); // modifier operation
                }
            }
        });

        protocol.cancelClientbound(ClientboundPackets1_8.UPDATE_ENTITY_NBT);
    }

    @Override
    protected void registerRewrites() {
        // Handle new entities
        mapEntityTypeWithData(EntityType.GUARDIAN, EntityType.SQUID).plainName();
        mapEntityTypeWithData(EntityType.ENDERMITE, EntityType.SQUID).plainName();
        mapEntityTypeWithData(EntityType.RABBIT, EntityType.CHICKEN).plainName();

        // Entity data rewrite
        filter().handler(this::handleEntityData);
    }

    public void handleEntityData(EntityDataHandlerEvent event, EntityData entityData) {
        final EntityDataIndex1_7_6_10 metaIndex = EntityDataIndex1_7_6_10.searchIndex(event.entityType(), entityData.id());
        if (metaIndex == null) {
            // Almost certainly bad data, remove it
            event.cancel();
            return;
        }
        if (metaIndex.getOldType() == null) {
            event.cancel();
            return;
        }
        final Object value = entityData.getValue();
        entityData.setTypeAndValue(metaIndex.getNewType(), value);
        entityData.setDataTypeUnsafe(metaIndex.getOldType());
        entityData.setId(metaIndex.getIndex());

        switch (metaIndex.getOldType()) {
            case INT:
                if (metaIndex.getNewType() == EntityDataTypes1_8.BYTE) {
                    entityData.setValue(((Byte) value).intValue());
                    if (metaIndex == EntityDataIndex1_7_6_10.ABSTRACT_AGEABLE_AGE) {
                        if ((Integer) entityData.getValue() < 0) {
                            entityData.setValue(-25000);
                        }
                    }
                }
                if (metaIndex.getNewType() == EntityDataTypes1_8.SHORT) {
                    entityData.setValue(((Short) value).intValue());
                }
                if (metaIndex.getNewType() == EntityDataTypes1_8.INT) {
                    entityData.setValue(value);
                }
                if (metaIndex == EntityDataIndex1_7_6_10.ABSTRACT_MINECART_BLOCK_INSIDE) {
                    // 1.7 stores the block data in the upper 16 bits
                    final int block = protocol.getItemRewriter().handleBlockId(IdAndData.toRawData((Integer) value & 0xFFF, (Integer) value >> 12 & 0xF));
                    entityData.setValue(IdAndData.getId(block) | IdAndData.getData(block) << 16);
                }
                break;
            case BYTE:
                if (metaIndex.getNewType() == EntityDataTypes1_8.INT) {
                    entityData.setValue(((Integer) value).byteValue());
                }
                if (metaIndex.getNewType() == EntityDataTypes1_8.BYTE) {
                    if (metaIndex == EntityDataIndex1_7_6_10.ITEM_FRAME_ROTATION) {
                        final EntityTracker1_8 tracker = tracker(event.user());
                        tracker.setItemFrameRotation(event.entityId(), (Byte) value);
                        entityData.setValue(tracker.getItemFrameRotation(event.entityId()));
                    } else {
                        entityData.setValue(value);
                    }
                }
                if (metaIndex == EntityDataIndex1_7_6_10.ENDERMAN_CARRIED_BLOCK) {
                    // 1.8 combines the block id and data in one value, its own data value is unused
                    final int block = protocol.getItemRewriter().handleBlockId(IdAndData.toRawData((Short) value & 0xFFF, (Short) value >> 12 & 0xF));
                    entityData.setValue((byte) IdAndData.getId(block));
                    event.createExtraData(new EntityData(EntityDataIndex1_7_6_10.ENDERMAN_CARRIED_BLOCK_DATA.getIndex(), EntityDataTypes1_7_6_10.BYTE, (byte) IdAndData.getData(block)));
                }
                if (metaIndex == EntityDataIndex1_7_6_10.PLAYER_SKIN_FLAGS) {
                    byte flags = (byte) value;
                    boolean cape = (flags & 0x01) != 0;
                    flags = (byte) (cape ? 0x00 : 0x02);
                    entityData.setValue(flags);
                }
                break;
            case ITEM:
                if (metaIndex == EntityDataIndex1_7_6_10.ITEM_FRAME_ITEM) {
                    final EntityTracker1_8 tracker = tracker(event.user());
                    final byte previousRotation = tracker.getItemFrameRotation(event.entityId());
                    tracker.setMapItemFrame(event.entityId(), value != null && ((Item) value).identifier() == 358);

                    // The server doesn't resend the rotation when only the item changes
                    final byte rotation = tracker.getItemFrameRotation(event.entityId());
                    if (rotation != previousRotation && event.dataAtIndex(EntityDataIndex1_7_6_10.ITEM_FRAME_ROTATION.getNewIndex()) == null) {
                        event.createExtraData(new EntityData(EntityDataIndex1_7_6_10.ITEM_FRAME_ROTATION.getIndex(), EntityDataTypes1_7_6_10.BYTE, rotation));
                    }
                }
                entityData.setValue(protocol.getItemRewriter().handleItemToClient(event.user(), (Item) value));
                break;
            case FLOAT:
            case STRING:
            case SHORT:
            case POSITION:
                entityData.setValue(value);
                break;
            default:
                event.cancel();
                break;
        }
    }

    private short getTabListSlots(final short maxPlayers) {
        final int configuredSlots = ViaRewind.getConfig().getTabListSlots();
        if (configuredSlots > 0) {
            return (short) Math.min(configuredSlots, 255);
        }
        // 1.7 clients draw a slot for every max player, 60 is what Spigot 1.8 limits it to. Multiples of 256 arrive as 0
        return maxPlayers <= 0 ? 60 : (short) Math.min(maxPlayers, 60);
    }

    private int realignEntityY(final EntityTypes1_8.EntityType type, final int y) {
        final float yPos = y / 32F;
        float yOffset = 0F;
        if (type.isOrHasParent(EntityTypes1_8.ObjectType.FALLING_BLOCK.getType())) {
            yOffset = 0.98F / 2F;
        } else if (type.isOrHasParent(EntityTypes1_8.ObjectType.TNT_PRIMED.getType())) {
            yOffset = 0.98F / 2F;
        } else if (type.isOrHasParent(EntityTypes1_8.ObjectType.ENDER_CRYSTAL.getType())) {
            yOffset = 1F;
        } else if (type.isOrHasParent(EntityTypes1_8.EntityType.ABSTRACT_MINECART)) {
            yOffset = 0.7F / 2F;
        } else if (type.isOrHasParent(EntityTypes1_8.ObjectType.BOAT.getType())) {
            yOffset = 0.6F / 2F;
        } else if (type.isOrHasParent(EntityTypes1_8.ObjectType.ITEM.getType())) {
            yOffset = 0.25F / 2F;
        } else if (type.isOrHasParent(EntityTypes1_8.EntityType.EXPERIENCE_ORB)) {
            yOffset = 0.5F / 2F;
        }
        return (int) Math.ceil((yPos + yOffset) * 32F);
    }

    @Override
    public EntityTypes1_8.EntityType typeFromId(int type) {
        return EntityTypes1_8.EntityType.findById(type);
    }

    @Override
    public EntityTypes1_8.EntityType objectTypeFromId(int type, int data) {
        return EntityTypes1_8.ObjectType.getEntityType(type, data);
    }
}
