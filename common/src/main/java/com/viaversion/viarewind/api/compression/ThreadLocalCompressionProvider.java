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
package com.viaversion.viarewind.api.compression;

import com.velocitypowered.natives.compression.VelocityCompressor;
import com.velocitypowered.natives.util.BufferPreference;
import com.velocitypowered.natives.util.Natives;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.CompositeByteBuf;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * A ThreadLocal-based compression provider that uses the native compression of crumple (Paper) or Velocity
 * if available, or falls back to Java's built-in compression (Deflater/Inflater).
 */
public final class ThreadLocalCompressionProvider {

    public static final int DEFAULT_LEVEL = -1;
    private static final int MAX_LEVEL = 9;

    private static final boolean CRUMPLE_NATIVES_AVAILABLE = isCrumpleAvailable();
    private static final boolean VELOCITY_NATIVES_AVAILABLE = isVelocityAvailable();

    // The compressors of a thread by their level, the first one uses the default level
    private static final ThreadLocal<Compressor[]> COMPRESSORS = ThreadLocal.withInitial(() -> new Compressor[MAX_LEVEL + 1]);

    private ThreadLocalCompressionProvider() {
    }

    /**
     * Compresses data from the source buffer into the destination buffer using the default level.
     *
     * @param source      the source buffer containing uncompressed data
     * @param destination the destination buffer to write compressed data to
     * @throws DataFormatException if compression fails
     */
    public static void deflate(final ByteBuf source, final ByteBuf destination) throws DataFormatException {
        deflate(source, destination, DEFAULT_LEVEL);
    }

    /**
     * Compresses data from the source buffer into the destination buffer.
     *
     * @param source      the source buffer containing uncompressed data
     * @param destination the destination buffer to write compressed data to
     * @param level       the compression level from 1 (fastest) to 9 (smallest), anything else uses the default level
     * @throws DataFormatException if compression fails
     */
    public static void deflate(final ByteBuf source, final ByteBuf destination, final int level) throws DataFormatException {
        final Compressor compressor = getCompressor(level);
        final ByteBuf input = compatibleSource(compressor, source);
        final ByteBuf output = compatibleDestination(compressor, destination);
        try {
            output.ensureWritable(input.readableBytes() / 8); // Native compressors start over with a larger buffer if the output doesn't fit
            compressor.deflate(input, output);
            if (output != destination) {
                destination.writeBytes(output);
            }
        } finally {
            input.release();
            output.release();
        }
    }

    /**
     * Decompresses data from the source buffer into the destination buffer.
     *
     * @param source       the source buffer containing compressed data
     * @param destination  the destination buffer to write decompressed data to
     * @param expectedSize the expected size of the decompressed data
     * @throws DataFormatException if decompression fails
     */
    public static void inflate(final ByteBuf source, final ByteBuf destination, final int expectedSize) throws DataFormatException {
        final Compressor compressor = getCompressor(DEFAULT_LEVEL);
        final ByteBuf input = compatibleSource(compressor, source);
        final ByteBuf output = compatibleDestination(compressor, destination);
        try {
            compressor.inflate(input, output, expectedSize);
            if (output != destination) {
                destination.writeBytes(output);
            }
        } finally {
            input.release();
            output.release();
        }
    }

    private static Compressor getCompressor(final int level) {
        final Compressor[] compressors = COMPRESSORS.get();
        final int index = level < 1 || level > MAX_LEVEL ? 0 : level;
        if (compressors[index] == null) {
            compressors[index] = createCompressor(index == 0 ? DEFAULT_LEVEL : level);
        }
        return compressors[index];
    }

    private static Compressor createCompressor(final int level) {
        if (CRUMPLE_NATIVES_AVAILABLE) {
            return new CrumpleCompressor(level);
        } else if (VELOCITY_NATIVES_AVAILABLE) {
            return new VelocityNativesCompressor(level);
        } else {
            return new JavaCompressor(level);
        }
    }

    // Both return a buffer which has to be released, copies are only needed for buffers the compressor can't access directly

    private static ByteBuf compatibleSource(final Compressor compressor, final ByteBuf source) {
        if (isCompatible(compressor, source)) {
            return source.retain();
        }
        return ByteBufAllocator.DEFAULT.directBuffer(source.readableBytes()).writeBytes(source, source.readerIndex(), source.readableBytes());
    }

    private static ByteBuf compatibleDestination(final Compressor compressor, final ByteBuf destination) {
        // Composite buffers can get another component when they grow
        final boolean compatible = isCompatible(compressor, destination) && !(destination instanceof CompositeByteBuf);
        return compatible ? destination.retain() : ByteBufAllocator.DEFAULT.directBuffer();
    }

    private static boolean isCompatible(final Compressor compressor, final ByteBuf buffer) {
        return compressor.requiresMemoryAddress() ? buffer.hasMemoryAddress() : buffer.nioBufferCount() == 1;
    }

    private static boolean isCrumpleAvailable() {
        try {
            return CrumpleCompressor.FACTORY != null;
        } catch (final LinkageError ignored) { // Not on the classpath, not loaded by the server or an unsupported version
            return false;
        }
    }

