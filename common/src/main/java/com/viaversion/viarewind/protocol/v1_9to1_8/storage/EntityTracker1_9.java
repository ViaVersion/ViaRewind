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
package com.viaversion.viarewind.protocol.v1_9to1_8.storage;

import com.viaversion.viarewind.protocol.v1_9to1_8.Protocol1_9To1_8;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.entity.TrackedEntity;
import com.viaversion.viaversion.api.minecraft.Vector;
import com.viaversion.viaversion.api.minecraft.entities.EntityTypes1_9;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.data.entity.EntityTrackerBase;
import com.viaversion.viaversion.libs.fastutil.ints.Int2IntMap;
import com.viaversion.viaversion.libs.fastutil.ints.Int2IntOpenHashMap;
import com.viaversion.viaversion.libs.fastutil.ints.Int2ObjectMap;
import com.viaversion.viaversion.libs.fastutil.ints.Int2ObjectOpenHashMap;
import com.viaversion.viaversion.libs.fastutil.ints.IntArrayList;
import com.viaversion.viaversion.libs.fastutil.ints.IntList;
import com.viaversion.viaversion.libs.fastutil.ints.IntOpenHashSet;
import com.viaversion.viaversion.libs.fastutil.ints.IntSet;
import com.viaversion.viaversion.protocols.v1_8to1_9.packet.ClientboundPackets1_8;

import java.util.List;
import java.util.Map;

public class EntityTracker1_9 extends EntityTrackerBase {

    private final Int2ObjectMap<IntList> vehicles = new Int2ObjectOpenHashMap<>();
    private final Int2ObjectMap<Vector> offsets = new Int2ObjectOpenHashMap<>();
    private final Int2IntMap status = new Int2IntOpenHashMap();
    private final IntSet handActive = new IntOpenHashSet();
    private final Int2ObjectMap<PendingPotionEntity> pendingPotions = new Int2ObjectOpenHashMap<>();

    public EntityTracker1_9(UserConnection connection) {
        super(connection, EntityTypes1_9.EntityType.PLAYER);
    }

    @Override
    public TrackedEntity removeEntity(int id) {
        // 1.8 clients only dismount first passenger, so dismantle the whole stack
        final IntList oldPassengers = vehicles.remove(id);
        if (oldPassengers != null) {
            for (Integer passenger : oldPassengers) {
                final PacketWrapper detach = PacketWrapper.create(ClientboundPackets1_8.SET_ENTITY_LINK, user());
                detach.write(Types.INT, passenger); // Attached entity id
                detach.write(Types.INT, -1); // Holding entity id
                detach.write(Types.BOOLEAN, false); // Leash
                detach.scheduleSend(Protocol1_9To1_8.class);
            }
        }

        offsets.remove(id);
        status.remove(id);
        handActive.remove(id);
        pendingPotions.remove(id);

        vehicles.forEach((vehicle, passengers) -> passengers.rem(id));
        vehicles.int2ObjectEntrySet().removeIf(entry -> entry.getValue().isEmpty());
        return super.removeEntity(id);
    }

    public void resetEntityOffset(final int id) {
        offsets.remove(id);
    }

    public Vector getEntityOffset(final int id) {
        return offsets.get(id);
    }

    public void setEntityOffset(final int id, Vector offset) {
        offsets.put(id, offset);
    }

    public IntList getPassengers(final int id) {
        return vehicles.getOrDefault(id, new IntArrayList());
    }

    public void setPassengers(final int id, final IntList passengers) {
        vehicles.put(id, passengers);
    }

    public boolean isInsideVehicle(final int id) {
        for (List<Integer> vehicle : vehicles.values()) {
            if (vehicle.contains(id)) return true;
        }
        return false;
    }

    public Integer getVehicle(final int passenger) {
        for (Map.Entry<Integer, IntList> vehicle : vehicles.int2ObjectEntrySet()) {
            if (vehicle.getValue().contains(passenger)) return vehicle.getKey();
        }
        return null;
    }

    public Int2IntMap getStatus() {
        return status;
    }

    public boolean isHandActive(final int id) {
        return handActive.contains(id);
    }

    public void setHandActive(final int id, final boolean active) {
        if (active) {
            handActive.add(id);
        } else {
            handActive.remove(id);
        }
    }

    public Int2ObjectMap<PendingPotionEntity> getPendingPotions() {
        return pendingPotions;
    }

    public record PendingPotionEntity(int x, int y, int z, byte pitch, byte yaw, short velocityX, short velocityY, short velocityZ) {

        public PendingPotionEntity withPosition(final int x, final int y, final int z, final byte pitch, final byte yaw) {
            return new PendingPotionEntity(x, y, z, pitch, yaw, velocityX, velocityY, velocityZ);
        }

        public PendingPotionEntity withVelocity(final short velocityX, final short velocityY, final short velocityZ) {
            return new PendingPotionEntity(x, y, z, pitch, yaw, velocityX, velocityY, velocityZ);
        }

    }

}
