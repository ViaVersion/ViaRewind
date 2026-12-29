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
package com.viaversion.viarewind.api.type.item;

import com.viaversion.nbt.io.NBTIO;
import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.viaversion.api.type.Type;
import com.viaversion.viaversion.api.type.types.misc.NamedCompoundTagType;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;

public class NBTType extends Type<CompoundTag> {

    // The length is a signed short
    private static final int MAX_COMPRESSED_SIZE = Short.MAX_VALUE;
    // Clients also limit the memory used by the tag to 2 MB and count at least two bytes per character
    private static final int MAX_SIZE = 1024 * 1024;

    private static final int RESERVED_SIZE = 512; // For data added afterwards, e.g. for 1.7.2 clients

    private static final byte[] GZIP_HEADER = {0x1f, (byte) 0x8b, Deflater.DEFLATED, 0, 0, 0, 0, 0, 0, 0};
    private static final ThreadLocal<Deflater> DEFLATER = ThreadLocal.withInitial(() -> new Deflater(Deflater.DEFAULT_COMPRESSION, true));

    public NBTType() {
        super(CompoundTag.class);
    }

    @Override
    public CompoundTag read(ByteBuf buffer) {
        short length = buffer.readShort();
        if (length <= 0) {
            return null;
        }

        return decompress(new ByteBufInputStream(buffer.readSlice(length)));
    }

    @Override
    public void write(ByteBuf buffer, CompoundTag nbt) {
        if (nbt == null) {
            buffer.writeShort(-1);
            return;
        }

        final ByteBuf uncompressed = serialize(nbt);
        try {
            final int lengthIndex = buffer.writerIndex();
            buffer.writeShort(0);
            compress(uncompressed, buffer);

            final int length = buffer.writerIndex() - lengthIndex - Short.BYTES;
            if (length <= MAX_COMPRESSED_SIZE) {
                buffer.setShort(lengthIndex, length);
            } else { // Never send a wrong length, the client can't read the rest of the packet then
                buffer.writerIndex(lengthIndex);
                buffer.writeShort(-1);
            }
        } finally {
            uncompressed.release();
        }
    }

    /**
     * Returns the compressed tag if it is too large for the client, otherwise null.
     *
     * @param tag tag to check
     * @return compressed tag, or null if the client can read the tag
     */
    public static byte[] compressIfTooLarge(final CompoundTag tag) {
        final ByteBuf uncompressed = serialize(tag);
        try {
            final int size = uncompressed.readableBytes();
            if (size < MAX_COMPRESSED_SIZE - 2 * RESERVED_SIZE) { // Always fits, even if it can't be compressed
                return null;
            }

            final ByteBuf compressed = Unpooled.buffer();
            try {
                compress(uncompressed, compressed);
                if (size <= MAX_SIZE && compressed.readableBytes() <= MAX_COMPRESSED_SIZE - RESERVED_SIZE) {
                    return null;
                }

                final byte[] data = new byte[compressed.readableBytes()];
                compressed.readBytes(data);
                return data;
            } finally {
                compressed.release();
            }
        } finally {
            uncompressed.release();
        }
    }

    public static CompoundTag decompress(final InputStream compressed) {
        try (GZIPInputStream gzipStream = new GZIPInputStream(compressed)) {
            return NBTIO.reader(CompoundTag.class).named().read(gzipStream);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static ByteBuf serialize(final CompoundTag tag) {
        final ByteBuf buffer = Unpooled.buffer();
        try {
            NamedCompoundTagType.write(buffer, tag, "");
            return buffer;
        } catch (final IOException e) {
            buffer.release();
            throw new RuntimeException(e);
        }
    }

    private static void compress(final ByteBuf uncompressed, final ByteBuf output) {
        final byte[] input = uncompressed.array();
        final int offset = uncompressed.arrayOffset() + uncompressed.readerIndex();
        final int size = uncompressed.readableBytes();
        final CRC32 crc = new CRC32();
        crc.update(input, offset, size);

        output.writeBytes(GZIP_HEADER);
        final Deflater deflater = DEFLATER.get();
        try {
            deflater.setInput(input, offset, size);
            deflater.finish();

            final byte[] chunk = new byte[Math.min(size + 64, 8192)];
            while (!deflater.finished()) {
                output.writeBytes(chunk, 0, deflater.deflate(chunk));
            }
        } finally {
            deflater.reset();
        }
        output.writeInt(Integer.reverseBytes((int) crc.getValue()));
        output.writeInt(Integer.reverseBytes(size));
    }
}
