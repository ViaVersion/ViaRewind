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
package com.viaversion.viarewind.protocol.v1_8to1_7_6_10.storage;

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.viarewind.api.type.item.NBTType;
import com.viaversion.viaversion.api.connection.StorableObject;
import com.viaversion.viaversion.api.minecraft.item.Item;
import java.io.ByteArrayInputStream;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Tags of inventory items which are too large for the client. Clients in creative mode send their items back to
 * the server, which would lose the data otherwise.
 */
public class LargeTagStorage implements StorableObject {

    private static final int MAX_SIZE = 4 * 1024 * 1024;

    private final Map<String, byte[]> tags = new LinkedHashMap<>(16, 0.75F, true); // Least recently used first
    private int size;

    public String add(final Item item, final byte[] compressedTag) {
        final String id = item.identifier() + "|" + UUID.nameUUIDFromBytes(compressedTag); // Same id for the same tag, so items still stack
        final byte[] previous = tags.put(id, compressedTag);
        size += compressedTag.length - (previous != null ? previous.length : 0);

        final Iterator<byte[]> iterator = tags.values().iterator();
        while (size > MAX_SIZE && tags.size() > 1) {
            size -= iterator.next().length;
            iterator.remove();
        }
        return id;
    }

    public CompoundTag get(final Item item, final String id) {
        // Clients change the id of the item when signing books, the tag doesn't fit then
        final byte[] compressedTag = id.startsWith(item.identifier() + "|") ? tags.get(id) : null;
        return compressedTag != null ? NBTType.decompress(new ByteArrayInputStream(compressedTag)) : null;
    }
}