    private static boolean isVelocityAvailable() {
        try {
            Class.forName("com.velocitypowered.natives.compression.VelocityCompressor");
            return true;
        } catch (final ClassNotFoundException ignored) {
            return false;
        }
    }

    private interface Compressor {

        void deflate(final ByteBuf source, final ByteBuf destination) throws DataFormatException;

        void inflate(final ByteBuf source, final ByteBuf destination, final int expectedSize) throws DataFormatException;

        boolean requiresMemoryAddress();
    }

    private static final class JavaCompressor implements Compressor {

        private static final int MIN_WRITABLE_BYTES = 4096;

        private final Deflater deflater;
        private final Inflater inflater = new Inflater();

        private JavaCompressor(final int level) {
            this.deflater = new Deflater(level);
        }

        @Override
        public void deflate(final ByteBuf source, final ByteBuf destination) {
            try {
                deflater.setInput(source.nioBuffer());
                deflater.finish();

                while (!deflater.finished()) {
                    destination.ensureWritable(MIN_WRITABLE_BYTES);
                    final int writerIndex = destination.writerIndex();
                    destination.writerIndex(writerIndex + deflater.deflate(destination.nioBuffer(writerIndex, destination.writableBytes())));
                }
            } finally {
                deflater.reset();
            }
        }

        @Override
        public void inflate(final ByteBuf source, final ByteBuf destination, final int expectedSize) throws DataFormatException {
            try {
                inflater.setInput(source.nioBuffer());
                destination.ensureWritable(expectedSize);
                final int writerIndex = destination.writerIndex();
                destination.writerIndex(writerIndex + inflater.inflate(destination.nioBuffer(writerIndex, expectedSize)));
            } finally {
                inflater.reset();
            }
        }

        @Override
        public boolean requiresMemoryAddress() {
            return false;
        }
    }

    private static final class VelocityNativesCompressor implements Compressor {

        private final VelocityCompressor compressor;

        private VelocityNativesCompressor(final int level) {
            this.compressor = Natives.compress.get().create(level);
        }

        @Override
        public void deflate(final ByteBuf source, final ByteBuf destination) throws DataFormatException {
            compressor.deflate(source, destination);
        }

        @Override
        public void inflate(final ByteBuf source, final ByteBuf destination, final int expectedSize) throws DataFormatException {
            compressor.inflate(source, destination, expectedSize);
        }

        @Override
        public boolean requiresMemoryAddress() {
            return compressor.preferredBufferType() == BufferPreference.DIRECT_REQUIRED;
        }
    }

    /**
     * Uses method handles since crumple requires Java 25. The server has to load crumple, which is only possible once.
     */
    private static final class CrumpleCompressor implements Compressor {

        private static final Object FACTORY; // Null if crumple uses its Java fallback
        private static final MethodHandle CREATE;
        private static final MethodHandle DEFLATE;
        private static final MethodHandle INFLATE;

        static {
            try {
                final Object implementation = Class.forName("io.papermc.crumple.Crumple").getMethod("compress").invoke(null);
                final Class<?> implementationClass = implementation.getClass();
                final boolean isNative = (boolean) implementationClass.getMethod("isNative").invoke(implementation);
                FACTORY = isNative ? implementationClass.getMethod("factory").invoke(implementation) : null;

                final Class<?> factoryClass = Class.forName("io.papermc.crumple.compression.CrumpleCompressorFactory");
                final Class<?> compressorClass = Class.forName("io.papermc.crumple.compression.CrumpleCompressor");
                final MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                CREATE = lookup.findVirtual(factoryClass, "create", MethodType.methodType(compressorClass, int.class))
                    .asType(MethodType.methodType(Object.class, Object.class, int.class));
                DEFLATE = lookup.findVirtual(compressorClass, "deflate", MethodType.methodType(void.class, ByteBuf.class, ByteBuf.class))
                    .asType(MethodType.methodType(void.class, Object.class, ByteBuf.class, ByteBuf.class));
                INFLATE = lookup.findVirtual(compressorClass, "inflate", MethodType.methodType(void.class, ByteBuf.class, ByteBuf.class, int.class))
                    .asType(MethodType.methodType(void.class, Object.class, ByteBuf.class, ByteBuf.class, int.class));
            } catch (final ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private final Object compressor;

        private CrumpleCompressor(final int level) {
            try {
                this.compressor = (Object) CREATE.invokeExact(FACTORY, level);
            } catch (final Throwable t) {
                throw new IllegalStateException("Failed to create crumple compressor", t);
            }
        }

        @Override
        public void deflate(final ByteBuf source, final ByteBuf destination) throws DataFormatException {
            try {
                DEFLATE.invokeExact(compressor, source, destination);
            } catch (final DataFormatException | RuntimeException | Error e) {
                throw e;
            } catch (final Throwable t) {
                throw new IllegalStateException(t);
            }
        }

        @Override
        public void inflate(final ByteBuf source, final ByteBuf destination, final int expectedSize) throws DataFormatException {
            try {
                INFLATE.invokeExact(compressor, source, destination, expectedSize);
            } catch (final DataFormatException | RuntimeException | Error e) {
                throw e;
            } catch (final Throwable t) {
                throw new IllegalStateException(t);
            }
        }

        @Override
        public boolean requiresMemoryAddress() {
            return true;
        }
    }
}
